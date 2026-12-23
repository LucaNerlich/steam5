package org.steam5.web;

import org.junit.jupiter.api.Test;
import org.steam5.domain.Season;
import org.steam5.domain.SeasonStatus;
import org.steam5.repository.UserRepository;
import org.steam5.service.SeasonService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Pins the /api/seasons/{id} JSON shape after replacing the mirror DTO records. */
class SeasonControllerSeasonDetailTest {

    private final SeasonService seasonService = mock(SeasonService.class);
    private final SeasonController controller =
            new SeasonController(seasonService, new SeasonResponseMapper(mock(UserRepository.class)));

    private void stubSeasonAndSummary() {
        final Season season = mock(Season.class);
        when(season.getId()).thenReturn(1L);
        when(season.getSeasonNumber()).thenReturn(1);
        when(season.getStartDate()).thenReturn(LocalDate.of(2026, 1, 1));
        when(season.getEndDate()).thenReturn(LocalDate.of(2026, 1, 30));
        when(season.getStatus()).thenReturn(SeasonStatus.ACTIVE);
        when(season.getAwardsFinalizedAt()).thenReturn(null);
        when(seasonService.findSeason(1L)).thenReturn(Optional.of(season));
        when(seasonService.listAwardsForSeason(1L)).thenReturn(List.of());
        final SeasonService.SeasonSummary summary = new SeasonService.SeasonSummary(
                20L, 100L, 500L, 60L, 5.0, 25.0, 0.6, 3.5, 7L, 30, 12, LocalDate.of(2026, 1, 20));
        when(seasonService.buildSeasonReport(season)).thenReturn(new SeasonService.SeasonReport(summary, List.of()));
        when(seasonService.buildSeasonHighlights(season)).thenReturn(new SeasonService.SeasonDailyHighlights(
                new SeasonService.SeasonDailyHighlights.DailyHighlight(LocalDate.of(2026, 1, 10), 4.5, 8),
                new SeasonService.SeasonDailyHighlights.DailyHighlight(LocalDate.of(2026, 1, 3), 1.5, 6),
                new SeasonService.SeasonDailyHighlights.DailyHighlight(LocalDate.of(2026, 1, 11), 4.2, 9),
                new SeasonService.SeasonDailyHighlights.RoundHighlight(LocalDate.of(2026, 1, 10), 2, 730L, "CS2", 4.8, 7),
                new SeasonService.SeasonDailyHighlights.RoundHighlight(LocalDate.of(2026, 1, 3), 4, 570L, "Dota 2", 1.2, 6)));
    }

    private JsonNode seasonDetailJson() throws Exception {
        final ObjectMapper mapper = new ObjectMapper();
        return mapper.readTree(mapper.writeValueAsString(controller.seasonDetail("1").getBody()));
    }

    @Test
    void seasonDetailSerializesSummaryAndHighlightsFieldNames() throws Exception {
        stubSeasonAndSummary();

        final JsonNode json = seasonDetailJson();

        assertEquals(1, json.get("season").get("seasonNumber").asInt());
        assertEquals(20L, json.get("summary").get("totalPlayers").asLong());
        assertEquals(0.6, json.get("summary").get("hitRate").asDouble(), 1e-9);
        assertEquals("2026-01-20", json.get("summary").get("dataThrough").asText());
        assertEquals("2026-01-10", json.get("highlights").get("highestAvg").get("date").asText());
        assertEquals(4.5, json.get("highlights").get("highestAvg").get("avgScore").asDouble(), 1e-9);
        assertEquals("2026-01-11", json.get("highlights").get("busiest").get("date").asText());
        assertEquals("CS2", json.get("highlights").get("easiestRound").get("appName").asText());
        assertEquals(570L, json.get("highlights").get("hardestRound").get("appId").asLong());
    }

    @Test
    void seasonDetailSerializesAllNullHighlightsWithTheirFieldNames() throws Exception {
        stubSeasonAndSummary();
        when(seasonService.buildSeasonHighlights(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new SeasonService.SeasonDailyHighlights(null, null, null, null, null));

        final JsonNode highlights = seasonDetailJson().get("highlights");

        assertTrue(highlights.has("highestAvg"));
        assertTrue(highlights.has("lowestAvg"));
        assertTrue(highlights.has("busiest"));
        assertTrue(highlights.has("easiestRound"));
        assertTrue(highlights.has("hardestRound"));
        assertTrue(highlights.get("highestAvg").isNull());
        assertTrue(highlights.get("easiestRound").isNull());
    }
}
