package com.truescale.syncapp.utils

import java.io.File

class FileScanner {

    /**
     * Scans the specified directory for CSV files and returns the latest one
     * based on the lastModified timestamp.
     *
     * @param directory The directory to scan (typically /storage/emulated/0/Bluetooth/)
     * @return The latest CSV file, or null if no CSV files are found
     */
    fun getLatestCsvFile(directory: File): File? {
        if (!directory.exists()) {
            return null
        }

        if (!directory.isDirectory) {
            return null
        }

        if (!directory.canRead()) {
            return null
        }

        val csvFiles = directory.listFiles { file ->
            file.isFile && 
            file.name.lowercase().endsWith(".csv") &&
            file.canRead()
        }

        if (csvFiles.isNullOrEmpty()) {
            return null
        }

        // Sort by lastModified timestamp (descending) and return the latest
        return csvFiles.maxByOrNull { it.lastModified() }
    }

    /**
     * Gets all CSV files in the directory sorted by lastModified (newest first)
     *
     * @param directory The directory to scan
     * @return List of CSV files sorted by modification time (newest first)
     */
    fun getAllCsvFiles(directory: File): List<File> {
        if (!directory.exists() || !directory.isDirectory || !directory.canRead()) {
            return emptyList()
        }

        val csvFiles = directory.listFiles { file ->
            file.isFile && 
            file.name.lowercase().endsWith(".csv") &&
            file.canRead()
        }

        return csvFiles?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    /**
     * Gets the count of CSV files in the directory
     *
     * @param directory The directory to scan
     * @return Number of CSV files found
     */
    fun getCsvFileCount(directory: File): Int {
        if (!directory.exists() || !directory.isDirectory || !directory.canRead()) {
            return 0
        }

        return directory.listFiles { file ->
            file.isFile && file.name.lowercase().endsWith(".csv")
        }?.size ?: 0
    }

    /**
     * Checks if the Bluetooth folder exists and is accessible
     *
     * @param directory The directory to check
     * @return True if the directory exists, is a directory, and is readable
     */
    fun isDirectoryAccessible(directory: File): Boolean {
        return directory.exists() && directory.isDirectory && directory.canRead()
    }
}
