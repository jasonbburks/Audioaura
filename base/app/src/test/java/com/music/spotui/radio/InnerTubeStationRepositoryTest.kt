/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.music.spotui.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InnerTubeStationRepositoryTest {

    @Test
    fun extractIdsParsesMusicAndWatchUrlsWithTrackingParams() {
        val trackingUrl = "https://music.youtube.com/watch?v=6iBCvRdXr80&si=SeT-JynJCm3_h1dQ&drli=1"
        val (vId1, pId1) = InnerTubeStationRepository.extractIds(trackingUrl)
        assertEquals("6iBCvRdXr80", vId1)
        assertNull(pId1)

        val liveUrl = "https://www.youtube.com/live/jfKfPfyJRdk?si=SeT-JynJCm3_h1dQ"
        val (vId2, pId2) = InnerTubeStationRepository.extractIds(liveUrl)
        assertEquals("jfKfPfyJRdk", vId2)
        assertNull(pId2)

        val youtuBeUrl = "https://youtu.be/6iBCvRdXr80?feature=shared"
        val (vId3, pId3) = InnerTubeStationRepository.extractIds(youtuBeUrl)
        assertEquals("6iBCvRdXr80", vId3)
        assertNull(pId3)

        val playlistUrl = "https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"
        val (vId4, pId4) = InnerTubeStationRepository.extractIds(playlistUrl)
        assertNull(vId4)
        assertEquals("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf", pId4)

        val watchAndListUrl = "https://www.youtube.com/watch?v=6iBCvRdXr80&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf&si=abc123"
        val (vId5, pId5) = InnerTubeStationRepository.extractIds(watchAndListUrl)
        assertEquals("6iBCvRdXr80", vId5)
        assertEquals("PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf", pId5)
    }

    @Test
    fun stationResultConvertsToRadioStationCorrectly() {
        val resultLive = YtStationResult(
            id = "6iBCvRdXr80",
            title = "Billy Joel 24/7",
            channelName = "Billy Joel",
            thumbnailUrl = "https://i.ytimg.com/vi/6iBCvRdXr80/hqdefault.jpg",
            isLive = true,
            isStation = false,
            videoId = "6iBCvRdXr80",
        )
        val stationLive = resultLive.toRadioStation()
        assertEquals(RadioSource.YOUTUBE, stationLive.source)
        assertEquals("ytlive-6iBCvRdXr80", stationLive.stationUuid)
        assertEquals("ytlive://6iBCvRdXr80", stationLive.streamUrl)
        assertEquals("Billy Joel 24/7", stationLive.name)
        assertEquals(true, stationLive.isYouTubeLive)

        val resultStation = YtStationResult(
            id = "RDEM12345",
            title = "The Beatles Radio",
            channelName = "The Beatles",
            thumbnailUrl = "https://i.ytimg.com/vi/abc/hqdefault.jpg",
            isLive = false,
            isStation = true,
            playlistId = "RDEM12345",
        )
        val stationStation = resultStation.toRadioStation()
        assertEquals(RadioSource.YOUTUBE, stationStation.source)
        assertEquals("ytstation-RDEM12345", stationStation.stationUuid)
        assertEquals("ytplaylist://RDEM12345", stationStation.streamUrl)
    }
}
