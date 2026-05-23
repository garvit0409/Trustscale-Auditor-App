package com.truescale.syncapp.api

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object ApiClient {

    /*
     * ============================================================
     * CONFIGURATION REQUIRED - UPDATE THIS URL BEFORE BUILDING
     * ============================================================
     * 
     * Replace the BASE_URL below with your actual backend URL:
     * 
     * For Replit deployment (after publishing):
     *   https://your-app-name.replit.app/
     * 
     * For Replit development (before publishing):
     *   https://cb60f98e-da44-4e97-9a7a-208cb630c5ca-00-1fl80c9uvu272.kirk.replit.dev/
     * 
     * For Android Emulator testing (same machine):
     *   http://10.0.2.2:5000/
     * 
     * For physical device on same WiFi network:
     *   http://YOUR_COMPUTER_IP:5000/
     * 
     * ============================================================
     */
    private const val BASE_URL = "https://cb60f98e-da44-4e97-9a7a-208cb630c5ca-00-1fl80c9uvu272.kirk.replit.dev/"

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BODY
    }

    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val retrofit = Retrofit.Builder()
        .baseUrl(BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val apiService: ApiService = retrofit.create(ApiService::class.java)
}
