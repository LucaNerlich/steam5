package org.steam5.web;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.ReviewGamePick;
import org.steam5.domain.SteamAppReviews;
import org.steam5.domain.User;
import org.steam5.domain.details.SteamAppDetail;
import org.steam5.domain.details.SteamAppDetailService;
import org.steam5.http.ReviewGameException;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.SteamAppReviewsRepository;
import org.steam5.repository.UserRepository;
import org.steam5.security.CurrentUser;
import org.steam5.service.ReviewGameStateService;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerKey;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/review-game")
public class ReviewGameStateController {

    private final ReviewGameStateService service;
    private final SteamAppDetailService detailService;
    private final GuessRepository guessRepository;
    private final SteamAppReviewsRepository reviewsRepository;
    private final org.steam5.repository.ReviewGamePickRepository pickRepository;
    private final Scheduler scheduler;
    private final MeterRegistry meterRegistry;
    private final tools.jackson.databind.ObjectMapper objectMapper;

    // Live daily data — rounds regenerate at ~00:01 UTC; 30 min CDN window absorbs
    // traffic spikes while keeping staleness bounded. must-revalidate forbids any
    // cache from serving picks once they go stale. Deliberately no stale-while-
    // revalidate: it would let shared caches keep serving yesterday's picks during
    // background refresh, which is exactly the staleness this endpoint must avoid
    // (and it conflicts with must-revalidate anyway).
    private static final String CACHE_LIVE =
            "public, s-maxage=1800, max-age=60, must-revalidate";
    // Configuration data (bucket labels/ranges) — changes only on deploy.
    private static final String CACHE_CONFIG = "public, s-maxage=3600, max-age=300";
    // Historical round data — immutable once the day is over.
    private static final String CACHE_HISTORICAL = "public, max-age=31536000, immutable";
    // Per-user data — `private` keeps it out of shared/CDN caches so one user's
    // guesses are never served to another; only the user's own browser may store it.
    private static final String PRIVATE_LIVE = "private, max-age=60, must-revalidate";
    private static final String PRIVATE_HISTORICAL = "private, max-age=31536000, immutable";

    // Cache only successful 200 bodies: a request-specific 4xx/null result must never
    // occupy a shared key. Conditional 304s are answered by Spring MVC from the returned
    // 200 (see Etags), so the cached value stays request-independent.
    private static final String CACHE_ONLY_2XX =
            "#result == null || !#result.statusCode.is2xxSuccessful()";

    // Live "today" endpoints additionally must NOT cache an empty round. After the
    // 00:00 UTC key rollover, the new day's picks are generated lazily on the first
    // request; if that request races (lock contention / transient failure) and returns
    // an empty round, caching it would pin the "key advanced but not regenerated" state
    // for the whole day. Skipping the cache on empty keeps every request driving
    // generation until real picks exist, so only a fully-populated round is ever cached.
    private static final String CACHE_ONLY_2XX_NONEMPTY_PICKS =
            CACHE_ONLY_2XX + " || #result.body == null || #result.body.picks.isEmpty()";
    private static final String CACHE_ONLY_2XX_NONEMPTY_LIST =
            CACHE_ONLY_2XX + " || #result.body == null || #result.body.isEmpty()";

    private static int scorePoints(List<String> buckets, String selected, String actual) {
        int si = buckets.indexOf(selected);
        int ai = buckets.indexOf(actual);
        if (si < 0 || ai < 0) return 0;
        int d = Math.abs(si - ai);
        int max = 5;
        int step = 2;
        return Math.max(0, max - step * d);
    }

    /** True for months that have fully ended in the same UTC calendar the app uses. */
    static boolean isHistoricalMonth(YearMonth month, LocalDate todayUtc) {
        return month.isBefore(YearMonth.from(todayUtc));
    }

    /**
     * Hash the serialized payload, not a sample of it: a 304 promises the representation is
     * unchanged, and any field the sampler skipped (descriptions, images, flags, extra media)
     * would otherwise keep answering 304 with a stale body after a re-ingest.
     */
    private String weakEtagForBody(Object body) {
        return Etags.weakEtag(List.of(objectMapper.writeValueAsString(body)));
    }

    private static Map<Integer, Long> appIdByRound(List<ReviewGamePick> picks) {
        final Map<Integer, Long> byRound = new HashMap<>();
        for (ReviewGamePick p : picks) byRound.put(p.getRoundIndex(), p.getAppId());
        return byRound;
    }

    /**
     * A stored result belongs to today's picks only when its round still serves the same app;
     * membership in the app set is not enough (a retained pick can move to another round).
     */
    private static List<org.steam5.domain.Guess> currentPicksOnly(
            List<org.steam5.domain.Guess> guesses, Map<Integer, Long> appIdByRound) {
        return guesses.stream()
                .filter(g -> Objects.equals(appIdByRound.get(g.getRoundIndex()), g.getAppId()))
                .toList();
    }

    private static String weakEtagForStringLists(List<? extends List<String>> lists) {
        return Etags.weakEtagForGroups(new java.util.ArrayList<>(lists));
    }

    @GetMapping("/days")
    // The body depends on `limit`, so the clamped limit is part of the key; a constant
    // key let a 5-day request and a 3650-day request (the sitemap) share one entry.
    @Cacheable(value = "review-game", key = "'days:' + T(Math).max(1, T(Math).min(#limit, 3650))", unless = CACHE_ONLY_2XX)
    public ResponseEntity<List<String>> listDays(@RequestParam(value = "limit", defaultValue = "60") int limit) {
        final int capped = Math.max(1, Math.min(limit, 3650));
        final List<LocalDate> dates = pickRepository.listDistinctPickDates(PageRequest.of(0, capped));
        final List<String> out = dates.stream().map(LocalDate::toString).toList();
        final String etag = weakEtagForStringLists(java.util.List.of(out));
        return ResponseEntity.ok()
                .eTag(etag)
                .header("Cache-Control", "public, s-maxage=600, max-age=60")
                .body(out);
    }

    // Deliberately not @Cacheable: the response reveals the true answer for the
    // requested appId regardless of the caller's guess. Caching it by
    // (appId, bucketGuess) would let one caller's lookup answer every later
    // caller's request for the same appId for free.
    @PostMapping("/guess")
    public ResponseEntity<GuessResponse> submitGuess(@RequestBody GuessRequest req) {
        if (!hasGuessFields(req) || !isKnownBucket(req.bucketGuess)) {
            return ResponseEntity.badRequest().build();
        }

        final int total = service.getTotalReviewCountForApp(req.appId);
        final String actual = service.inferBucket(total);
        // Correct means "this label names the bucket the app is in" — the same rule the
        // existing-guess branch of /guess-auth already applies
        // (actualBucket.equals(selectedBucket)). The range parser used here was a second,
        // divergent rule: it accepted the open-ended top label for a total of exactly its
        // boundary value, which inferBucket places in the closed bucket below.
        final boolean ok = req.bucketGuess.equals(actual);
        return ResponseEntity.ok(new GuessResponse(req.appId, total, actual, ok));
    }

    @GetMapping("/my/today")
    public ResponseEntity<?> myToday(@CurrentUser String steamId) {
        if (steamId == null) return ResponseEntity.status(401).build();

        final List<ReviewGamePick> picks = service.generateDailyPicks();
        final LocalDate date = picks.isEmpty() ? GameDate.todayUtc() : picks.getFirst().getPickDate();

        // Only return guesses that belong to today's current picks. If picks were
        // regenerated for the same date, the user's earlier guesses remain dated
        // today but point at replaced games — exclude them so stale results are
        // never surfaced on the new picks.
        final Map<Integer, Long> todayAppIdByRound = appIdByRound(picks);

        final var guesses = currentPicksOnly(guessRepository.findAllForDay(steamId, date), todayAppIdByRound);

        final Map<Long, Integer> recordedByAppId = recordedTotals(picks, ReviewGamePick::getAppId);
        final var dtos = myGuessDtos(guesses, g -> recordedByAppId.get(g.getAppId()));
        // Per-user data: `private` prevents shared/CDN caches from ever storing it
        // (would otherwise risk serving one user's guesses to another).
        return ResponseEntity.ok()
                .header("Cache-Control", PRIVATE_LIVE)
                .body(dtos);
    }

    @GetMapping("/my/day/{date}")
    public ResponseEntity<?> myDay(@PathVariable("date") String date,
                                   @CurrentUser String steamId) {
        if (steamId == null) return ResponseEntity.status(401).build();

        final LocalDate day = parseDateOrNull(date);
        if (day == null) return ResponseEntity.badRequest().build();

        final var allGuesses = guessRepository.findAllForDay(steamId, day);
        final boolean isToday = day.equals(GameDate.todayUtc());
        // /my/today already hides guesses for picks that were replaced on the same date;
        // /my/day for today must agree or the client believes the round is still unguessed.
        final var guesses = isToday
                ? currentPicksOnly(allGuesses, appIdByRound(service.generateDailyPicks()))
                : allGuesses;
        final Map<Long, Integer> recordedByAppId = recordedTotals(pickRepository.findByPickDate(day), ReviewGamePick::getAppId);
        final var dtos = myGuessDtos(guesses, g -> recordedByAppId.get(g.getAppId()));

        // Per-user data: never let a shared/CDN cache store it (would leak one
        // user's guesses to another). `private` restricts caching to the caller's
        // own browser.
        final String cacheControl = isToday ? PRIVATE_LIVE : PRIVATE_HISTORICAL;

        return ResponseEntity.ok()
                .header("Cache-Control", cacheControl)
                .body(dtos);
    }

    @GetMapping("/my/history")
    public ResponseEntity<?> myHistory(@RequestParam(value = "from", required = false) String from,
                                       @RequestParam(value = "to", required = false) String to,
                                       @CurrentUser String steamId) {
        if (steamId == null) return ResponseEntity.status(401).build();

        final DateRange range = parseDateRangeOrNull(from, to);
        if (range == null || range.end().isBefore(range.start())) return ResponseEntity.badRequest().build();
        final LocalDate start = range.start();
        final LocalDate end = range.end();

        final var picks = pickRepository.findByPickDateBetween(start, end);
        // A guess is only worth counting when it belongs to a pick still served for that day:
        // picks can be regenerated for a date, and the baseline rounds are current picks only.
        final Set<String> servedPicks = new HashSet<>();
        for (ReviewGamePick pick : picks) {
            servedPicks.add(pick.getPickDate() + "|" + pick.getAppId());
        }
        final var guesses = guessRepository.findBySteamIdBetween(steamId, start, end).stream()
                .filter(g -> servedPicks.contains(g.getGameDate() + "|" + g.getAppId()))
                .toList();
        final Map<String, Integer> recordedByDayApp = recordedTotals(picks, p -> p.getPickDate() + "|" + p.getAppId());
        final var dtos = myGuessDtos(guesses, g -> recordedByDayApp.get(g.getGameDate() + "|" + g.getAppId()));

        return ResponseEntity.ok()
                .header("Cache-Control", "private, s-maxage=600, max-age=300")
                .body(dtos);
    }

    @GetMapping("/today")
    @Cacheable(value = "review-game", key = "'today-picks:' + T(org.steam5.domain.GameDate).todayUtc()", unless = CACHE_ONLY_2XX_NONEMPTY_PICKS)
    public ResponseEntity<ReviewGameStateDto> getToday() {
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        final LocalDate day = picks.isEmpty() ? GameDate.todayUtc() : picks.getFirst().getPickDate();
        return roundStateResponse(day, picks, CACHE_LIVE, "Number of appIds and details don't match");
    }

    public record ReviewGameStateDto(LocalDate date, List<String> buckets, List<String> bucketTitles,
                                     List<SteamAppDetail> picks) {
    }

    @GetMapping("/next-challenge-time")
    public ResponseEntity<Map<String, Object>> getNextChallengeTime() {
        final Map<String, Object> result = new HashMap<>();
        final OffsetDateTime now = OffsetDateTime.now();
        
        try {
            // Query Quartz scheduler for the actual next fire time
            final TriggerKey triggerKey = new TriggerKey("ReviewGameStateJob_Trigger");
            final var trigger = scheduler.getTrigger(triggerKey);
            if (trigger == null) {
                throw new SchedulerException("Trigger not found");
            }
            final Date nextFireTime = trigger.getNextFireTime();
            
            if (nextFireTime != null) {
                // Quartz Date represents an instant in time (UTC epoch milliseconds)
                // Convert to OffsetDateTime in UTC explicitly
                final OffsetDateTime nextChallenge = OffsetDateTime.ofInstant(
                    nextFireTime.toInstant(),
                    java.time.ZoneOffset.UTC
                );
                result.put("nextChallengeTime", nextChallenge.toString()); // ISO-8601 format in UTC (e.g., "2024-01-15T00:01:00Z")
            } else {
                // Fallback: calculate manually if trigger not found
                result.put("nextChallengeTime", nextChallengeFallback(now).toString());
            }
        } catch (SchedulerException e) {
            // Fallback: calculate manually if scheduler query fails
            // Note: This assumes the cron runs at 00:01 UTC (which is 01:01 CET or 02:01 CEST)
            result.put("nextChallengeTime",
                    nextChallengeFallback(OffsetDateTime.now(java.time.ZoneOffset.UTC)).toString());
        }
        
        result.put("serverTimezoneOffset", now.getOffset().getTotalSeconds() / 60); // minutes from UTC
        
        return ResponseEntity.ok()
                .header("Cache-Control", "public, s-maxage=60, max-age=30")
                .body(result);
    }

    public record BucketMeta(List<String> buckets, List<String> bucketTitles) {
    }

    public record GuessRequest(Long appId, String bucketGuess) {
    }

    public record GuessResponse(Long appId, int totalReviews, String actualBucket, boolean correct) {
    }

    public record MyGuessDto(int roundIndex, Long appId, String selectedBucket, String actualBucket, int totalReviews) {
    }

    public record AlwaysPickScore(int bucketIndex, String bucketLabel, double avgPoints, int rounds) {
    }

    // Deliberately NOT @Transactional: the duplicate-key violation caught below
    // escapes the repository's participating transaction, Spring marks the
    // handler's transaction rollback-only, and the commit at method exit throws
    // UnexpectedRollbackException — discarding the idempotent 200 built in the
    // catch. Without an ambient transaction each repository call commits on its
    // own, and the unique index alone guards concurrency.
    @PostMapping("/guess-auth")
    public ResponseEntity<GuessResponse> submitGuessAuthenticated(@CurrentUser String steamId,
                                                                  @RequestBody GuessRequest req) {
        if (!hasGuessFields(req)) {
            return ResponseEntity.badRequest().build();
        }
        if (steamId == null) {
            return ResponseEntity.status(401).build();
        }
        // A guess persisted with a label outside the known bucket set can never
        // parse as numeric in downstream native aggregation queries (e.g.
        // GuessRepository#aggregateAllTimeStatsHavingMinRounds), which would
        // throw and break the nightly PlayerSpotlight job for every future run
        // until the row is removed. Reject before it ever reaches persistence.
        if (!isKnownBucket(req.bucketGuess)) {
            return ResponseEntity.badRequest().build();
        }

        // No User bootstrap here: save() on a new entity with an assigned id is a merge, which
        // copies every null column over a row a concurrent logout/profile write just updated
        // (reverting token_not_valid_before). The login callback already creates the row, and
        // guesses has no FK to users.

        // date = today’s picks date
        final List<ReviewGamePick> picks = service.generateDailyPicks();
        final java.time.LocalDate date = picks.isEmpty() ? GameDate.todayUtc() : picks.getFirst().getPickDate();

        // Grade from the answer recorded on the pick itself. steam_app_reviews is mutable
        // (the nightly refresh rewrites it), so recomputing here could score a round against
        // a different bucket than the one /my/today and the archive serve for it. Legacy rows
        // with no recorded answer fall back to the live count.
        final ReviewGamePick pick = picks.stream()
                .filter(p -> Objects.equals(p.getAppId(), req.appId))
                .findFirst()
                .orElse(null);
        final int total = pick != null && pick.getTotalReviews() != null
                ? pick.getTotalReviews()
                : service.getTotalReviewCountForApp(req.appId);
        final String computedActual = pick != null && pick.getActualBucket() != null
                ? pick.getActualBucket()
                : service.inferBucket(total);
        // Compute roundIndex strictly from ordered picks; default to -1 if not found
        final List<Long> pickOrder = picks.stream().map(ReviewGamePick::getAppId).toList();
        final int foundIdx = pickOrder.indexOf(req.appId);
        if (foundIdx < 0) {
            return ResponseEntity.badRequest().body(new GuessResponse(req.appId, total, computedActual, false));
        }
        final int roundIndex = foundIdx + 1;
        final int points = scorePoints(service.getBucketLabels(), req.bucketGuess, computedActual);

        // If exists, return existing without overwriting — unless the row belongs to a
        // different app at the same round index. That is a stale guess from picks that
        // were regenerated for this date, not a duplicate submission: replace it so the
        // new round is recordable and /my/day agrees with /my/today.
        final var existingOpt = guessRepository.findBySteamIdAndGameDateAndRoundIndex(steamId, date, roundIndex);
        if (existingOpt.isPresent()) {
            final var g = existingOpt.get();
            if (Objects.equals(g.getAppId(), req.appId)) {
                return existingGuessResponse(g, total);
            }
            // Stale row for a different app at this round: replace it through the create path
            // below so created_at and the guesses counter are set in one place.
            guessRepository.delete(g);
        }

        // create new; guard against concurrent duplicate via the unique index
        try {
            guessRepository.save(new org.steam5.domain.Guess(null, steamId, date, roundIndex, req.appId, req.bucketGuess, computedActual, points, java.time.OffsetDateTime.now()));
            // Increment only when a brand-new guess is persisted so the
            // counter reflects player throughput, not duplicate submissions.
            Counter.builder("steam5.guesses")
                    .description("Authenticated guesses persisted, by exact-match outcome")
                    .tag("outcome", req.bucketGuess.equals(computedActual) ? "correct" : "incorrect")
                    .register(meterRegistry)
                    .increment();
        } catch (DataIntegrityViolationException ignored) {
            // Another request saved the same guess concurrently. The failed insert
            // rolled back only its own transaction (the handler is not
            // transactional), so this read — the repository's default read-only
            // transaction — sees the winner's committed row and returns it to
            // keep concurrent double-submits idempotent.
            final var existing = guessRepository.findBySteamIdAndGameDateAndRoundIndex(steamId, date, roundIndex);
            if (existing.isPresent()) {
                return existingGuessResponse(existing.get(), total);
            }
            // Conflict with no persisted row: never fall through to a success
            // response for a guess that was not saved.
            log.error("Duplicate-guess conflict resolved without a persisted row: steamId={} date={} roundIndex={}", steamId, date, roundIndex);
            // Empty 409: do not return totalReviews/actualBucket for a guess that
            // was not saved (that would leak today's answer for a retry).
            return ResponseEntity.status(409).build();
        }
        final boolean ok = req.bucketGuess.equals(computedActual);
        return ResponseEntity.ok(new GuessResponse(req.appId, total, computedActual, ok));
    }

    @GetMapping("/day/{date}")
    @Cacheable(value = "review-game", key = "'picks:' + #date", unless = CACHE_ONLY_2XX)
    public ResponseEntity<ReviewGameStateDto> getByDate(@PathVariable("date") String date) {
        final LocalDate day = parseDateOrNull(date);
        if (day == null) {
            return ResponseEntity.badRequest().build();
        }
        final List<ReviewGamePick> picks = pickRepository.findByPickDate(day);
        if (picks.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        final boolean isToday = day.equals(GameDate.todayUtc());
        return roundStateResponse(day, picks, isToday ? CACHE_LIVE : CACHE_HISTORICAL,
                "Number of appIds and details don't match for day " + date);
    }

    public record DayAnswer(Long appId, int totalReviews, String actualBucket) {
    }

    /**
     * Reveals the review totals and buckets for a finished challenge day, so the
     * archive can show results without replaying a guess per pick.
     *
     * <p>Restricted to days strictly before today: the archive is for finished
     * days only, and keeping a live day's answers off this bulk endpoint avoids
     * handing out the current challenge's results through a dedicated route.</p>
     */
    @GetMapping("/day/{date}/answers")
    @Cacheable(value = "review-game", key = "'answers:' + #date", unless = CACHE_ONLY_2XX)
    public ResponseEntity<List<DayAnswer>> getDayAnswers(@PathVariable("date") String date) {
        final LocalDate day = parseDateOrNull(date);
        if (day == null) {
            return ResponseEntity.badRequest().build();
        }
        if (!day.isBefore(GameDate.todayUtc())) {
            return ResponseEntity.notFound().build();
        }
        final List<ReviewGamePick> picks = pickRepository.findByPickDate(day);
        if (picks.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        final List<DayAnswer> answers = picks.stream()
                .map(p -> {
                    if (p.getTotalReviews() != null && p.getActualBucket() != null) {
                        return new DayAnswer(p.getAppId(), p.getTotalReviews(), p.getActualBucket());
                    }
                    // Legacy row: the answer was never recorded, so the current snapshot is
                    // the best available (same drift, frozen from the first generation on).
                    final int total = service.getTotalReviewCountForApp(p.getAppId());
                    return new DayAnswer(p.getAppId(), total, service.inferBucket(total));
                })
                .toList();
        return ResponseEntity.ok()
                .header("Cache-Control", CACHE_HISTORICAL)
                .body(answers);
    }

    @GetMapping("/buckets")
    @Cacheable(value = "one-day", key = "'buckets'")
    public ResponseEntity<BucketMeta> buckets() {
        final List<String> labels = service.getBucketLabels();
        final List<String> titles = service.getBucketTitles();
        final String etag = weakEtagForStringLists(java.util.List.of(labels, titles));
        return ResponseEntity.ok()
                .eTag(etag)
                .header("Cache-Control", CACHE_CONFIG)
                .body(new BucketMeta(labels, titles));
    }

    public record ArchiveMonthDayPick(Long appId, String name) {
    }

    public record ArchiveMonthDay(String date, List<ArchiveMonthDayPick> picks) {
    }

    @GetMapping("/archive/month")
    @Cacheable(value = "review-game", key = "'archive-month:' + #month", unless = CACHE_ONLY_2XX_NONEMPTY_LIST)
    public ResponseEntity<List<ArchiveMonthDay>> archiveMonth(@RequestParam("month") String month) {
        final YearMonth ym;
        final LocalDate from;
        final LocalDate to;
        try {
            ym = YearMonth.parse(month);
            from = ym.atDay(1);
            to = ym.plusMonths(1).atDay(1);
        } catch (DateTimeException e) {
            return ResponseEntity.badRequest().build();
        }

        final List<org.steam5.repository.ReviewGamePickRepository.MonthlyArchivePickRow> rows =
                pickRepository.listMonthlyArchivePicks(from, to);

        final Map<String, List<ArchiveMonthDayPick>> grouped = new LinkedHashMap<>();
        for (var row : rows) {
            final String date = row.getPickDate().toString();
            grouped.computeIfAbsent(date, k -> new ArrayList<>())
                    .add(new ArchiveMonthDayPick(row.getAppId(), row.getName()));
        }
        final List<ArchiveMonthDay> out = grouped.entrySet().stream()
                .map(e -> new ArchiveMonthDay(e.getKey(), e.getValue()))
                .toList();

        // The game calendar is UTC everywhere else (GameDate.todayUtc(), the frontend's
        // getUTCFullYear/month). Only a month that has fully ended is immutable: the current
        // month and a future one (which returns an empty list) must revalidate daily, or a
        // crawler can pin "no games yet" for that URL for a year.
        final String cacheControl = isHistoricalMonth(ym, GameDate.todayUtc())
                ? CACHE_HISTORICAL
                : "public, s-maxage=86400, max-age=3600";
        final String etag = weakEtagForStringLists(
                out.stream()
                        .map(day -> {
                            final ArrayList<String> lines = new ArrayList<>(day.picks().size() + 1);
                            lines.add(day.date());
                            for (ArchiveMonthDayPick pick : day.picks()) {
                                lines.add(pick.appId() + ":" + pick.name());
                            }
                            return lines;
                        })
                        .toList()
        );
        return ResponseEntity.ok()
                .eTag(etag)
                .header("Cache-Control", cacheControl)
                .body(out);
    }

    // Deliberately not @Cacheable: the value is intentionally random, and caching it
    // (even briefly) would make every visitor land on the same day for the cache's
    // lifetime, defeating the point of a "random" archive link.
    @GetMapping("/archive/random")
    public ResponseEntity<Map<String, String>> randomArchiveDate() {
        final Optional<LocalDate> date = pickRepository.findRandomArchiveDate(GameDate.todayUtc());
        if (date.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(Map.of("date", date.get().toString()));
    }

    public record HistoricalAlwaysPickResponse(String from, String to, List<AlwaysPickScore> scores) {
    }

    @GetMapping("/history/always-pick")
    @Cacheable(value = "review-game", key = "'always-pick-hist:' + (#from != null && !#from.isBlank() ? #from : 'min') + ':' + (#to != null && !#to.isBlank() ? #to : 'max')", condition = "(#from == null || #from.isBlank()) && (#to == null || #to.isBlank())", unless = CACHE_ONLY_2XX)
    public ResponseEntity<HistoricalAlwaysPickResponse> alwaysPickHistory(
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        // Malformed dates must 400, not 500. (Unbounded ranges are safe: the
        // computation iterates only pick dates that actually exist in range,
        // not every calendar day between from and to.)
        final DateRange range = parseDateRangeOrNull(from, to);
        if (range == null) {
            return ResponseEntity.badRequest().build();
        }
        final LocalDate start = range.start();
        final LocalDate end = range.end();
        // Only the all-time view (both from and to absent/blank) is cached; its key is the
        // 'min'/'max' literal pair, so every blank spelling collapses onto it. Explicit ranges
        // bypass the cache (the @Cacheable condition above), so they cannot mint unbounded keys
        // in the shared review-game cache. A span wider than ~10 years is still refused as API
        // validation — the check runs on parsed dates, so a one-sided request (from-only or
        // to-only) inherits the 1970/today default on the missing side and is bound like a
        // fully explicit span. The UI asks for one day at a time.
        final boolean allTime = (from == null || from.isBlank()) && (to == null || to.isBlank());
        if (!allTime && java.time.temporal.ChronoUnit.DAYS.between(start, end) > 3650) {
            return ResponseEntity.badRequest().build();
        }
        if (end.isBefore(start)) return ResponseEntity.badRequest().build();
        final List<AlwaysPickScore> scores = computeAlwaysPickForRange(start, end);
        return ResponseEntity.ok()
                .header("Cache-Control", "public, s-maxage=3600, max-age=600")
                .body(new HistoricalAlwaysPickResponse(start.toString(), end.toString(), scores));
    }

    /**
     * Computes always-pick scores for a date range from the picks stored in it.
     * Iterating only stored picks (never empty calendar days) keeps an unbounded
     * or very wide date span from becoming a CPU DoS.
     */
    private List<AlwaysPickScore> computeAlwaysPickForRange(LocalDate start, LocalDate end) {
        final List<String> labels = service.getBucketLabels();
        final List<String> actualBuckets = new ArrayList<>();
        final List<Long> appIds = new ArrayList<>();
        final Set<Long> legacyAppIds = new HashSet<>();
        final Set<String> labelSet = new HashSet<>(labels);
        for (ReviewGamePick p : pickRepository.findByPickDateBetween(start, end)) {
            appIds.add(p.getAppId());
            if (p.getActualBucket() != null && labelSet.contains(p.getActualBucket())) {
                // The answer recorded when the round was played stays authoritative.
                actualBuckets.add(p.getActualBucket());
            } else if (p.getTotalReviews() != null) {
                // Not a legacy row, but its label is from an older boundary set: map the
                // recorded count under today's labels instead of returning an unknown label.
                actualBuckets.add(service.inferBucket(p.getTotalReviews()));
            } else {
                // Legacy row: no recorded answer, fall back to the current snapshot.
                actualBuckets.add(null);
                legacyAppIds.add(p.getAppId());
            }
        }
        final Map<Long, Integer> legacyTotals = lookupTotalReviewsByAppIds(legacyAppIds);
        for (int i = 0; i < actualBuckets.size(); i++) {
            if (actualBuckets.get(i) == null) {
                actualBuckets.set(i, service.inferBucket(legacyTotals.getOrDefault(appIds.get(i), 0)));
            }
        }
        final int rounds = actualBuckets.size();
        final List<AlwaysPickScore> out = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            final String selected = labels.get(i);
            int sum = 0;
            for (String actual : actualBuckets) sum += scorePoints(labels, selected, actual);
            final double avg = rounds == 0 ? 0.0 : ((double) sum) / rounds;
            out.add(new AlwaysPickScore(i + 1, selected, avg, rounds));
        }
        return out;
    }

    private static boolean hasGuessFields(GuessRequest req) {
        return req != null && req.appId != null && req.bucketGuess != null;
    }

    private boolean isKnownBucket(String bucketGuess) {
        return service.getBucketLabels().contains(bucketGuess);
    }

    private static ResponseEntity<GuessResponse> existingGuessResponse(Guess g, int total) {
        final boolean alreadyOk = g.getActualBucket() != null && g.getActualBucket().equals(g.getSelectedBucket());
        return ResponseEntity.ok(new GuessResponse(g.getAppId(), total, g.getActualBucket(), alreadyOk));
    }

    private static LocalDate parseDateOrNull(String date) {
        try {
            return LocalDate.parse(date);
        } catch (Exception e) {
            return null;
        }
    }

    private record DateRange(LocalDate start, LocalDate end) {
    }

    private static DateRange parseDateRangeOrNull(String from, String to) {
        try {
            return new DateRange(
                    from == null || from.isBlank() ? LocalDate.of(1970, 1, 1) : LocalDate.parse(from),
                    to == null || to.isBlank() ? GameDate.todayUtc() : LocalDate.parse(to));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static OffsetDateTime nextChallengeFallback(OffsetDateTime now) {
        final OffsetDateTime todayAt010 = now.toLocalDate().atStartOfDay().atOffset(now.getOffset()).plusMinutes(1);
        return now.isBefore(todayAt010) ? todayAt010 : todayAt010.plusDays(1);
    }

    private ResponseEntity<ReviewGameStateDto> roundStateResponse(
            LocalDate day, List<ReviewGamePick> picks, String cacheControl, String mismatchMessage) {
        final List<Long> appIds = picks.stream().map(ReviewGamePick::getAppId).toList();
        // Ensure details preserve the appIds order so round indices match what the user sees
        final Map<Long, SteamAppDetail> byId = new HashMap<>();
        for (SteamAppDetail d : detailService.findAllByAppIdIn(appIds)) {
            byId.put(d.getAppId(), d);
        }
        final List<SteamAppDetail> details = appIds.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .toList();
        if (appIds.size() != details.size()) {
            throw new ReviewGameException(500, mismatchMessage);
        }
        final var body = new ReviewGameStateDto(day, service.getBucketLabels(), service.getBucketTitles(), details);
        return ResponseEntity.ok()
                .eTag(weakEtagForBody(body))
                .header("Cache-Control", cacheControl)
                .body(body);
    }

    private List<MyGuessDto> myGuessDtos(List<Guess> guesses, Function<Guess, Integer> recordedTotal) {
        final Map<Long, Integer> liveTotals = lookupTotalReviewsByAppId(guesses);
        return guesses.stream().map(g -> {
            final Integer recorded = recordedTotal.apply(g);
            return new MyGuessDto(
                    g.getRoundIndex(),
                    g.getAppId(),
                    g.getSelectedBucket(),
                    g.getActualBucket(),
                    recorded != null ? recorded : liveTotals.getOrDefault(g.getAppId(), 0));
        }).toList();
    }

    /** Recorded totals for picks under a caller-chosen key; legacy null answers are skipped. */
    private static <K> Map<K, Integer> recordedTotals(List<ReviewGamePick> picks, Function<ReviewGamePick, K> key) {
        final Map<K, Integer> totals = new HashMap<>();
        for (ReviewGamePick p : picks) {
            if (p.getTotalReviews() != null) {
                totals.put(key.apply(p), p.getTotalReviews());
            }
        }
        return totals;
    }

    private Map<Long, Integer> lookupTotalReviewsByAppId(List<Guess> guesses) {
        final Set<Long> appIds = new HashSet<>();
        for (org.steam5.domain.Guess guess : guesses) {
            if (guess.getAppId() != null) {
                appIds.add(guess.getAppId());
            }
        }
        return lookupTotalReviewsByAppIds(appIds);
    }

    /**
     * Loads total review counts for the given app ids in one query. A per-appId
     * lookup here is an N+1: the range endpoints can span thousands of picks, and
     * each lookup also pushed a short-lived {@code review-count} entry into the
     * shared {@code review-game} cache, evicting the page entries.
     *
     * @return totals by app id; ids without a reviews row are absent (callers default to 0)
     */
    private Map<Long, Integer> lookupTotalReviewsByAppIds(Collection<Long> appIds) {
        if (appIds.isEmpty()) {
            return Map.of();
        }

        final Map<Long, Integer> totalReviewsByAppId = new HashMap<>();
        for (SteamAppReviews reviews : reviewsRepository.findAllById(appIds)) {
            totalReviewsByAppId.put(reviews.getAppId(), reviews.getTotalPositive() + reviews.getTotalNegative());
        }
        return totalReviewsByAppId;
    }
}

