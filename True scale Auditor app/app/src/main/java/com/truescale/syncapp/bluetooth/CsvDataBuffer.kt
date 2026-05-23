package com.truescale.syncapp.bluetooth

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

data class WeightReading(
    val timestamp: Long,
    val weight: Double,
    val unit: String = "kg",
    val rawData: String = ""
)

class CsvDataBuffer(private val context: Context) {

    companion object {
        private const val TAG = "CsvDataBuffer"
        private const val CSV_HEADER = "timestamp,datetime,weight,unit"
        private const val DEFAULT_BATCH_SIZE = 10
    }

    private val dataBuffer = CopyOnWriteArrayList<WeightReading>()
    private var batchSize = DEFAULT_BATCH_SIZE
    private var onBatchReady: ((File) -> Unit)? = null
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    fun setBatchSize(size: Int) {
        batchSize = size
    }

    fun setOnBatchReadyListener(listener: (File) -> Unit) {
        onBatchReady = listener
    }

    fun parseAndAddData(rawData: String): Boolean {
        Log.d(TAG, "parseAndAddData called with: '$rawData' (length=${rawData.length})")
        
        try {
            val reading = parseWeightData(rawData)
            
            if (reading != null) {
                dataBuffer.add(reading)
                Log.d(TAG, "✓ Added reading: weight=${reading.weight}, unit=${reading.unit}, timestamp=${reading.timestamp}, buffer_size=${dataBuffer.size}")

                if (dataBuffer.size >= batchSize) {
                    Log.d(TAG, "Batch ready (size=${dataBuffer.size} >= $batchSize), creating CSV")
                    val csvFile = createCsvFile()
                    if (csvFile != null) {
                        onBatchReady?.invoke(csvFile)
                    }
                }
                return true
            } else {
                Log.w(TAG, "✗ Failed to parse: '$rawData'")
            }
        } catch (e: Exception) {
            Log.e(TAG, "✗ Error parsing data: ${e.message}", e)
        }
        return false
    }

    private fun parseWeightData(rawData: String): WeightReading? {
        val trimmedData = rawData.trim()
        
        if (trimmedData.isEmpty()) return null

        return try {
            when {
                trimmedData.startsWith("{") && trimmedData.endsWith("}") -> {
                    parseJsonFormat(trimmedData)
                }
                
                trimmedData.contains(",") -> {
                    parseCsvFormat(trimmedData)
                }
                
                else -> {
                    parseSimpleFormat(trimmedData)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Parse error for: $trimmedData - ${e.message}")
            null
        }
    }

    private fun parseJsonFormat(data: String): WeightReading? {
        val weightPattern = Regex(""""weight"\s*:\s*([0-9.]+)""")
        val unitPattern = Regex(""""unit"\s*:\s*"([^"]+)"""")
        val timestampPattern = Regex(""""timestamp"\s*:\s*(\d+)""")

        val weightMatch = weightPattern.find(data)
        val unitMatch = unitPattern.find(data)
        val timestampMatch = timestampPattern.find(data)

        val weight = weightMatch?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        val unit = unitMatch?.groupValues?.get(1) ?: "kg"
        val timestamp = timestampMatch?.groupValues?.get(1)?.toLongOrNull() ?: System.currentTimeMillis()

        return WeightReading(
            timestamp = timestamp,
            weight = weight,
            unit = unit,
            rawData = data
        )
    }

    private fun parseCsvFormat(data: String): WeightReading? {
        Log.d(TAG, "Parsing CSV format: '$data'")
        val parts = data.split(",").map { it.trim() }
        Log.d(TAG, "Split into ${parts.size} parts: $parts")
        
        return when {
            parts.size >= 2 -> {
                val timestampStr = parts.getOrNull(0) ?: ""
                val weightStr = parts.getOrNull(1) ?: ""
                val unitStr = parts.getOrNull(2) ?: "kg"
                
                Log.d(TAG, "CSV parts: timestamp='$timestampStr', weight='$weightStr', unit='$unitStr'")
                
                val timestamp = timestampStr.toLongOrNull() ?: System.currentTimeMillis()
                val weight = weightStr.toDoubleOrNull() ?: run {
                    Log.e(TAG, "Failed to parse weight: '$weightStr'")
                    return null
                }
                
                Log.d(TAG, "CSV parsed: weight=$weight, timestamp=$timestamp")
                
                WeightReading(
                    timestamp = timestamp,
                    weight = weight,
                    unit = unitStr,
                    rawData = data
                )
            }
            parts.size == 1 -> {
                val weight = parts[0].toDoubleOrNull() ?: return null
                WeightReading(
                    timestamp = System.currentTimeMillis(),
                    weight = weight,
                    unit = "kg",
                    rawData = data
                )
            }
            else -> {
                Log.e(TAG, "CSV format invalid: expected 2+ parts, got ${parts.size}")
                null
            }
        }
    }

    private fun parseSimpleFormat(data: String): WeightReading? {
        val numberPattern = Regex("""([0-9]+\.?[0-9]*)\s*(kg|g|lb|oz)?""", RegexOption.IGNORE_CASE)
        val match = numberPattern.find(data) ?: return null

        val weight = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = match.groupValues.getOrNull(2)?.lowercase() ?: "kg"

        return WeightReading(
            timestamp = System.currentTimeMillis(),
            weight = weight,
            unit = unit,
            rawData = data
        )
    }

    fun createCsvFile(): File? {
        if (dataBuffer.isEmpty()) {
            Log.w(TAG, "No data to write to CSV")
            return null
        }

        try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "truescale_data_$timestamp.csv"
            val cacheDir = context.cacheDir
            val csvFile = File(cacheDir, fileName)

            FileWriter(csvFile).use { writer ->
                writer.appendLine(CSV_HEADER)
                
                val dataToWrite = ArrayList(dataBuffer)
                dataBuffer.clear()

                for (reading in dataToWrite) {
                    val formattedDate = dateFormat.format(Date(reading.timestamp))
                    val line = "${reading.timestamp},$formattedDate,${reading.weight},${reading.unit}"
                    writer.appendLine(line)
                }
            }

            Log.i(TAG, "Created CSV file: ${csvFile.absolutePath} with ${csvFile.length()} bytes")
            return csvFile

        } catch (e: Exception) {
            Log.e(TAG, "Error creating CSV file: ${e.message}")
            return null
        }
    }

    fun forceCreateCsv(): File? {
        return createCsvFile()
    }

    fun getBufferSize(): Int = dataBuffer.size

    fun clearBuffer() {
        dataBuffer.clear()
    }

    fun hasData(): Boolean = dataBuffer.isNotEmpty()
}
