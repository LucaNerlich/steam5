package org.steam5.web;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.cache.annotation.AnnotationCacheOperationSource;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheInterceptor;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.steam5.domain.GameDate;
import org.steam5.domain.Guess;
import org.steam5.domain.ReviewGamePick;
import org.steam5.domain.details.SteamAppDetail;
import org.steam5.domain.details.SteamAppDetailService;
import org.steam5.repository.GuessRepository;
import org.steam5.repository.ReviewGamePickRepository;
import org.steam5.repository.SteamAppReviewsRepository;
import org.steam5.service.ReviewGameStateService;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Covers the cache-safety fixes:
 * <ul>
 *   <li>Per-user endpoints (/my/today, /my/day) must return {@code private} so a
 *       shared/CDN cache can never serve one user's guesses to another.</li>
 *   <li>Spring MVC must compute 304/200 per request from the returned ETag, and the
 *       {@code @Cacheable(unless = ...)} expression must skip caching any non-2xx
 *       response so a bodyless 304 can never enter the cache.</li>
 * </ul>
 */
public class ReviewGameStateControllerCacheTest {

    private ReviewGameStateService service;
    private SteamAppDetailService detailService;
    private GuessRepository guessRepository;
    private SteamAppReviewsRepository reviewsRepository;
    private ReviewGamePickRepository pickRepository;
    private Scheduler scheduler;
    private MeterRegistry meterRegistry;

    private ReviewGameStateController controller;

    @BeforeEach
    void setUp() {
        service = mock(ReviewGameStateService.class);
        detailService = mock(SteamAppDetailService.class);
        guessRepository = mock(GuessRepository.class);
        reviewsRepository = mock(SteamAppReviewsRepository.class);
        pickRepository = mock(ReviewGamePickRepository.class);
        scheduler = mock(Scheduler.class);
        meterRegistry = mock(MeterRegistry.class);
        controller = new ReviewGameStateController(service, detailService, guessRepository,
                reviewsRepository, pickRepository, scheduler, meterRegistry,
                new tools.jackson.databind.ObjectMapper());
    }

    // --- Finding 2: per-user data must never be publicly cacheable ---

    @Test
    void myToday_returnsPrivateCacheControl() {
        when(service.generateDailyPicks())
                .thenReturn(List.of(new ReviewGamePick(1L, LocalDate.now(), 42L, OffsetDateTime.now())));
        when(guessRepository.findAllForDay("u1", LocalDate.now())).thenReturn(List.of());

        final ResponseEntity<?> res = controller.myToday("u1");

        assertEquals(200, res.getStatusCode().value());
        final String cc = res.getHeaders().getCacheControl();
        assertEquals("private, max-age=60, must-revalidate", cc);
        assertFalse(cc.contains("public"), "per-user response must not be publicly cacheable");
    }

    // --- Stale-pick safety: guesses for regenerated picks must not be surfaced ---

    @Test
    @SuppressWarnings("unchecked")
    void myToday_dropsGuessesNotBelongingToCurrentPicks() {
        final LocalDate today = LocalDate.now();
        // Today's current picks contain appId 42 only (the round was regenerated).
        final ReviewGamePick pick = new ReviewGamePick(1L, today, 42L, OffsetDateTime.now());
        pick.setRoundIndex(1);
        when(service.generateDailyPicks()).thenReturn(List.of(pick));
        // The user has two guesses dated today: one for the current pick (42) and one
        // left over from a pick that has since been replaced (99).
        final Guess current = new Guess(1L, "u1", today, 1, 42L, "1-100", "1-100", 5, OffsetDateTime.now());
        final Guess stale = new Guess(2L, "u1", today, 1, 99L, "101-1000", "1-100", 0, OffsetDateTime.now());
        when(guessRepository.findAllForDay("u1", today)).thenReturn(List.of(current, stale));

        final ResponseEntity<?> res = controller.myToday("u1");

        assertEquals(200, res.getStatusCode().value());
        final List<ReviewGameStateController.MyGuessDto> body =
                (List<ReviewGameStateController.MyGuessDto>) res.getBody();
        assertNotNull(body);
        assertEquals(1, body.size(), "only the guess matching a current pick should remain");
        assertEquals(42L, body.getFirst().appId());
    }

    @Test
    @SuppressWarnings("unchecked")
    void myDay_today_dropsGuessesNotBelongingToCurrentPicks() {
        // /my/today already hid stale picks; /my/day for today must agree or the client
        // believes the round is still unguessed.
        final LocalDate today = GameDate.todayUtc();
        final ReviewGamePick pick = new ReviewGamePick(1L, today, 42L, OffsetDateTime.now());
        pick.setRoundIndex(1);
        when(service.generateDailyPicks()).thenReturn(List.of(pick));
        final Guess current = new Guess(1L, "u1", today, 1, 42L, "1-100", "1-100", 5, OffsetDateTime.now());
        final Guess stale = new Guess(2L, "u1", today, 1, 99L, "101-1000", "1-100", 0, OffsetDateTime.now());
        when(guessRepository.findAllForDay("u1", today)).thenReturn(List.of(current, stale));

        final ResponseEntity<?> res = controller.myDay(today.toString(), "u1");

        assertEquals(200, res.getStatusCode().value());
        final List<ReviewGameStateController.MyGuessDto> body =
                (List<ReviewGameStateController.MyGuessDto>) res.getBody();
        assertNotNull(body);
        assertEquals(1, body.size(), "only the current pick's guess may remain");
        assertEquals(42L, body.getFirst().appId());
    }

    @Test
    void myDay_today_returnsPrivateLiveCacheControl() {
        final LocalDate today = LocalDate.now();
        when(guessRepository.findAllForDay("u1", today)).thenReturn(List.of());
        when(pickRepository.findByPickDate(today)).thenReturn(List.of());

        final ResponseEntity<?> res = controller.myDay(today.toString(), "u1");

        assertEquals(200, res.getStatusCode().value());
        final String cc = res.getHeaders().getCacheControl();
        assertEquals("private, max-age=60, must-revalidate", cc);
        assertFalse(cc.contains("public"));
    }

    @Test
    void myDay_pastDate_returnsPrivateImmutableCacheControl() {
        when(guessRepository.findAllForDay("u1", LocalDate.parse("2020-01-01"))).thenReturn(List.of());
        when(pickRepository.findByPickDate(LocalDate.parse("2020-01-01"))).thenReturn(List.of());

        final ResponseEntity<?> res = controller.myDay("2020-01-01", "u1");

        assertEquals(200, res.getStatusCode().value());
        final String cc = res.getHeaders().getCacheControl();
        assertEquals("private, max-age=31536000, immutable", cc);
        assertFalse(cc.contains("public"));
    }

    // --- Finding 1: Spring MVC answers 304 from the returned 200, so no handler
    // variant can ever be stored by the cache interceptor ---

    @Test
    void buckets_negotiates304PerRequestViaMvc() throws Exception {
        when(service.getBucketLabels()).thenReturn(List.of("1-13"));
        when(service.getBucketTitles()).thenReturn(List.of("0-13 reviews"));
        final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        final MvcResult first = mvc.perform(get("/api/review-game/buckets"))
                .andExpect(status().isOk())
                .andReturn();
        final String etag = first.getResponse().getHeader(HttpHeaders.ETAG);
        assertNotNull(etag);

        mvc.perform(get("/api/review-game/buckets").header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isNotModified());

        // A plain request after the conditional one still gets the body.
        mvc.perform(get("/api/review-game/buckets"))
                .andExpect(status().isOk());
    }

    // --- Finding 1: the @Cacheable(unless) expression must skip caching non-2xx ---

    @Test
    void cacheUnlessExpression_cachesOnly2xxResponses() throws Exception {
        final Field f = ReviewGameStateController.class.getDeclaredField("CACHE_ONLY_2XX");
        f.setAccessible(true);
        final String exprText = (String) f.get(null);
        final Expression expr = new SpelExpressionParser().parseExpression(exprText);

        // unless == false  => the result IS cached
        assertFalse(unless(expr, ResponseEntity.ok().body("payload")), "200 OK must be cached");
        // unless == true   => the result is NOT cached
        assertTrue(unless(expr, ResponseEntity.status(304).build()), "304 must never be cached");
        assertTrue(unless(expr, ResponseEntity.notFound().build()), "404 must not be cached");
        assertTrue(unless(expr, null), "null must not be cached");
    }

    // --- Rollover gap: the live "today" endpoints must never cache an empty round, so a
    // race during post-midnight lazy generation can't pin a not-yet-regenerated day. ---

    @Test
    void getToday_doesNotCacheEmptyRound() throws Exception {
        final Expression expr = cacheUnlessExpr("CACHE_ONLY_2XX_NONEMPTY_PICKS");

        final ReviewGameStateController.ReviewGameStateDto empty =
                new ReviewGameStateController.ReviewGameStateDto(LocalDate.now(), List.of(), List.of(), List.of());
        assertTrue(unless(expr, ResponseEntity.ok(empty)), "an empty round must NOT be cached");

        final SteamAppDetail detail = mock(SteamAppDetail.class);
        final ReviewGameStateController.ReviewGameStateDto populated =
                new ReviewGameStateController.ReviewGameStateDto(LocalDate.now(), List.of("1-100"), List.of("Title"), List.of(detail));
        assertFalse(unless(expr, ResponseEntity.ok(populated)), "a populated round must be cached");

        assertTrue(unless(expr, ResponseEntity.status(304).build()), "304 must never be cached");
    }

    @Test
    void cacheUnless_doesNotCacheEmptyLists() throws Exception {
        final Expression expr = cacheUnlessExpr("CACHE_ONLY_2XX_NONEMPTY_LIST");

        assertTrue(unless(expr, ResponseEntity.ok(List.of())), "an empty details list must NOT be cached");
        assertFalse(unless(expr, ResponseEntity.ok(List.of(mock(SteamAppDetail.class)))), "a non-empty list must be cached");
        assertTrue(unless(expr, ResponseEntity.status(304).build()), "304 must never be cached");
    }

    /** Reads a private static SpEL string constant from the controller and parses it. */
    private static Expression cacheUnlessExpr(String constantName) throws Exception {
        final Field f = ReviewGameStateController.class.getDeclaredField(constantName);
        f.setAccessible(true);
        return new SpelExpressionParser().parseExpression((String) f.get(null));
    }

    private static boolean unless(Expression expr, ResponseEntity<?> result) {
        final StandardEvaluationContext ctx = new StandardEvaluationContext();
        ctx.setVariable("result", result);
        return Boolean.TRUE.equals(expr.getValue(ctx, Boolean.class));
    }

    // --- Stale-round root cause: the live cache keys must embed today's UTC date so a
    // previous day's cached entry can never be served after the 00:00 UTC rollover. ---

    @Test
    void getToday_cacheKeyEmbedsTodayUtcDate() throws Exception {
        assertEquals("today-picks:" + GameDate.todayUtc(),
                evalCacheKey("getToday"),
                "the /today cache key must be scoped to the UTC date, not a static 'picks' key");
    }

    /** Reads a method's @Cacheable key SpEL and evaluates it (the key uses a T(GameDate) static call). */
    private static String evalCacheKey(String method, Class<?>... params) throws Exception {
        return evalCacheKeyWithVars(method, Map.of(), params);
    }

    /** Evaluates a method's @Cacheable key SpEL with the given SpEL variables in scope. */
    private static String evalCacheKeyWithVars(String method, Map<String, Object> vars, Class<?>... params) throws Exception {
        final Cacheable c = ReviewGameStateController.class.getMethod(method, params).getAnnotation(Cacheable.class);
        final Expression expr = new SpelExpressionParser().parseExpression(c.key());
        final StandardEvaluationContext ctx = new StandardEvaluationContext();
        vars.forEach(ctx::setVariable);
        return expr.getValue(ctx, String.class);
    }

    // --- Cache-key scoping: the /days body depends on `limit`, so the key must too. ---

    @Test
    void listDays_cacheKeyIncludesTheClampedLimit() throws Exception {
        final Class<?>[] signature = {int.class};

        assertEquals("days:5", evalCacheKeyWithVars("listDays", Map.of("limit", 5), signature));
        assertNotEquals(
                evalCacheKeyWithVars("listDays", Map.of("limit", 5), signature),
                evalCacheKeyWithVars("listDays", Map.of("limit", 3650), signature),
                "two different limits must not share one cache entry");
        assertEquals("days:3650", evalCacheKeyWithVars("listDays", Map.of("limit", 9999), signature),
                "an over-large limit must key on the clamped value the method actually uses");
    }

    @Test
    void buckets_cachesOnlyThe200Body() {
        final ConcurrentMapCacheManager cacheManager = new ConcurrentMapCacheManager("one-day");
        final CacheInterceptor interceptor = new CacheInterceptor();
        interceptor.setCacheManager(cacheManager);
        interceptor.setCacheOperationSource(new AnnotationCacheOperationSource());
        interceptor.afterSingletonsInstantiated();
        final ProxyFactory proxyFactory = new ProxyFactory(controller);
        proxyFactory.addAdvice(interceptor);
        final ReviewGameStateController cachingController = (ReviewGameStateController) proxyFactory.getProxy();

        when(service.getBucketLabels()).thenReturn(List.of("1-13"));
        when(service.getBucketTitles()).thenReturn(List.of("0-13 reviews"));

        assertEquals(200, cachingController.buckets().getStatusCode().value());
        final ResponseEntity<?> cached =
                (ResponseEntity<?>) cacheManager.getCache("one-day").get("buckets").get();
        // A cached 304 would replay a bodyless response to clients that never sent the ETag.
        assertEquals(200, cached.getStatusCode().value());
        assertNotNull(cached.getBody());
        assertEquals(200, cachingController.buckets().getStatusCode().value());
    }

    @Test
    void alwaysPickHistory_cachesOnlyTheAllTimeView() throws Exception {
        final Cacheable c = ReviewGameStateController.class
                .getMethod("alwaysPickHistory", String.class, String.class)
                .getAnnotation(Cacheable.class);
        final Expression cond = new SpelExpressionParser().parseExpression(c.condition());

        assertTrue(evalCondition(cond, null, null), "all-time view must be cached");
        assertTrue(evalCondition(cond, "", " "), "blank range is the all-time view");
        assertFalse(evalCondition(cond, "2030-01-01", "2030-01-02"), "explicit ranges must not mint cache keys");
        assertFalse(evalCondition(cond, "2030-01-01", null), "one-sided ranges must not mint cache keys");
    }

    private static boolean evalCondition(Expression expr, String from, String to) {
        final StandardEvaluationContext ctx = new StandardEvaluationContext();
        ctx.setVariable("from", from);
        ctx.setVariable("to", to);
        return Boolean.TRUE.equals(expr.getValue(ctx, Boolean.class));
    }

    @Test
    void archiveMonth_doesNotCacheEmptyMonths() throws Exception {
        final Cacheable c = ReviewGameStateController.class
                .getMethod("archiveMonth", String.class)
                .getAnnotation(Cacheable.class);
        final Field f = ReviewGameStateController.class.getDeclaredField("CACHE_ONLY_2XX_NONEMPTY_LIST");
        f.setAccessible(true);
        assertEquals((String) f.get(null), c.unless(),
                "an empty month (200 []) must not mint a cache entry per client-supplied month");
    }
}
