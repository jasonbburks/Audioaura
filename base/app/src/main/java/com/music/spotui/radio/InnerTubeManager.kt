package com.music.spotui.radio

import com.metrolist.innertubex.InnerTube
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

/**
 * Singleton wrapper managing a shared [HttpClient] and [InnerTube] instance.
 */
object InnerTubeManager {
    val httpClient: HttpClient by lazy {
        HttpClient(OkHttp)
    }

    val client: InnerTube by lazy {
        InnerTube(httpClient)
    }

    fun close() {
        runCatching { httpClient.close() }
    }
}
