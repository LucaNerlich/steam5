-- The rolling 30-day ("monthly") leaderboard was removed (LeaderboardType.MONTHLY,
-- mv-leaderboard-monthly.sql, its refresh job and endpoint). Drop the already-created
-- materialized view and its orphaned refresh-state row on existing databases.
DROP MATERIALIZED VIEW IF EXISTS mv_leaderboard_monthly;
DELETE FROM leaderboard_refresh_state WHERE leaderboard_type = 'MONTHLY';
