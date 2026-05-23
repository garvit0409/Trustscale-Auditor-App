package com.truescale.syncapp.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext

class BluetoothService(private val context: Context) {

    companion object {
        private const val TAG = "BluetoothService"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val DATA_TIMEOUT_MS = 2000L
    }

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothSocket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    @Volatile
    private var isConnected = false
    private var connectedDevice: BluetoothDevice? = null

    interface BluetoothCallback {
        fun onConnectionStateChanged(state: ConnectionState)
        fun onDataReceived(data: String)
        fun onError(message: String)
    }

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        RECEIVING_DATA
    }

    private var callback: BluetoothCallback? = null

    fun setCallback(callback: BluetoothCallback) {
        this.callback = callback
    }

    fun initialize(): Boolean {
        val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = bluetoothManager?.adapter
        
        if (bluetoothAdapter == null) {
            Log.e(TAG, "Bluetooth not supported on this device")
            return false
        }
        
        return true
    }

    fun isBluetoothEnabled(): Boolean {
        return bluetoothAdapter?.isEnabled == true
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDevice> {
        return try {
            bluetoothAdapter?.bondedDevices?.toList() ?: emptyList()
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied for getting paired devices: ${e.message}")
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    fun findEsp32Device(): BluetoothDevice? {
        val pairedDevices = getPairedDevices()
        return pairedDevices.find { device ->
            try {
                device.name?.contains("TRUESCALE", ignoreCase = true) == true ||
                device.name?.contains("ESP32", ignoreCase = true) == true ||
                device.name?.contains("ESP", ignoreCase = true) == true
            } catch (e: SecurityException) {
                false
            }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(device: BluetoothDevice): Boolean = withContext(Dispatchers.IO) {
        try {
            withContext(Dispatchers.Main) {
                callback?.onConnectionStateChanged(ConnectionState.CONNECTING)
            }
            
            try {
                bluetoothAdapter?.cancelDiscovery()
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not cancel discovery: ${e.message}")
            }
            
            closeExistingConnection()
            
            bluetoothSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            Log.d(TAG, "Created socket, attempting connection...")
            
            bluetoothSocket?.connect()
            Log.d(TAG, "Socket connected successfully")
            
            inputStream = bluetoothSocket?.inputStream
            outputStream = bluetoothSocket?.outputStream
            
            if (inputStream == null) {
                throw IOException("Failed to get input stream")
            }
            
            isConnected = true
            connectedDevice = device
            
            withContext(Dispatchers.Main) {
                callback?.onConnectionStateChanged(ConnectionState.CONNECTED)
            }
            Log.i(TAG, "Connected to ${device.name}")
            
            true
        } catch (e: IOException) {
            Log.e(TAG, "Connection failed: ${e.message}", e)
            withContext(Dispatchers.Main) {
                callback?.onError("Connection failed: ${e.message}")
                callback?.onConnectionStateChanged(ConnectionState.DISCONNECTED)
            }
            closeExistingConnection()
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied: ${e.message}")
            withContext(Dispatchers.Main) {
                callback?.onError("Bluetooth permission denied")
                callback?.onConnectionStateChanged(ConnectionState.DISCONNECTED)
            }
            closeExistingConnection()
            false
        }
    }

    private fun closeExistingConnection() {
        isConnected = false
        try {
            inputStream?.close()
        } catch (e: IOException) { }
        try {
            outputStream?.close()
        } catch (e: IOException) { }
        try {
            bluetoothSocket?.close()
        } catch (e: IOException) { }
        inputStream = null
        outputStream = null
        bluetoothSocket = null
        connectedDevice = null
    }

    @SuppressLint("MissingPermission")
    suspend fun startReceivingData(onDataReceived: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (!isConnected || inputStream == null) {
            withContext(Dispatchers.Main) {
                callback?.onError("Not connected to device")
                callback?.onConnectionStateChanged(ConnectionState.DISCONNECTED)
            }
            return@withContext
        }

        withContext(Dispatchers.Main) {
            callback?.onConnectionStateChanged(ConnectionState.RECEIVING_DATA)
        }
        
        val buffer = ByteArray(256)
        val dataBuilder = StringBuilder()
        var lastDataTime = System.currentTimeMillis()

        Log.d(TAG, "Started receiving data from device")

        try {
            while (isConnected && coroutineContext.isActive) {
                val stream = inputStream ?: break
                
                var bytesRead = 0
                try {
                    bytesRead = stream.read(buffer)
                    Log.d(TAG, "Read $bytesRead bytes from stream")
                } catch (e: IOException) {
                    if (isConnected) {
                        Log.e(TAG, "Read error: ${e.message}")
                    }
                    bytesRead = -1
                }
                
                if (bytesRead == -1) {
                    Log.i(TAG, "End of stream reached")
                    break
                }

                if (bytesRead > 0) {
                    val receivedData = String(buffer, 0, bytesRead)
                    Log.d(TAG, "Received raw data: '$receivedData' (${receivedData.length} chars)")
                    dataBuilder.append(receivedData)
                    lastDataTime = System.currentTimeMillis()
                    
                    processBuffer(dataBuilder, onDataReceived)
                }
                
                val timeSinceLastData = System.currentTimeMillis() - lastDataTime
                if (timeSinceLastData > DATA_TIMEOUT_MS && dataBuilder.isNotEmpty()) {
                    Log.d(TAG, "Timeout: processing buffered data without newline: '${dataBuilder.toString()}'")
                    val line = dataBuilder.toString().trim()
                    if (line.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            callback?.onDataReceived(line)
                            onDataReceived(line)
                        }
                        Log.d(TAG, "Processed line without newline: $line")
                    }
                    dataBuilder.clear()
                    lastDataTime = System.currentTimeMillis()
                }
            }
            
            if (dataBuilder.isNotEmpty()) {
                Log.d(TAG, "Connection ended with buffered data: '${dataBuilder.toString()}'")
                val line = dataBuilder.toString().trim()
                if (line.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        onDataReceived(line)
                    }
                }
            }
            
        } catch (e: IOException) {
            if (isConnected) {
                Log.e(TAG, "Error receiving data: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    callback?.onError("Data reception error: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error in data reception: ${e.message}", e)
            withContext(Dispatchers.Main) {
                callback?.onError("Unexpected error: ${e.message}")
            }
        } finally {
            isConnected = false
            connectedDevice = null
            Log.d(TAG, "Data reception stopped")
            withContext(Dispatchers.Main) {
                callback?.onConnectionStateChanged(ConnectionState.DISCONNECTED)
            }
        }
    }

    private suspend fun processBuffer(dataBuilder: StringBuilder, onDataReceived: (String) -> Unit) {
        while (dataBuilder.contains("\n")) {
            val newlineIndex = dataBuilder.indexOf("\n")
            val line = dataBuilder.substring(0, newlineIndex).trim()
            dataBuilder.delete(0, newlineIndex + 1)

            if (line.isNotEmpty()) {
                Log.d(TAG, "Processing line: '$line'")
                withContext(Dispatchers.Main) {
                    callback?.onDataReceived(line)
                    onDataReceived(line)
                }
            }
        }
    }

    suspend fun sendCommand(command: String): Boolean = withContext(Dispatchers.IO) {
        if (!isConnected || outputStream == null) {
            withContext(Dispatchers.Main) {
                callback?.onError("Not connected to device")
            }
            return@withContext false
        }

        try {
            outputStream?.write("$command\n".toByteArray())
            outputStream?.flush()
            Log.d(TAG, "Sent command: $command")
            true
        } catch (e: IOException) {
            Log.e(TAG, "Error sending command: ${e.message}")
            withContext(Dispatchers.Main) {
                callback?.onError("Failed to send command: ${e.message}")
            }
            false
        }
    }

    fun disconnect() {
        Log.d(TAG, "Disconnecting...")
        isConnected = false
        
        try {
            inputStream?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Error closing input stream: ${e.message}")
        }
        try {
            outputStream?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Error closing output stream: ${e.message}")
        }
        try {
            bluetoothSocket?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Error closing socket: ${e.message}")
        }
        
        inputStream = null
        outputStream = null
        bluetoothSocket = null
        connectedDevice = null
        
        Log.d(TAG, "Disconnected")
        callback?.onConnectionStateChanged(ConnectionState.DISCONNECTED)
    }

    fun isConnected(): Boolean = isConnected && bluetoothSocket?.isConnected == true

    @SuppressLint("MissingPermission")
    fun getConnectedDeviceName(): String? {
        return try {
            connectedDevice?.name
        } catch (e: SecurityException) {
            connectedDevice?.address
        }
    }
}
