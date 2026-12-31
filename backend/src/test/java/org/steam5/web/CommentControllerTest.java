package org.steam5.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.ResponseEntity;
import org.steam5.domain.CommentModerator;
import org.steam5.domain.GameDate;
import org.steam5.domain.ReactionType;
import org.steam5.service.CommentRateLimiter;
import org.steam5.service.CommentService;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CommentControllerTest {

    private CommentService commentService;
    private CommentRateLimiter commentRateLimiter;
    private CommentController controller;

    @BeforeEach
    void setUp() {
        commentService = mock(CommentService.class);
        commentRateLimiter = mock(CommentRateLimiter.class);
        controller = new CommentController(commentService, commentRateLimiter);
        when(commentRateLimiter.tryAcquireComment(any())).thenReturn(true);
        when(commentRateLimiter.tryAcquireReaction(any())).thenReturn(true);
    }

    private static void assertRejected(ResponseEntity<?> response, int status, String error) {
        assertEquals(status, response.getStatusCode().value());
        assertEquals(error, ((Map<?, ?>) response.getBody()).get("error"));
    }

    @ParameterizedTest
    @MethodSource("commentListCacheControlCases")
    void listComments_usesExpectedCacheControl(int dayOffset, String viewer, String expectedCache) {
        LocalDate day = GameDate.todayUtc().plusDays(dayOffset);
        when(commentService.listComments(day, viewer)).thenReturn(List.of());

        ResponseEntity<?> response = controller.listComments(day.toString(), viewer);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(expectedCache, response.getHeaders().getFirst("Cache-Control"));
        verify(commentService).listComments(day, viewer);
    }

    private static Stream<Arguments> commentListCacheControlCases() {
        return Stream.of(
                Arguments.of(0, null, "private, max-age=30, must-revalidate"),
                Arguments.of(-3, null, "private, max-age=300, must-revalidate"),
                Arguments.of(-3, "viewer", "private, no-store"));
    }

    @Test
    void listComments_rejectsMalformedDate() {
        ResponseEntity<?> response = controller.listComments("not-a-date", null);

        assertRejected(response, 400, "invalid_date");
        verify(commentService, never()).listComments(any(), any());
    }

    @ParameterizedTest
    @MethodSource("invalidCreateCommentRequests")
    void createComment_rejectsInvalidRequestWithoutConsumingRateLimit(
            String date, String steamId, String body, int status, String error) {
        ResponseEntity<?> response = controller.createComment(
                date, steamId, new CommentController.CreateCommentRequest(body));

        assertRejected(response, status, error);
        verify(commentRateLimiter, never()).tryAcquireComment(any());
        verify(commentService, never()).createComment(any(), any(), any());
    }

    private static Stream<Arguments> invalidCreateCommentRequests() {
        String today = GameDate.todayUtc().toString();
        return Stream.of(
                Arguments.of("not-a-date", "u1", "hi", 400, "invalid_date"),
                Arguments.of(GameDate.todayUtc().minusDays(1).toString(), "u1", "hi", 400, "not_current_game_day"),
                Arguments.of(today, null, "hi", 401, "unauthenticated"),
                Arguments.of(today, "u1", "   ", 400, "invalid_body"),
                Arguments.of(today, "u1", "x".repeat(1001), 400, "body_too_long"));
    }

    @Test
    void createComment_returns429WhenRateLimited() {
        when(commentRateLimiter.tryAcquireComment("u1")).thenReturn(false);
        LocalDate today = GameDate.todayUtc();

        ResponseEntity<?> response = controller.createComment(
                today.toString(), "u1", new CommentController.CreateCommentRequest("hi"));

        assertRejected(response, 429, "rate_limit_exceeded");
        verify(commentService, never()).createComment(any(), any(), any());
    }

    @Test
    void createComment_returns201AndDelegatesWhenValid() {
        LocalDate today = GameDate.todayUtc();
        CommentService.CommentDto dto = new CommentService.CommentDto(
                1L, "hi", today + "T12:00:00Z",
                new CommentService.AuthorDto("u1", "Alice", null),
                List.of()
        );
        when(commentService.createComment(eq("u1"), eq(today), eq("hi"))).thenReturn(dto);

        ResponseEntity<?> response = controller.createComment(
                today.toString(), "u1", new CommentController.CreateCommentRequest("  hi  "));

        assertEquals(201, response.getStatusCode().value());
        assertEquals("private, no-store", response.getHeaders().getFirst("Cache-Control"));
        assertSame(dto, response.getBody());
        verify(commentService).createComment(eq("u1"), eq(today), eq("hi"));
    }

    @ParameterizedTest
    @MethodSource("invalidReactionRequests")
    void toggleReaction_rejectsInvalidRequestWithoutConsumingRateLimit(
            String steamId, String reactionType, int status, String error) {
        ResponseEntity<?> response = controller.toggleReaction(
                7L, steamId, new CommentController.ReactionRequest(reactionType));

        assertRejected(response, status, error);
        verify(commentRateLimiter, never()).tryAcquireReaction(any());
        verify(commentService, never()).toggleReaction(any(), any(), any());
    }

    private static Stream<Arguments> invalidReactionRequests() {
        return Stream.of(
                Arguments.of(null, "THUMBS_UP", 401, "unauthenticated"),
                Arguments.of("u1", "NOT_A_REACTION", 400, "invalid_reaction_type"));
    }

    @Test
    void toggleReaction_returns429WhenRateLimited() {
        when(commentRateLimiter.tryAcquireReaction("u1")).thenReturn(false);

        ResponseEntity<?> response = controller.toggleReaction(
                7L, "u1", new CommentController.ReactionRequest("HUG"));

        assertRejected(response, 429, "rate_limit_exceeded");
        verify(commentService, never()).toggleReaction(any(), any(), any());
    }

    @Test
    void toggleReaction_returns200AndDelegatesWhenValid() {
        List<CommentService.ReactionDto> reactions = List.of(
                new CommentService.ReactionDto("HUG", 1L, true, List.of("Alice"))
        );
        when(commentService.toggleReaction(7L, "u1", ReactionType.HUG)).thenReturn(reactions);

        ResponseEntity<?> response = controller.toggleReaction(
                7L, "u1", new CommentController.ReactionRequest("HUG"));

        assertEquals(200, response.getStatusCode().value());
        assertEquals("private, no-store", response.getHeaders().getFirst("Cache-Control"));
        assertSame(reactions, response.getBody());
    }

    @Test
    void archiveComment_returns401WhenUnauthenticated() {
        ResponseEntity<?> response = controller.archiveComment(7L, null);

        assertRejected(response, 401, "unauthenticated");
        verify(commentService, never()).archiveComment(any(), any());
    }

    @Test
    void archiveComment_delegatesWhenAuthenticated() {
        ResponseEntity<?> response = controller.archiveComment(7L, CommentModerator.STEAM_ID);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("private, no-store", response.getHeaders().getFirst("Cache-Control"));
        verify(commentService).archiveComment(7L, CommentModerator.STEAM_ID);
    }
}
