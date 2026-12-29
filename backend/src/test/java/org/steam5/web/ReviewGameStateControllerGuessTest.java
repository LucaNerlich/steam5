package org.steam5.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.steam5.domain.Guess;
import org.steam5.domain.ReviewGamePick;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Covers the anonymous {@code /guess} endpoint (which is not rate-limited — see
 * the removal of AnonymousGuessLimiter) and the authenticated {@code /guess-auth}
 * bucket-label validation.
 */
public class ReviewGameStateControllerGuessTest {

    private static final Long LIVE_APP_ID = 42L;
    private static final Long HISTORICAL_APP_ID = 7L;

    private final ReviewGameStateControllerFixture fixture = new ReviewGameStateControllerFixture();

    @BeforeEach
    void setUp() {
        when(fixture.service.generateDailyPicks()).thenReturn(
                List.of(new ReviewGamePick(1L, LocalDate.now(), LIVE_APP_ID, OffsetDateTime.now())));
        when(fixture.service.getTotalReviewCountForApp(LIVE_APP_ID)).thenReturn(500);
        when(fixture.service.getTotalReviewCountForApp(HISTORICAL_APP_ID)).thenReturn(50);
        when(fixture.service.inferBucket(500)).thenReturn("101-1000");
        when(fixture.service.inferBucket(50)).thenReturn("1-100");
        when(fixture.service.getBucketLabels()).thenReturn(List.of("1-100", "101-1000", "1001+"));
    }

    @Test
    void submitGuess_revealsTheAnswerForALiveAppId() {
        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuess(new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "101-1000"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals("101-1000", res.getBody().actualBucket());
        assertEquals(500, res.getBody().totalReviews());
    }

    @Test
    void submitGuess_isNotLimitedAcrossRepeatedCalls() {
        // Anonymous play must not be throttled by a shared/IP-based limiter: a
        // single shared outbound IP (server-side callers) previously rejected
        // every caller after the first. Repeat submissions now all succeed.
        for (int i = 0; i < 5; i++) {
            final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                    fixture.controller.submitGuess(new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "101-1000"));
            assertEquals(200, res.getStatusCode().value());
        }
    }

    @Test
    void submitGuess_rejectsUnknownBucketBeforeRevealing() {
        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuess(new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "not-a-bucket"));

        assertEquals(400, res.getStatusCode().value());
    }

    @Test
    void submitGuess_historicalAppIdStillRevealsTheAnswer() {
        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuess(new ReviewGameStateController.GuessRequest(HISTORICAL_APP_ID, "1-100"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals("1-100", res.getBody().actualBucket());
    }

    @Test
    void submitGuessAuthenticated_rejectsABucketGuessOutsideTheKnownLabels() {
        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuessAuthenticated("u1",
                        new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "not-a-bucket"));

        assertEquals(400, res.getStatusCode().value());
        verifyNoInteractions(fixture.guessRepository);
    }

    @Test
    void submitGuess_gradesTheOpenEndedTopLabelByEqualityNotByItsParsedRange() {
        // Labels are built as [..., "101-1000", "<lastBoundary>+"] from the configured
        // boundaries, so the open-ended label carries the same number that closes the
        // bucket below it: "1000+" parses to a lower bound of 1000, while a total of
        // exactly 1000 is in "101-1000". Grading "1000+" as correct for that total is
        // the drift this test pins down (a parsed range would accept it).
        when(fixture.service.getBucketLabels()).thenReturn(List.of("1-100", "101-1000", "1000+"));
        when(fixture.service.getTotalReviewCountForApp(LIVE_APP_ID)).thenReturn(1000);
        when(fixture.service.inferBucket(1000)).thenReturn("101-1000");

        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuess(new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "1000+"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals("101-1000", res.getBody().actualBucket());
        assertFalse(res.getBody().correct());
    }

    @Test
    void submitGuess_gradesAMatchingLabelAsCorrect() {
        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuess(new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "101-1000"));

        assertEquals(200, res.getStatusCode().value());
        assertTrue(res.getBody().correct());
    }

    @Test
    void submitGuessAuthenticated_returnsThePersistedRowWhenAConcurrentInsertWins() {
        // Issue #203: the exists-check misses, the insert loses the race against
        // ix_guess_steam_date_round, and the handler must answer 200 from the
        // winner's committed row. With an ambient @Transactional this path was a
        // 500: the failed insert marked the transaction rollback-only and the
        // commit at method exit threw UnexpectedRollbackException.
        final Guess persisted = new Guess(9L, "u1", LocalDate.now(), 1, LIVE_APP_ID,
                "101-1000", "101-1000", 4, OffsetDateTime.now());
        when(fixture.guessRepository.findBySteamIdAndGameDateAndRoundIndex("u1", LocalDate.now(), 1))
                .thenReturn(Optional.empty(), Optional.of(persisted));
        when(fixture.guessRepository.save(any()))
                .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint"));

        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuessAuthenticated("u1",
                        new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "101-1000"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals(500, res.getBody().totalReviews());
        assertEquals("101-1000", res.getBody().actualBucket());
        assertTrue(res.getBody().correct());
        // The loser persisted nothing, so the throughput counter must not move.
        assertTrue(fixture.meterRegistry.find("steam5.guesses").counters().isEmpty());
    }

    @Test
    void submitGuessAuthenticated_replacesAStaleGuessForAnotherApp() {
        // Picks regenerated for the same date leave an old row at the same round index; a
        // 200 with that app's bucket used to be returned without storing the new guess.
        final LocalDate today = LocalDate.now();
        final Guess stale = new Guess(7L, "u1", today, 1, HISTORICAL_APP_ID,
                "1-100", "1-100", 5, OffsetDateTime.now());
        when(fixture.guessRepository.findBySteamIdAndGameDateAndRoundIndex("u1", today, 1))
                .thenReturn(Optional.of(stale));

        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuessAuthenticated("u1",
                        new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "101-1000"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals(LIVE_APP_ID, res.getBody().appId());
        // The stale row is replaced through the create path, so created_at and the
        // throughput counter are set in one place instead of being kept from the old row.
        verify(fixture.guessRepository).delete(stale);
        final ArgumentCaptor<Guess> saved = ArgumentCaptor.forClass(Guess.class);
        verify(fixture.guessRepository).save(saved.capture());
        assertEquals(LIVE_APP_ID, saved.getValue().getAppId());
        assertEquals("101-1000", saved.getValue().getSelectedBucket());
        assertEquals("101-1000", saved.getValue().getActualBucket());
        assertNotNull(saved.getValue().getCreatedAt());
    }

    @Test
    void submitGuessAuthenticated_gradesFromTheAnswerRecordedOnThePick() {
        // The mutable steam_app_reviews snapshot moved to a different bucket after the
        // pick was generated; the recorded answer must decide the points, otherwise the
        // stored guess disagrees with /my/today and the archive for the same round.
        final ReviewGamePick recorded = new ReviewGamePick(1L, LocalDate.now(), LIVE_APP_ID, OffsetDateTime.now());
        recorded.recordAnswer(1000, "101-1000");
        when(fixture.service.generateDailyPicks()).thenReturn(List.of(recorded));
        when(fixture.service.getTotalReviewCountForApp(LIVE_APP_ID)).thenReturn(500);
        when(fixture.service.inferBucket(500)).thenReturn("1-100");
        when(fixture.guessRepository.findBySteamIdAndGameDateAndRoundIndex("u1", LocalDate.now(), 1))
                .thenReturn(Optional.empty());

        final ResponseEntity<ReviewGameStateController.GuessResponse> res =
                fixture.controller.submitGuessAuthenticated("u1",
                        new ReviewGameStateController.GuessRequest(LIVE_APP_ID, "101-1000"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals(1000, res.getBody().totalReviews());
        assertEquals("101-1000", res.getBody().actualBucket());
        assertTrue(res.getBody().correct());

        final ArgumentCaptor<Guess> saved = ArgumentCaptor.forClass(Guess.class);
        verify(fixture.guessRepository).save(saved.capture());
        assertEquals("101-1000", saved.getValue().getActualBucket());
    }

    @Test
    void submitGuessAuthenticated_isNotWrappedInATransaction() throws Exception {
        // Transaction-semantics guard (issue #203): a transaction around the
        // handler lets a caught duplicate-key violation mark it rollback-only,
        // turning the idempotent 200 into an UnexpectedRollbackException (500)
        // at commit time. Spring falls back to the declaring class' annotation,
        // so pin both spellings.
        final Method method = ReviewGameStateController.class.getMethod(
                "submitGuessAuthenticated", String.class, ReviewGameStateController.GuessRequest.class);
        assertNull(method.getAnnotation(Transactional.class),
                "submitGuessAuthenticated must not run in an ambient transaction");
        assertNull(ReviewGameStateController.class.getAnnotation(Transactional.class),
                "a class-level @Transactional would wrap submitGuessAuthenticated too");
    }
}
