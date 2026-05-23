package com.truescale.syncapp

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.truescale.syncapp.api.ApiClient
import com.truescale.syncapp.bluetooth.BluetoothDeviceAdapter
import com.truescale.syncapp.bluetooth.BluetoothService
import com.truescale.syncapp.bluetooth.CsvDataBuffer
import com.truescale.syncapp.databinding.ActivityMainBinding
import com.truescale.syncapp.utils.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import kotlin.math.abs

class MainActivity : AppCompatActivity(), BluetoothService.BluetoothCallback {

    private lateinit var binding: ActivityMainBinding
    private lateinit var sessionManager: SessionManager
    lateinit var bluetoothService: BluetoothService
    private lateinit var csvDataBuffer: CsvDataBuffer
    private lateinit var navController: NavController

    private var isReceiving = false
    private var receivingJob: Job? = null
    private var readingsCount = 0
    private var lastWeight = 0.0

    // Store the second-to-last weight received
    private var secondLastWeight = 0.0
    // Keep track of the last few valid weights
    private val recentWeights = ArrayDeque<Double>(5)
    
    // --- Calibration logic variables ---
    private var isWaitingForCalibrationData = false
    private var calibrationTargetWeight = 0.0
    private var calibrationCallback: ((Boolean) -> Unit)? = null
    private var calibrationDebounceJob: Job? = null // Job for the debounce logic
    
    // Flows to communicate with Fragment
    val dataFlow = MutableSharedFlow<String>(replay = 0)
    val connectionStateFlow = MutableStateFlow<Boolean>(false)
    val deviceNameFlow = MutableStateFlow<String>("")

    companion object {
        private const val BLUETOOTH_PERMISSION_REQUEST_CODE = 200
        private const val TAG = "MainActivity"
    }

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            showDeviceSelectionDialog()
        } else {
            showError(getString(R.string.error_bluetooth_disabled))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionManager = SessionManager(this)
        bluetoothService = BluetoothService(this)
        csvDataBuffer = CsvDataBuffer(this)

        if (!sessionManager.isLoggedIn()) {
            navigateToLogin()
            return
        }

        if (!bluetoothService.initialize()) {
            showError(getString(R.string.error_bluetooth_not_supported))
            return
        }

        bluetoothService.setCallback(this)
        
        csvDataBuffer.setBatchSize(50)
        csvDataBuffer.setOnBatchReadyListener { file ->
            lifecycleScope.launch {
                uploadFile(file)
            }
        }

        setupHeader()
        setupNavigation()
    }
    
    private fun setupNavigation() {
        val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navController = navHostFragment.navController
        
        val navView: BottomNavigationView = findViewById(R.id.bottom_navigation)
        navView.setupWithNavController(navController)
    }

    private fun setupHeader() {
        binding.tvAppTitle.text = getString(R.string.main_title)
        binding.btnLogout.setOnClickListener {
            showLogoutConfirmation()
        }
    }
    
    fun getSessionUserId(): String {
        return sessionManager.getUserId()
    }
    
    fun getLastSyncTime(): Long {
        return sessionManager.getLastSyncTime()
    }

    fun toggleConnection() {
        if (bluetoothService.isConnected()) {
            disconnectDevice()
        } else {
            if (checkBluetoothPermissions()) {
                if (bluetoothService.isBluetoothEnabled()) {
                    showDeviceSelectionDialog()
                } else {
                    requestEnableBluetooth()
                }
            } else {
                requestBluetoothPermissions()
            }
        }
    }
    
    fun handleGetLocationCommand() {
        if (!bluetoothService.isConnected()) {
            showError("Device not connected")
            return
        }
        lifecycleScope.launch {
            try {
                bluetoothService.sendCommand("location")
                Log.d("MainActivity", "Sent location command")
            } catch (e: Exception) {
                Log.e("MainActivity", "Failed to send location command", e)
                showError("Failed to send command")
            }
        }
    }

    fun performCalibrationCheck(targetWeight: Double, callback: (Boolean) -> Unit) {
        // Cancel any previous debounce job
        calibrationDebounceJob?.cancel()

        isWaitingForCalibrationData = true
        calibrationTargetWeight = targetWeight
        calibrationCallback = callback
        Log.d(TAG, "Calibration check started for target: $targetWeight")

        lifecycleScope.launch {
           try {
               bluetoothService.sendCommand("clear")
               Log.d(TAG, "Sent clear")
               delay(1000) // 1 second gap
               bluetoothService.sendCommand("download")
               Log.d(TAG, "Sent download")
           } catch (e: Exception) {
               Log.e(TAG, "Failed to send command", e)
               triggerCalibrationComparison(forceFail = true)
           }
       }
    }
    
    private fun triggerCalibrationComparison(forceFail: Boolean = false) {
        if (!isWaitingForCalibrationData) return // Prevent multiple triggers

        // Cancel debounce job to be safe
        calibrationDebounceJob?.cancel()
        
        val success = if (forceFail) {
            false
        } else {
            val tolerance = 0.003 // 3 grams
            val diff = abs(secondLastWeight - calibrationTargetWeight)
            diff <= tolerance
        }
        
        Log.d(TAG, "Comparison: SecondLast=$secondLastWeight, Target=$calibrationTargetWeight, Success=$success")
        
        runOnUiThread {
            calibrationCallback?.invoke(success)
        }
        
        // Cleanup
        isWaitingForCalibrationData = false
        calibrationCallback = null
    }

    private fun checkBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestBluetoothPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
        
        ActivityCompat.requestPermissions(this, permissions, BLUETOOTH_PERMISSION_REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == BLUETOOTH_PERMISSION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                if (bluetoothService.isBluetoothEnabled()) {
                    showDeviceSelectionDialog()
                } else {
                    requestEnableBluetooth()
                }
            } else {
                showError(getString(R.string.error_bluetooth_permission))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestEnableBluetooth() {
        try {
            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableBtIntent)
        } catch (e: SecurityException) {
            showError(getString(R.string.error_bluetooth_permission))
        }
    }

    @SuppressLint("MissingPermission")
    private fun showDeviceSelectionDialog() {
        if (!checkBluetoothPermissions()) {
            requestBluetoothPermissions()
            return
        }
        
        val pairedDevices = bluetoothService.getPairedDevices()
        
        if (pairedDevices.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.dialog_select_device)
                .setMessage(R.string.dialog_no_devices)
                .setPositiveButton(R.string.dialog_ok, null)
                .show()
            return
        }

        val dialogView = layoutInflater.inflate(R.layout.dialog_device_list, null)
        val recyclerView = dialogView.findViewById<RecyclerView>(R.id.rvDevices)
        recyclerView.layoutManager = LinearLayoutManager(this)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_select_device)
            .setView(dialogView)
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()

        val adapter = BluetoothDeviceAdapter { device ->
            dialog.dismiss()
            connectToDevice(device)
        }
        recyclerView.adapter = adapter
        adapter.updateDevices(pairedDevices)

        dialog.show()
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        if (!checkBluetoothPermissions()) {
            requestBluetoothPermissions()
            return
        }
        
        lifecycleScope.launch {
            try {
                val success = bluetoothService.connect(device)
                if (success) {
                    val deviceName = try {
                        device.name ?: device.address
                    } catch (e: SecurityException) {
                        device.address
                    }
                    deviceNameFlow.emit(deviceName)
                    connectionStateFlow.emit(true)
                    
                    recentWeights.clear()
                    lastWeight = 0.0
                    secondLastWeight = 0.0
                    
                    delay(500) 
                    bluetoothService.sendCommand("download")
                    
                    startReceiving() 
                }
            } catch (e: SecurityException) {
                showError(getString(R.string.error_bluetooth_permission))
            }
        }
    }

    private fun disconnectDevice() {
        stopReceiving()
        uploadRemainingData()
        bluetoothService.disconnect()
        lifecycleScope.launch { deviceNameFlow.emit("") }
    }

    private fun uploadRemainingData() {
        if (csvDataBuffer.hasData()) {
            val csvFile = csvDataBuffer.forceCreateCsv()
            if (csvFile != null) {
                lifecycleScope.launch {
                    uploadFile(csvFile)
                }
            }
        }
    }

    private fun startReceiving() {
        if (!bluetoothService.isConnected()) {
            showError(getString(R.string.error_connection_failed))
            return
        }
        
        isReceiving = true
        readingsCount = 0
        lastWeight = 0.0
        
        receivingJob = lifecycleScope.launch {
            try {
                bluetoothService.startReceivingData { data ->
                    processReceivedData(data)
                }
            } catch (e: Exception) {
                Log.e("MainActivity", "Error in startReceivingData: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    showError("Error receiving data: ${e.message}")
                }
            } finally {
                withContext(Dispatchers.Main) {
                    isReceiving = false
                }
            }
        }
    }

    private fun stopReceiving() {
        isReceiving = false
        receivingJob?.cancel()
        receivingJob = null
        uploadRemainingData()
    }

    private fun processReceivedData(data: String) {
        if (data.trim().isEmpty()) return
        Log.d(TAG, "RX_RAW: $data")
        
        val lines = data.split(Regex("[\r\n]+")).filter { it.isNotEmpty() }
        
        for (line in lines) {
            processLine(line)
        }
    }
    
    private fun processLine(data: String) {
        Log.d(TAG, "Processing Line: $data")
        
        lifecycleScope.launch {
            dataFlow.emit(data)
        }
        
        val cleanedData = data.trim()

        if (cleanedData.contains("csv begin", ignoreCase = true)) {
            return
        }

        var extractedWeight: Double? = null
        val parts = cleanedData.split(",")
        val weightPart = if (parts.size >= 2) parts[1] else null
        
        if (weightPart != null) {
            val weightRegex = Regex("[+-]?([0-9]*[.])?[0-9]+")
            val match = weightRegex.find(weightPart)
            if (match != null) {
                extractedWeight = match.value.toDoubleOrNull()
            }
        }
        
        if (extractedWeight != null) {
            secondLastWeight = lastWeight
            lastWeight = extractedWeight
            Log.d(TAG, "Updated weights: Last=$lastWeight, SecondLast=$secondLastWeight")
            
            if (isWaitingForCalibrationData) {
                calibrationDebounceJob?.cancel()
                calibrationDebounceJob = lifecycleScope.launch {
                    delay(500) // Wait 500ms for more data
                    Log.w(TAG, "Calibration debounce triggered after 500ms of silence.")
                    triggerCalibrationComparison()
                }
            }
        }
        
        csvDataBuffer.parseAndAddData(cleanedData)
        readingsCount++
    }
    
    private suspend fun uploadFile(file: File) {
        try {
            val requestFile = file.asRequestBody("text/csv".toMediaTypeOrNull())
            val body = MultipartBody.Part.createFormData("file", file.name, requestFile)
            
            val response = ApiClient.apiService.uploadCsv(
                "Bearer ${sessionManager.getToken()}",
                body
            )

            if (response.isSuccessful) {
                file.delete() 
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Upload failed", e)
        }
    }

    private fun showLogoutConfirmation() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_logout_title)
            .setMessage(R.string.dialog_logout_message)
            .setPositiveButton(R.string.dialog_yes) { _, _ ->
                disconnectDevice()
                sessionManager.clearSession()
                navigateToLogin()
            }
            .setNegativeButton(R.string.dialog_no, null)
            .show()
    }

    private fun navigateToLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun showError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
    
    override fun onConnectionStateChanged(state: BluetoothService.ConnectionState) {
        lifecycleScope.launch {
            if (state == BluetoothService.ConnectionState.CONNECTED) {
                connectionStateFlow.emit(true)
            } else if (state == BluetoothService.ConnectionState.DISCONNECTED) {
                connectionStateFlow.emit(false)
            }
        }
        
        when (state) {
            BluetoothService.ConnectionState.CONNECTED -> {
            }
            BluetoothService.ConnectionState.DISCONNECTED -> {
                isReceiving = false
                lifecycleScope.launch { deviceNameFlow.emit("") }
            }
            else -> {}
        }
    }

    override fun onDataReceived(data: String) {
    }

    override fun onError(message: String) {
        runOnUiThread {
            showError(message)
        }
    }
}
