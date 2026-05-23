package com.truescale.syncapp.utils

import android.content.Context
import android.content.SharedPreferences

class SessionManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREF_NAME,
        Context.MODE_PRIVATE
    )

    companion object {
        private const val PREF_NAME = "TruescaleSession"
        private const val KEY_TOKEN = "jwt_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_LAST_SYNCED_TIMESTAMP = "last_synced_timestamp"
        private const val KEY_LAST_SYNCED_FILENAME = "last_synced_filename"
        private const val KEY_LAST_SYNC_TIME = "last_sync_time"
    }

    // Token Management
    fun saveToken(token: String) {
        prefs.edit().putString(KEY_TOKEN, token).apply()
    }

    fun getToken(): String? {
        return prefs.getString(KEY_TOKEN, null)
    }

    // User ID Management
    fun saveUserId(userId: String) {
        prefs.edit().putString(KEY_USER_ID, userId).apply()
    }

    fun getUserId(): String {
        return prefs.getString(KEY_USER_ID, "") ?: ""
    }

    // Last Synced File Timestamp (to avoid re-uploading same file)
    fun saveLastSyncedFileTimestamp(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_SYNCED_TIMESTAMP, timestamp).apply()
    }

    fun getLastSyncedFileTimestamp(): Long {
        return prefs.getLong(KEY_LAST_SYNCED_TIMESTAMP, 0)
    }

    // Last Synced File Name
    fun saveLastSyncedFileName(fileName: String) {
        prefs.edit().putString(KEY_LAST_SYNCED_FILENAME, fileName).apply()
    }

    fun getLastSyncedFileName(): String {
        return prefs.getString(KEY_LAST_SYNCED_FILENAME, "") ?: ""
    }

    // Last Sync Time
    fun saveLastSyncTime(time: Long) {
        prefs.edit().putLong(KEY_LAST_SYNC_TIME, time).apply()
    }

    fun getLastSyncTime(): Long {
        return prefs.getLong(KEY_LAST_SYNC_TIME, 0)
    }

    // Session Check
    fun isLoggedIn(): Boolean {
        return getToken() != null
    }

    // Clear Session (Logout)
    fun clearSession() {
        prefs.edit().apply {
            remove(KEY_TOKEN)
            remove(KEY_USER_ID)
            // Keep sync history preferences
            apply()
        }
    }

    // Full Clear (including sync history)
    fun clearAll() {
        prefs.edit().clear().apply()
    }
}
