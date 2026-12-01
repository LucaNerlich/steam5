package org.steam5.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.steam5.domain.Comment;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface CommentRepository extends JpaRepository<Comment, Long> {

    List<Comment> findByGameDateAndArchivedFalseOrderByCreatedAtDesc(LocalDate gameDate, Pageable pageable);

    /**
     * Yesterday-style highlight: unarchived comment with the most reactions (at least one),
     * earliest {@code createdAt} wins ties. Returns at most one id.
     */
    @Query(value = """
            SELECT c.id
            FROM comments c
            INNER JOIN comment_reactions r ON r.comment_id = c.id
            WHERE c.game_date = :date AND c.archived = false
            GROUP BY c.id
            ORDER BY COUNT(r.id) DESC, MIN(c.created_at) ASC, c.id ASC
            LIMIT 1
            """, nativeQuery = true)
    Optional<Long> findTopReactedCommentId(@Param("date") LocalDate date);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Comment c where c.id = :id")
    Optional<Comment> findByIdForUpdate(@Param("id") Long id);

    interface TopReactedCommentRow {
        Long getCommentId();
        LocalDate getGameDate();
        String getBody();
        Long getReactionCount();
    }

    /**
     * Author's unarchived comments inside {@code [startInclusive, endExclusive)} that received
     * at least one reaction, ranked by reaction count. Used only when materializing year rewinds.
     */
    @Query(value = """
            SELECT c.id AS "commentId",
                   c.game_date AS "gameDate",
                   c.body AS "body",
                   COUNT(r.id) AS "reactionCount"
            FROM comments c
            INNER JOIN comment_reactions r ON r.comment_id = c.id
            WHERE c.steam_id = :steamId
              AND c.archived = false
              AND c.game_date >= cast(:startInclusive as date)
              AND c.game_date < cast(:endExclusive as date)
            GROUP BY c.id, c.game_date, c.body, c.created_at
            ORDER BY COUNT(r.id) DESC, c.created_at ASC, c.id ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<TopReactedCommentRow> findTopReactedCommentsForAuthorInRange(
            @Param("steamId") String steamId,
            @Param("startInclusive") LocalDate startInclusive,
            @Param("endExclusive") LocalDate endExclusive,
            @Param("limit") int limit);

    @Query(value = """
            SELECT COUNT(r.id)
            FROM comments c
            INNER JOIN comment_reactions r ON r.comment_id = c.id
            WHERE c.steam_id = :steamId
              AND c.archived = false
              AND c.game_date >= cast(:startInclusive as date)
              AND c.game_date < cast(:endExclusive as date)
            """, nativeQuery = true)
    long countReactionsReceivedInRange(@Param("steamId") String steamId,
                                        @Param("startInclusive") LocalDate startInclusive,
                                        @Param("endExclusive") LocalDate endExclusive);
}
