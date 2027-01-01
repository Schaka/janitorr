package com.github.schaka.janitorr.cleanup

import com.github.schaka.janitorr.config.ApplicationProperties
import com.github.schaka.janitorr.config.EpisodeDeletion
import com.github.schaka.janitorr.servarr.data_structures.Tag
import com.github.schaka.janitorr.servarr.sonarr.SonarrClient
import com.github.schaka.janitorr.servarr.sonarr.SonarrProperties
import com.github.schaka.janitorr.servarr.sonarr.episodes.EpisodeResponse
import com.github.schaka.janitorr.servarr.sonarr.series.Season
import com.github.schaka.janitorr.servarr.sonarr.series.SeriesPayload
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class WeeklyEpisodeCleanupScheduleTest {

    @MockK(relaxed = true)
    lateinit var sonarrClient: SonarrClient

    @Test
    fun `cleaning older seasons keeps specials`() {
        val show = mockk<SeriesPayload>(relaxed = true) {
            every { id } returns 1
            every { tags } returns listOf(5)
            every { seasons } returns listOf(Season(true, 0), Season(true, 1), Season(true, 2))
        }
        every { sonarrClient.getAllSeries() } returns listOf(show)
        every { sonarrClient.getAllEpisodes(1, 0) } returns listOf(episode(id = 10, season = 0))
        every { sonarrClient.getAllEpisodes(1, 1) } returns listOf(episode(id = 11, season = 1))

        val schedule = WeeklyEpisodeCleanupSchedule(
            ApplicationProperties(
                mediaDeletion = mockk(),
                tagBasedDeletion = mockk(),
                episodeDeletion = EpisodeDeletion(enabled = true, cleanOlderSeasons = true),
                dryRun = false,
                leavingSoonThresholdOffsetPercent = 5
            ),
            mockk<SonarrProperties> { every { enabled } returns false },
            sonarrClient,
            Tag(5, "janitorr_daily")
        )

        schedule.runSchedule()

        verify(exactly = 1) { sonarrClient.deleteEpisodeFile(11) }
        verify(exactly = 0) { sonarrClient.deleteEpisodeFile(10) }
    }

    private fun episode(id: Int, season: Int) =
        EpisodeResponse(id, 1, null, id, season, 1, null, null, null, "2020-01-01", true)
}
