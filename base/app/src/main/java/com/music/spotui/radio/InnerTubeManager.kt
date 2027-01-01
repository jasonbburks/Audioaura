package com.music.spotui.radio

import android.content.Context
import com.metrolist.innertubex.InnerTube
import com.music.spotui.data.sync.YouTubeCookieBridge
import com.music.spotui.di.Graph
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * Singleton wrapper managing a shared [HttpClient] and [InnerTube] instance authenticated
 * through [YouTubeCookieBridge].
 */
object InnerTubeManager {
    @Volatile
    private var syncedCookie: String? = null

    private val innerTubeJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }

    val httpClient: HttpClient by lazy {
        HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(innerTubeJson)
            }
            engine {
                addInterceptor(
                    YouTubeCookieBridge.interceptor {
                        runCatching { Graph.app }.getOrNull()
                    },
                )
            }
        }
    }

    val client: InnerTube by lazy {
        InnerTube(httpClient)
    }

    /**
     * Synchronizes the active YouTube Music session cookies onto [client] before hitting
     * InnerTube search / next / player endpoints.
     */
    suspend fun syncAuth(context: Context? = null, forceFlush: Boolean = false) {
        val ctx = context ?: runCatching { Graph.app }.getOrNull()
        val session = YouTubeCookieBridge.readSession(ctx, forceFlush = forceFlush)
        val cookie = session.cookieHeader?.takeIf { it.isNotBlank() }
        if (cookie != syncedCookie) {
            syncedCookie = cookie
            runCatching {
                client.cookie = cookie
                client.useLoginForBrowse = session.hasAuthCookie
            }
        }
    }

    /** Drops all in-memory YouTube credentials from [client] on disconnect. */
    fun clearAuth() {
        syncedCookie = null
        runCatching {
            client.cookie = null
            client.visitorData = null
            client.useLoginForBrowse = false
        }
    }

    fun close() {
        clearAuth()
        runCatching { httpClient.close() }
    }
}
