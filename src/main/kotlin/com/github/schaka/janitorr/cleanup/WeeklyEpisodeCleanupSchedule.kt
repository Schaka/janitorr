package com.github.schaka.janitorr.cleanup

import com.github.schaka.janitorr.config.ApplicationProperties
import com.github.schaka.janitorr.servarr.data_structures.Tag
import com.github.schaka.janitorr.servarr.sonarr.SonarrClient
import com.github.schaka.janitorr.servarr.sonarr.SonarrProperties
import com.github.schaka.janitorr.servarr.sonarr.episodes.MonitoringRequest
import com.github.schaka.janitorr.servarr.sonarr.series.Season
import com.github.schaka.janitorr.servarr.sonarr.series.SeriesPayload
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * This class works differently than the other schedules because it covers one special use case.
 * TV shows only (mostly daily episodes), regarding only the latest season or x amount of latest episodes.
 */
@Profile("!leyden")
@Service
class WeeklyEpisodeCleanupSchedule(
        val applicationProperties: ApplicationProperties,
        val sonarrProperties: SonarrProperties,
        val sonarrClient: SonarrClient,

        var episodeTag: Tag = Tag(Integer.MIN_VALUE, "Not_Set")
): Schedule {

    companion object {
        private val log = LoggerFactory.getLogger(this::class.java.enclosingClass)
    }

    init {
        if (sonarrProperties.enabled && !applicationProperties.trainingRun) {
            episodeTag = sonarrClient.getAllTags().firstOrNull { it.label == applicationProperties.episodeDeletion.tag } ?: episodeTag
        }
    }

    override fun runSchedule() {

        if (!applicationProperties.episodeDeletion.enabled) {
            log.info("Episode based cleanup disabled, do nothing")
            return
        }

        val today = LocalDateTime.now()
        val series = sonarrClient.getAllSeries().filter { it.tags.contains(episodeTag.id) }

        for (show in series) {

            if (show.seasons.isEmpty()) {
                log.warn("No seasons found for ${show.cleanTitle} - ID: ${show.id}")
                continue
            }

            val latestSeason = show.seasons.maxBy { season -> season.seasonNumber }
            deleteOlderSeasons(show, latestSeason)

            val episodes = sonarrClient.getAllEpisodes(show.id, latestSeason.seasonNumber)
                .filter { it.airDate != null }
                .filter { LocalDate.parse(it.airDate!!) <= today.toLocalDate() }
                .toMutableList()

            val episodesHistory = sonarrClient.getHistory(show.id, latestSeason.seasonNumber)
                    .sortedBy { parseDate(it.date)}
                    .distinctBy { it.episodeId }

            log.info("Deleting single episodes of ${show.title}")

            // Delete by age
            for (episodeHistory in episodesHistory) {
                val episode = episodes.firstOrNull { it.seriesId == episodeHistory.seriesId && it.id == episodeHistory.episodeId }
                if (episode == null) {
                    log.debug("No matching episode found for history entry of ${show.title} - episode ID: ${episodeHistory.episodeId}")
                    continue
                }
                val grabDate = parseDate(episodeHistory.date)
                if (grabDate + applicationProperties.episodeDeletion.maxAge <= today) {
                    log.trace("Deleting episode ${episode.episodeNumber} of ${show.title} S${latestSeason.seasonNumber} because of its age")

                    if (episode.episodeFileId != null && episode.episodeFileId != 0) {
                        if (!applicationProperties.dryRun) {
                            sonarrClient.changeMonitoringStatus(MonitoringRequest(listOf(episode.id)))
                            sonarrClient.deleteEpisodeFile(episode.episodeFileId)
                            episodes.remove(episode)
                        }
                    }
                }
            }

            // Delete by count
            if (episodes.size > applicationProperties.episodeDeletion.maxEpisodes) {
                val leftoverEpisodes = episodes.sortedByDescending { it.episodeNumber }.take(applicationProperties.episodeDeletion.maxEpisodes)
                episodes.removeAll(leftoverEpisodes) // remove the most recent episodes from the list, as we want to keep those

                for (episode in episodes) {
                    log.trace("Deleting episode ${episode.episodeNumber} of ${show.title} S${latestSeason.seasonNumber} because there are too many episodes")

                    if (episode.episodeFileId != null && episode.episodeFileId != 0) {
                        if (!applicationProperties.dryRun) {
                            sonarrClient.changeMonitoringStatus(MonitoringRequest(listOf(episode.id)))
                            sonarrClient.deleteEpisodeFile(episode.episodeFileId)
                        }
                    }
                }
            }
        }

    }

    private fun deleteOlderSeasons(show: SeriesPayload, latestSeason: Season) {
        if (applicationProperties.episodeDeletion.cleanOlderSeasons) {

            // Season 0 holds the specials, which are not older than any season
            val otherSeasons = show.seasons.filter { season -> season.seasonNumber in 1..<latestSeason.seasonNumber }

            for (season in otherSeasons) {
                val episodes = sonarrClient.getAllEpisodes(show.id, season.seasonNumber)
                for (episode in episodes) {
                    log.trace("Deleting episode ${episode.episodeNumber} of ${show.title} S${season.seasonNumber} because it's part of an older season")
                    if (episode.episodeFileId != null && episode.episodeFileId != 0) {
                        if (!applicationProperties.dryRun) {
                            sonarrClient.changeMonitoringStatus(MonitoringRequest(listOf(episode.id)))
                            sonarrClient.deleteEpisodeFile(episode.episodeFileId)
                        }
                    }
                }
            }

        }
    }

    private fun parseDate(date: String): LocalDateTime {
        return LocalDateTime.parse(date.dropLast(1))
    }

}