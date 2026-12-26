/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 *
 * Modified by Audioaura (2026-12-26): removed PipePipe and FFmpegKit dependencies
 * and delegated extraction directly to Audioaura's bundled NewPipeExtractor
 * (org.schabi.newpipe.extractor).
 */

package com.maxrave.kotlinytmusicscraper.extractor

import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.response.DownloadProgress
import com.maxrave.logger.Logger
import org.schabi.newpipe.extractor.NewPipe as BraveNewPipe
import org.schabi.newpipe.extractor.ServiceList as BraveServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo as BraveStreamInfo

private const val TAG = "Extractor"

actual class Extractor {
    private val braveNewPipeDownloader = BraveNewPipeDownloaderImpl(proxy = null)

    @Volatile
    private var initialized: Boolean = false

    actual fun init() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            // Only initialize if the host app hasn't already installed its own NewPipe Downloader.
            val hasDownloader = runCatching { BraveNewPipe.getDownloader() != null }.getOrDefault(false)
            if (!hasDownloader) {
                BraveNewPipe.init(braveNewPipeDownloader)
            }
            initialized = true
        }
    }

    actual fun logIn(cookie: String?) {
        // Audioaura passes YouTube cookies directly via Ytmusic.cookie headers.
    }

    actual fun newPipePlayer(videoId: String): List<Pair<Int, String>> {
        init()
        return runCatching {
            val streamInfo =
                BraveStreamInfo.getInfo(BraveServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
            val streamsList = streamInfo.audioStreams + streamInfo.videoStreams + streamInfo.videoOnlyStreams
            streamsList
                .mapNotNull {
                    (it.itagItem?.id ?: return@mapNotNull null) to it.content
                }.also {
                    ExtractSource.record(videoId, "NewPipe")
                    Logger.d(TAG, "extract source=NewPipe itags=${it.map { pair -> pair.first }} for $videoId")
                }
        }.onFailure {
            Logger.w(TAG, "NewPipe extractor failed for $videoId: ${it.message}")
        }.getOrElse { emptyList() }
    }

    actual fun liveHlsUrl(videoId: String): String? {
        init()
        return runCatching {
            BraveStreamInfo.getInfo(BraveServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId").hlsUrl
        }.onFailure {
            Logger.w(TAG, "NewPipe live extraction failed for $videoId: ${it.message}")
        }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?.also {
                ExtractSource.record(videoId, "NewPipe · live")
                Logger.d(TAG, "live HLS from NewPipe for $videoId")
            }
    }

    actual fun mergeAudioVideoDownload(filePath: String): DownloadProgress =
        DownloadProgress.failed("FFmpeg muxing is not bundled in Audioaura")

    actual fun saveAudioWithThumbnail(
        filePath: String,
        track: SongItem,
    ): DownloadProgress =
        DownloadProgress.failed("FFmpeg audio tagging is not bundled in Audioaura")
}
