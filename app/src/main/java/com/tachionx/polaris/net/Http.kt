package com.tachionx.polaris.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Client HTTP unico, con User-Agent identificabile (richiesto da OSM/Nominatim). */
object Http {
    const val USER_AGENT = "Polaris-Navigator/0.1 (Android; personal use)"

    lateinit var client: OkHttpClient
        private set

    fun init(cacheDir: File) {
        client = OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "http"), 50L * 1024 * 1024))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", USER_AGENT)
                        .build()
                )
            }
            .build()
    }

    /** Per percorsi e ricerca: se un server non risponde in pochi secondi si passa subito al successivo. */
    val quick: OkHttpClient by lazy { client.newBuilder().connectTimeout(7, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build() }

    /** Internet funziona davvero? (prova leggera a un servizio di verifica connessione) */
    suspend fun reachable(): Boolean = withContext(Dispatchers.IO) {
        listOf("https://connectivitycheck.gstatic.com/generate_204", "https://www.cloudflare.com/cdn-cgi/trace").any { u ->
            runCatching {
                client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()
                    .newCall(Request.Builder().url(u).build()).execute().use { it.code in 200..299 }
            }.getOrDefault(false)
        }
    }

    var connectivity: android.net.ConnectivityManager? = null

    /** C'è una rete con accesso a internet? (in dubbio: sì) */
    fun online(): Boolean = runCatching {
        val cm = connectivity ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    suspend fun get(url: String, fast: Boolean = false): String = withContext(Dispatchers.IO) {
        (if (fast) quick else client).newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string() ?: ""
        }
    }

    suspend fun download(url: String, dest: File) = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val tmp = File(dest.parentFile, dest.name + ".part")
            r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(dest)
        }
    }

    suspend fun postJson(url: String, json: String, fast: Boolean = false): String = withContext(Dispatchers.IO) {
        val body = json.toRequestBody("application/json".toMediaType())
        (if (fast) quick else client).newCall(Request.Builder().url(url).post(body).build()).execute().use { r ->
            val text = r.body?.string() ?: ""
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}: ${text.take(200)}")
            text
        }
    }

    suspend fun postForm(url: String, field: String, value: String): String = withContext(Dispatchers.IO) {
        val body = ("$field=" + enc(value)).toRequestBody("application/x-www-form-urlencoded".toMediaType())
        client.newCall(Request.Builder().url(url).post(body).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string() ?: ""
        }
    }
}
