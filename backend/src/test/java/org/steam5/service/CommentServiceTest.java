package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.steam5.domain.Comment;
import org.steam5.domain.CommentModerator;
import org.steam5.domain.CommentReaction;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.ReactionType;
import org.steam5.domain.ReviewGamePick;
import org.steam5.domain.User;
import org.steam5.http.ReviewGameException;
import org.steam5.repository.CommentReactionRepository;
import org.steam5.repository.CommentRepository;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.ReviewGamePickRepository;
import org.steam5.repository.UserRepository;
import org.steam5.testsupport.Projections;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CommentServiceTest {

    private CommentRepository commentRepository;
    private CommentReactionRepository commentReactionRepository;
    private GuessRepository guessRepository;
    private ReviewGamePickRepository pickRepository;
    private UserRepository userRepository;
    private DomainCacheEvictor cacheEvictor;
    private CommentService service;

    /** Aligns with {@link GameDate#todayUtc()} so write-path tests exercise the happy path. */
    private LocalDate day;

    @BeforeEach
    void setUp() {
        day = GameDate.todayUtc();
        commentRepository = mock(CommentRepository.class);
        commentReactionRepository = mock(CommentReactionRepository.class);
        guessRepository = mock(GuessRepository.class);
        pickRepository = mock(ReviewGamePickRepository.class);
        userRepository = mock(UserRepository.class);
        cacheEvictor = mock(DomainCacheEvictor.class);
        service = new CommentService(
                commentRepository,
                commentReactionRepository,
                guessRepository,
                pickRepository,
                userRepository,
                cacheEvictor
        );
    }

    private void assertDayNotComplete(List<ReviewGamePick> picks, List<Guess> guesses) {
        when(pickRepository.findByPickDate(day)).thenReturn(picks);
        if (guesses != null) {
            when(guessRepository.findAllForDay("u1", day)).thenReturn(guesses);
        }
        ReviewGameException ex = assertThrows(ReviewGameException.class,
                () -> service.createComment("u1", day, "nice day"));
        assertEquals(400, ex.getStatusCode());
        assertEquals("day_not_complete", ex.getMessage());
        verify(commentRepository, never()).save(any());
    }

    @Test
    void createComment_throwsWhenNotCurrentGameDay() {
        LocalDate past = day.minusDays(2);

        ReviewGameException ex = assertThrows(ReviewGameException.class,
                () -> service.createComment("u1", past, "nice day"));

        assertEquals(400, ex.getStatusCode());
        assertEquals("not_current_game_day", ex.getMessage());
        verify(commentRepository, never()).save(any());
        verify(pickRepository, never()).findByPickDate(any());
    }

    @Test
    void createComment_throwsWhenDayIncomplete() {
        assertDayNotComplete(List.of(pick(1L, 10L), pick(2L, 20L)), List.of(guess(1L, 1, 10L)));
        verify(cacheEvictor, never()).evictCommentsForDay(any());
    }

    @Test
    void createComment_throwsWhenGuessesDoNotMatchCurrentPicks() {
        // Two guesses, but for stale/other app IDs — must not count as complete.
        assertDayNotComplete(List.of(pick(1L, 10L), pick(2L, 20L)),
                List.of(guess(1L, 1, 99L), guess(2L, 2, 98L)));
    }

    @Test
    void createComment_throwsWhenNoPicksExist() {
        assertDayNotComplete(List.of(), null);
        verify(guessRepository, never()).findAllForDay(any(), any());
    }

    @Test
    void createComment_persistsAndEvictsWhenDayComplete() {
        when(pickRepository.findByPickDate(day)).thenReturn(List.of(pick(1L, 10L), pick(2L, 20L)));
        when(guessRepository.findAllForDay("u1", day)).thenReturn(List.of(
                guess(1L, 1, 10L), guess(2L, 2, 20L)
        ));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> {
            Comment c = inv.getArgument(0);
            c.setId(99L);
            c.setCreatedAt(OffsetDateTime.parse("2026-07-30T12:00:00Z"));
            return c;
        });
        when(userRepository.findById("u1")).thenReturn(Optional.of(user("u1", "Alice", "https://a")));

        CommentService.CommentDto dto = service.createComment("u1", day, "  great picks  ");

        assertEquals(99L, dto.id());
        assertEquals("great picks", dto.body());
        assertEquals("Alice", dto.author().personaName());
        assertEquals("https://a", dto.author().avatar());
        assertEquals(ReactionType.values().length, dto.reactions().size());
        verify(cacheEvictor).evictCommentsForDay(day);
    }

    private void stubList(Comment... comments) {
        when(commentRepository.findByGameDateAndArchivedFalseOrderByCreatedAtDesc(eq(day), any(Pageable.class)))
                .thenReturn(List.of(comments));
    }

    @Test
    void listComments_returnsEmptyWhenNone() {
        stubList();

        assertTrue(service.listComments(day, null).isEmpty());
        verify(commentReactionRepository, never()).countByCommentIds(any());
    }

    @Test
    void listComments_attachesAuthorAndViewerReactions() {
        Comment comment = comment(7L, "u1", "hello");
        stubList(comment);
        when(commentReactionRepository.countByCommentIds(List.of(7L))).thenReturn(List.of(
                reactionCount(7L, ReactionType.THUMBS_UP, 3L)));
        CommentReaction viewerReaction = reaction(null, comment, "viewer", ReactionType.THUMBS_UP);
        when(commentReactionRepository.findByComment_IdInAndSteamId(List.of(7L), "viewer"))
                .thenReturn(List.of(viewerReaction));
        when(userRepository.findAllById(any())).thenReturn(List.of(user("u1", "Alice", "https://a")));

        List<CommentService.CommentDto> result = service.listComments(day, "viewer");

        assertEquals(1, result.size());
        CommentService.CommentDto dto = result.getFirst();
        assertEquals("hello", dto.body());
        assertEquals("Alice", dto.author().personaName());
        verify(commentReactionRepository).findByComment_IdInAndSteamId(List.of(7L), "viewer");

        CommentService.ReactionDto thumbs = reactionDto(dto.reactions(), "THUMBS_UP");
        assertEquals(3L, thumbs.count());
        assertTrue(thumbs.reactedByViewer());
    }

    @Test
    void listComments_attachesReactorNames() {
        Comment comment = comment(7L, "u1", "hello");
        stubList(comment);
        when(commentReactionRepository.countByCommentIds(List.of(7L))).thenReturn(List.of(
                reactionCount(7L, ReactionType.THUMBS_UP, 2L)));
        when(commentReactionRepository.findTopReactorsByCommentIds(List.of(7L), 5)).thenReturn(List.of(
                reaction(null, comment, "u2", ReactionType.THUMBS_UP),
                reaction(null, comment, "u3", ReactionType.THUMBS_UP)));
        when(userRepository.findAllById(any())).thenReturn(List.of(
                user("u1", "Alice", "https://a"),
                user("u2", "Bob", "https://b"),
                user("u3", "Carol", "https://c")
        ));

        List<CommentService.CommentDto> result = service.listComments(day, null);

        CommentService.ReactionDto thumbs = reactionDto(result.getFirst().reactions(), "THUMBS_UP");
        assertEquals(List.of("Bob", "Carol"), thumbs.reactors());
        verify(userRepository, times(1)).findAllById(any());
    }

    @Test
    void listComments_capsReactorNamesAtMaxReactorsPerType() {
        Comment comment = comment(7L, "u1", "hello");
        stubList(comment);
        when(commentReactionRepository.countByCommentIds(List.of(7L))).thenReturn(List.of(
                reactionCount(7L, ReactionType.THUMBS_UP, 7L)));

        // More reactor rows than MAX_REACTORS_PER_TYPE, in chronological repository order.
        List<String> reactorSteamIds = List.of("u2", "u3", "u4", "u5", "u6", "u7", "u8");
        List<CommentReaction> reactorRows = new ArrayList<>();
        for (String steamId : reactorSteamIds) {
            reactorRows.add(reaction(null, comment, steamId, ReactionType.THUMBS_UP));
        }
        when(commentReactionRepository.findTopReactorsByCommentIds(List.of(7L), 5)).thenReturn(reactorRows);

        List<User> users = new ArrayList<>();
        users.add(user("u1", "Alice", "https://a"));
        for (int i = 0; i < reactorSteamIds.size(); i++) {
            users.add(user(reactorSteamIds.get(i), "User" + (i + 2), null));
        }
        when(userRepository.findAllById(any())).thenReturn(users);

        List<CommentService.CommentDto> result = service.listComments(day, null);

        CommentService.ReactionDto thumbs = reactionDto(result.getFirst().reactions(), "THUMBS_UP");
        assertEquals(List.of("User2", "User3", "User4", "User5", "User6"), thumbs.reactors());
    }

    @Test
    void toggleReaction_throwsWhenCommentMissing() {
        when(commentRepository.findByIdForUpdate(42L)).thenReturn(Optional.empty());

        ReviewGameException ex = assertThrows(ReviewGameException.class,
                () -> service.toggleReaction(42L, "u1", ReactionType.HUG));

        assertEquals(404, ex.getStatusCode());
        assertEquals("comment_not_found", ex.getMessage());
    }

    @Test
    void toggleReaction_throwsWhenNotCurrentGameDay() {
        Comment comment = comment(7L, "u1", "hello");
        comment.setGameDate(day.minusDays(1));
        when(commentRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(comment));

        ReviewGameException ex = assertThrows(ReviewGameException.class,
                () -> service.toggleReaction(7L, "viewer", ReactionType.HUG));

        assertEquals(400, ex.getStatusCode());
        assertEquals("not_current_game_day", ex.getMessage());
        verify(commentReactionRepository, never()).delete(any());
        verify(commentReactionRepository, never()).insertIgnoreConflict(any(), any(), any(), any());
    }

    private void stubToggleLists(long commentId, List<CommentReaction> viewerReactions, List<CommentReaction> topReactors) {
        when(commentReactionRepository.countByCommentIds(List.of(commentId))).thenReturn(List.of());
        when(commentReactionRepository.findByComment_IdInAndSteamId(List.of(commentId), "viewer"))
                .thenReturn(viewerReactions);
        when(commentReactionRepository.findTopReactorsByCommentIds(List.of(commentId), 5))
                .thenReturn(topReactors);
    }

    @Test
    void toggleReaction_deletesExistingReaction() {
        Comment comment = comment(7L, "u1", "hello");
        CommentReaction existing = reaction(3L, comment, "viewer", ReactionType.LAUGH_CRYING);
        when(commentRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(comment));
        when(commentReactionRepository.findByComment_IdAndSteamIdAndReactionType(
                7L, "viewer", ReactionType.LAUGH_CRYING)).thenReturn(Optional.of(existing));
        CommentReaction remaining = reaction(4L, comment, "other", ReactionType.HUG);
        stubToggleLists(7L, List.of(), List.of(remaining));
        when(userRepository.findAllById(any())).thenReturn(List.of(user("other", "Dave", "https://d")));

        List<CommentService.ReactionDto> reactions =
                service.toggleReaction(7L, "viewer", ReactionType.LAUGH_CRYING);

        verify(commentReactionRepository).delete(existing);
        verify(commentReactionRepository, never()).insertIgnoreConflict(any(), any(), any(), any());
        verify(cacheEvictor).evictCommentsForDay(day);
        assertEquals(ReactionType.values().length, reactions.size());
        assertEquals(List.of("Dave"), reactionDto(reactions, "HUG").reactors());
    }

    @Test
    void toggleReaction_createsMissingReaction() {
        Comment comment = comment(7L, "u1", "hello");
        when(commentRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(comment));
        when(commentReactionRepository.findByComment_IdAndSteamIdAndReactionType(
                7L, "viewer", ReactionType.HUG)).thenReturn(Optional.empty());
        when(commentReactionRepository.insertIgnoreConflict(eq(7L), eq("viewer"), eq("HUG"), any()))
                .thenReturn(1);
        CommentReaction inserted = reaction(5L, comment, "viewer", ReactionType.HUG);
        stubToggleLists(7L, List.of(), List.of(inserted));
        when(userRepository.findAllById(any())).thenReturn(List.of(user("viewer", "Viewer", null)));

        List<CommentService.ReactionDto> reactions = service.toggleReaction(7L, "viewer", ReactionType.HUG);

        verify(commentReactionRepository).insertIgnoreConflict(eq(7L), eq("viewer"), eq("HUG"), any());
        verify(cacheEvictor).evictCommentsForDay(day);
        assertEquals(List.of("Viewer"), reactionDto(reactions, "HUG").reactors());
    }

    @Test
    void toggleReaction_ignoresConflictWhenInsertReturnsZero() {
        Comment comment = comment(7L, "u1", "hello");
        when(commentRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(comment));
        when(commentReactionRepository.findByComment_IdAndSteamIdAndReactionType(
                7L, "viewer", ReactionType.HUG)).thenReturn(Optional.empty());
        when(commentReactionRepository.insertIgnoreConflict(eq(7L), eq("viewer"), eq("HUG"), any()))
                .thenReturn(0);
        CommentReaction existing = reaction(9L, comment, "viewer", ReactionType.HUG);
        stubToggleLists(7L, List.of(existing), List.of(existing));
        when(userRepository.findAllById(any())).thenReturn(List.of(user("viewer", "Viewer", null)));

        List<CommentService.ReactionDto> reactions =
                assertDoesNotThrow(() -> service.toggleReaction(7L, "viewer", ReactionType.HUG));

        verify(commentReactionRepository).insertIgnoreConflict(eq(7L), eq("viewer"), eq("HUG"), any());
        verify(cacheEvictor).evictCommentsForDay(day);
        CommentService.ReactionDto hug = reactionDto(reactions, "HUG");
        assertTrue(hug.reactedByViewer());
        assertEquals(List.of("Viewer"), hug.reactors());
    }

    @Test
    void archiveComment_forbidsNonModerator() {
        ReviewGameException ex = assertThrows(ReviewGameException.class,
                () -> service.archiveComment(7L, "someone-else"));

        assertEquals(403, ex.getStatusCode());
        assertEquals("forbidden", ex.getMessage());
        verify(commentRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void archiveComment_softArchivesAndEvicts() {
        Comment comment = comment(7L, "u1", "hello");
        when(commentRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(comment));
        when(commentRepository.save(any(Comment.class))).thenAnswer(inv -> inv.getArgument(0));

        service.archiveComment(7L, CommentModerator.STEAM_ID);

        assertTrue(comment.isArchived());
        assertNotNull(comment.getArchivedAt());
        verify(commentRepository).save(comment);
        verify(cacheEvictor).evictCommentsForDay(day);
    }

    private static CommentReactionRepository.ReactionCountRow reactionCount(long commentId, ReactionType type, long count) {
        return Projections.of(CommentReactionRepository.ReactionCountRow.class,
                "commentId", commentId, "reactionType", type, "reactionCount", count);
    }

    private static CommentReaction reaction(Long id, Comment comment, String steamId, ReactionType type) {
        return new CommentReaction(id, comment, steamId, type, OffsetDateTime.now());
    }

    private static CommentService.ReactionDto reactionDto(List<CommentService.ReactionDto> reactions, String type) {
        return reactions.stream()
                .filter(r -> r.reactionType().equals(type))
                .findFirst()
                .orElseThrow();
    }

    private ReviewGamePick pick(Long id, Long appId) {
        return new ReviewGamePick(id, day, appId, OffsetDateTime.now());
    }

    private Guess guess(Long id, int roundIndex, Long appId) {
        return new Guess(id, "u1", day, roundIndex, appId, "1-100", "1-100", 5, OffsetDateTime.now());
    }

    private Comment comment(Long id, String steamId, String body) {
        Comment c = new Comment();
        c.setId(id);
        c.setSteamId(steamId);
        c.setGameDate(day);
        c.setBody(body);
        c.setArchived(false);
        c.setCreatedAt(OffsetDateTime.parse("2026-07-30T12:00:00Z"));
        return c;
    }

    private static User user(String steamId, String personaName, String avatar) {
        User u = new User();
        u.setSteamId(steamId);
        u.setPersonaName(personaName);
        u.setAvatar(avatar);
        return u;
    }
}
