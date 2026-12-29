package org.steam5.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.ResponseEntity;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.ReviewGamePick;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Covers the archive answers endpoint: it must serve a finished day's answers,
 * and must never reveal a live (today) or future day's answers — doing so would
 * be an unrestricted answer oracle that bypasses the anonymous guess limiter.
 */
public class ReviewGameStateControllerDayAnswersTest {

    private final ReviewGameStateControllerFixture fixture = new ReviewGameStateControllerFixture();

    @Test
    void getDayAnswers_returnsAnswersForAPastDay() {
        final LocalDate past = GameDate.todayUtc().minusDays(1);
        when(fixture.pickRepository.findByPickDate(past)).thenReturn(List.of(
                new ReviewGamePick(1L, past, 42L, OffsetDateTime.now()),
                new ReviewGamePick(2L, past, 43L, OffsetDateTime.now())));
        when(fixture.service.getTotalReviewCountForApp(42L)).thenReturn(500);
        when(fixture.service.getTotalReviewCountForApp(43L)).thenReturn(50);
        when(fixture.service.inferBucket(500)).thenReturn("101-1000");
        when(fixture.service.inferBucket(50)).thenReturn("1-100");

        final ResponseEntity<List<ReviewGameStateController.DayAnswer>> res =
                fixture.controller.getDayAnswers(past.toString());

        assertEquals(200, res.getStatusCode().value());
        assertNotNull(res.getBody());
        assertEquals(2, res.getBody().size());
        assertEquals(42L, res.getBody().getFirst().appId());
        assertEquals(500, res.getBody().getFirst().totalReviews());
        assertEquals("101-1000", res.getBody().getFirst().actualBucket());
        assertEquals("public, max-age=31536000, immutable", res.getHeaders().getCacheControl());
    }

    @Test
    void getDayAnswers_usesStoredAnswerNotCurrentReviews() {
        final LocalDate past = GameDate.todayUtc().minusDays(1);
        final ReviewGamePick pick = new ReviewGamePick(1L, past, 42L, OffsetDateTime.now());
        pick.recordAnswer(855, "112-855");
        when(fixture.pickRepository.findByPickDate(past)).thenReturn(List.of(pick));
        // The live snapshot has moved past the boundary since the round was played.
        when(fixture.service.getTotalReviewCountForApp(42L)).thenReturn(856);

        final ResponseEntity<List<ReviewGameStateController.DayAnswer>> res =
                fixture.controller.getDayAnswers(past.toString());

        assertEquals(200, res.getStatusCode().value());
        assertNotNull(res.getBody());
        assertEquals(855, res.getBody().getFirst().totalReviews());
        assertEquals("112-855", res.getBody().getFirst().actualBucket());
    }

    @Test
    void myDay_usesTheRecordedTotalNotTheCurrentSnapshot() {
        final LocalDate past = GameDate.todayUtc().minusDays(1);
        final ReviewGamePick pick = new ReviewGamePick(1L, past, 42L, OffsetDateTime.now());
        pick.recordAnswer(855, "112-855");
        when(fixture.pickRepository.findByPickDate(past)).thenReturn(List.of(pick));
        when(fixture.guessRepository.findAllForDay("u1", past)).thenReturn(List.of(
                new Guess(1L, "u1", past, 1, 42L, "112-855", "112-855", 5, OffsetDateTime.now())));
        // The live snapshot has moved past the boundary since the round was played.
        when(fixture.service.getTotalReviewCountForApp(42L)).thenReturn(856);

        final ResponseEntity<?> res = fixture.controller.myDay(past.toString(), "u1");

        assertEquals(200, res.getStatusCode().value());
        final List<?> body = (List<?>) res.getBody();
        assertNotNull(body);
        final ReviewGameStateController.MyGuessDto guess = (ReviewGameStateController.MyGuessDto) body.getFirst();
        assertEquals(855, guess.totalReviews());
        assertEquals("112-855", guess.actualBucket());
    }

    @ParameterizedTest
    @MethodSource("rejectedDates")
    void getDayAnswers_rejectsInvalidOrNonHistoricalDatesWithoutQuerying(String date, int status) {
        final ResponseEntity<List<ReviewGameStateController.DayAnswer>> res =
                fixture.controller.getDayAnswers(date);

        assertEquals(status, res.getStatusCode().value());
        verifyNoInteractions(fixture.pickRepository, fixture.service);
    }

    private static Stream<Arguments> rejectedDates() {
        return Stream.of(
                Arguments.of("not-a-date", 400),
                Arguments.of(GameDate.todayUtc().toString(), 404),
                Arguments.of(GameDate.todayUtc().plusDays(1).toString(), 404));
    }

    @Test
    void getDayAnswers_returns404ForADayWithoutPicks() {
        final LocalDate past = GameDate.todayUtc().minusDays(5);
        when(fixture.pickRepository.findByPickDate(past)).thenReturn(List.of());

        final ResponseEntity<List<ReviewGameStateController.DayAnswer>> res =
                fixture.controller.getDayAnswers(past.toString());

        assertEquals(404, res.getStatusCode().value());
    }
}
