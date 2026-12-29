package org.steam5.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class RequestPathNormalizerTest {

    @ParameterizedTest
    @MethodSource("normalizationCases")
    void normalizesPath(String uri, String contextPath, String expected) {
        final MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        if (!contextPath.isEmpty()) {
            req.setContextPath(contextPath);
        }
        req.setRequestURI(uri);
        assertEquals(expected, RequestPathNormalizer.normalizedPath(req));
    }

    private static Stream<Arguments> normalizationCases() {
        return Stream.of(
                Arguments.of("/api/profile;/76561198000000000", "", "/api/profile/76561198000000000"),
                Arguments.of("/steam5/api/profile/1", "/steam5", "/api/profile/1"),
                Arguments.of("/api/users/%73earch", "", "/api/users/search"),
                Arguments.of("/steam%35/api/users/search", "/steam5", "/api/users/search"),
                Arguments.of("/api/users/%zz", "", "/api/users/%zz"));
    }
}

class ProfileRateLimitFilterTest {

    private final PathRateLimitFilter filter = new PathRateLimitFilter();

    @Test
    void semicolonPathParametersDoNotBypassTheLimiter() {
        final MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/profile;/76561198000000000");
        req.setRequestURI("/api/profile;/76561198000000000");
        assertFalse(filter.shouldNotFilter(req));
    }

    @Test
    void otherApiPathsAreNotLimited() {
        final MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/review-game/today");
        req.setRequestURI("/api/review-game/today");
        assertTrue(filter.shouldNotFilter(req));
    }
}

class UserSearchRateLimitFilterTest {

    private final PathRateLimitFilter filter = new PathRateLimitFilter();

    @Test
    void percentEncodedPathDoesNotBypassTheLimiter() {
        final MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/users/%73earch");
        req.setRequestURI("/api/users/%73earch");
        assertFalse(filter.shouldNotFilter(req));
    }
}


class PathRateLimitFilterTest {

    private final PathRateLimitFilter filter = new PathRateLimitFilter();
    private final FilterChain chain = mock(FilterChain.class);

    private static MockHttpServletRequest req(String path, String method) {
        final MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        request.setRemoteAddr("203.0.113.7");
        return request;
    }

    @Test
    void skipsOptionsPreflightsForEveryRule() {
        for (final String path : new String[]{
                "/api/users/search", "/api/profile/1", "/api/auth/validate"}) {
            assertTrue(filter.shouldNotFilter(req(path, "OPTIONS")), path);
        }
    }

    @Test
    void searchIsLimitedToThirtyPerMinuteWithTheShared429Body() throws Exception {
        for (int i = 0; i < 30; i++) {
            filter.doFilterInternal(req("/api/users/search", "GET"), new MockHttpServletResponse(), chain);
        }
        final MockHttpServletResponse limited = new MockHttpServletResponse();
        filter.doFilterInternal(req("/api/users/search", "GET"), limited, chain);

        assertEquals(429, limited.getStatus());
        assertEquals("application/json", limited.getContentType());
        assertEquals("{\"error\":\"rate_limit_exceeded\"}", limited.getContentAsString());
    }

    @Test
    void exhaustingOneRuleDoesNotLimitAnother() throws Exception {
        for (int i = 0; i < 31; i++) {
            filter.doFilterInternal(req("/api/users/search", "GET"), new MockHttpServletResponse(), chain);
        }
        final MockHttpServletResponse profile = new MockHttpServletResponse();
        filter.doFilterInternal(req("/api/profile/76561198000000000", "GET"), profile, chain);

        assertEquals(200, profile.getStatus());
    }

    @Test
    void profileBurstAboveTheOldSixtyPerMinuteBudgetStaysAllowed() throws Exception {
        // The profile rule is keyed on the Next server's shared address, so 60/min capped the
        // whole site's profile traffic; the budget must absorb an ordinary burst.
        for (int i = 0; i < 100; i++) {
            final MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilterInternal(req("/api/profile/76561198000000000", "GET"), response, chain);
            assertEquals(200, response.getStatus(), "request " + (i + 1) + " must not be rate limited");
        }
    }
}
