package com.gram.screentl

import com.google.gson.annotations.SerializedName
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query

// --- DATA MODELS ---
data class DeepLResponse(val translations: List<DeepLTranslation>)
data class DeepLTranslation(val text: String)

data class GoogleResponse(val data: GoogleData)
data class GoogleData(val translations: List<GoogleTranslation>)
data class GoogleTranslation(val translatedText: String)

// --- API INTERFACES ---
interface DeepLApi {
    @POST("v2/translate")
    suspend fun translateText(
        @Header("Authorization") authHeader: String,
        @Query("text") text: String,
        @Query("target_lang") targetLang: String
    ): DeepLResponse
}

interface GoogleApi {
    @POST("language/translate/v2")
    suspend fun translateText(
        @Query("key") apiKey: String,
        @Query("q") text: String,
        @Query("target") targetLang: String
    ): GoogleResponse
}

// --- INSTANCE OBJECT ---
object RetrofitInstance {
    private val deepLRetrofit = Retrofit.Builder()
        .baseUrl("https://api-free.deepl.com/") // Ganti ke api.deepl.com jika akun PRO
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    private val googleRetrofit = Retrofit.Builder()
        .baseUrl("https://translation.googleapis.com/")
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val deepLApi: DeepLApi = deepLRetrofit.create(DeepLApi::class.java)
    val googleApi: GoogleApi = googleRetrofit.create(GoogleApi::class.java)
}