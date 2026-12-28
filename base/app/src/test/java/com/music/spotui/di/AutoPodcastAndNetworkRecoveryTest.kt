package com.music.spotui.di

import com.music.spotui.data.entity.SongsModel
import com.music.spotui.ui.components.SpokenSpeedPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AutoPodcastAndNetworkRecoveryTest {

    private fun testEpisode(id: Int, title: String, url: String) = SongsModel(
        id = id,
        title = title,
        album = "Podcast Show",
        singer = "Podcast Host",
        coverUri = "https://example.com/cover.jpg",
        url = url,
        durationMs = 1800000,
    )

    @Test
    fun episodeQueuePlanResolvesStartingIndexAndItems() {
        val ep1 = testEpisode(101, "Episode 1", "spotify:episode:ep1")
        val ep2 = testEpisode(102, "Episode 2", "spotify:episode:ep2")
        val ep3 = testEpisode(103, "Episode 3", "spotify:episode:ep3")
        val episodes = listOf(ep1, ep2, ep3)

        val plan = EpisodeQueuePlan(
            contextUri = EpisodeListQueue.NEW_EPISODES_CONTEXT_URI,
            contextName = "New Episodes",
            episodes = episodes,
            initialIndex = 1,
        )

        assertNotNull(plan)
        assertEquals(1, plan.index)
        assertEquals(ep2.id, plan.current()?.id)
        assertEquals(1, plan.upcoming().size)
        assertEquals(ep3.id, plan.upcoming().first().id)
    }

    @Test
    fun episodeQueuePlanPlayAllStartsFromIndexZeroAndAutoAdvances() {
        val ep1 = testEpisode(201, "Episode A", "spotify:episode:epA")
        val ep2 = testEpisode(202, "Episode B", "spotify:episode:epB")
        val episodes = listOf(ep1, ep2)

        val plan = EpisodeQueuePlan(
            contextUri = EpisodeListQueue.NEW_EPISODES_CONTEXT_URI,
            contextName = "New Episodes",
            episodes = episodes,
            initialIndex = 0,
        )

        assertNotNull(plan)
        assertEquals(0, plan.index)
        assertEquals(ep1.id, plan.current()?.id)

        // Simulate episode completion auto-advance
        val nextEp = plan.stepForward(repeatMode = 0)
        assertNotNull(nextEp)
        assertEquals(ep2.id, nextEp!!.id)
        assertEquals(1, plan.index)
    }

    @Test
    fun spokenSpeedPrefsLocksAndFormatsPodcastSpeed() {
        val formatted15 = SpokenSpeedPrefs.format(1.5f)
        val formatted10 = SpokenSpeedPrefs.format(1.0f)
        assertEquals("1.5", formatted15)
        assertEquals("1", formatted10)
    }
}
