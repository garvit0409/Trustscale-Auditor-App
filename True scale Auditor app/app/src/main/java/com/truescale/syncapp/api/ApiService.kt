package com.truescale.syncapp.api

import okhttp3.MultipartBody
import retrofit2.Response
import retrofit2.http.*

interface ApiService {

    @POST("login")
    suspend fun login(@Body request: LoginRequest): Response<LoginResponse>

    @GET("verify")
    suspend fun verifyToken(@Header("Authorization") token: String): Response<VerifyResponse>

    @Multipart
    @POST("upload-csv")
    suspend fun uploadCsv(
        @Header("Authorization") token: String,
        @Part file: MultipartBody.Part
    ): Response<UploadResponse>

    @GET("sync-history")
    suspend fun getSyncHistory(
        @Header("Authorization") token: String,
        @Query("limit") limit: Int = 20
    ): Response<SyncHistoryResponse>
}

// Request Models
data class LoginRequest(
    val userId: String,
    val password: String
)

// Response Models
data class LoginResponse(
    val token: String,
    val userId: String?,
    val message: String?
)

data class VerifyResponse(
    val valid: Boolean,
    val userId: String?,
    val expiresAt: String?
)

data class UploadResponse(
    val inserted: Int,
    val fileName: String?,
    val message: String?,
    val recordId: String?
)

data class SyncHistoryResponse(
    val history: List<SyncLogEntry>,
    val count: Int
)

data class SyncLogEntry(
    val _id: String?,
    val userId: String?,
    val fileName: String?,
    val fileSize: Long?,
    val rowsInserted: Int,
    val status: String?,
    val errorMessage: String?,
    val syncedAt: String?
)
