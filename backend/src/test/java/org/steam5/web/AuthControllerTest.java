package org.steam5.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.ResponseEntity;
import org.steam5.auth.OpenIdNonceStore;
import org.steam5.repository.UserRepository;
import org.steam5.service.AuthTokenService;
import org.steam5.service.SteamUserService;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class AuthControllerTest {

    private static final String CALLBACK_BASE = "https://steam5.org/api/auth/steam/callback";
    private static final String STEAM_ID = "76561198000000000";
    private static final String CLAIMED_ID = "https://steamcommunity.com/openid/id/" + STEAM_ID;

    private static AuthController controller(AuthTokenService token, SteamUserService users,
                                             UserRepository userRepo, OpenIdNonceStore nonceStore) {
        return new AuthController(token, users, userRepo, nonceStore);
    }

    private static AuthController emptyController() {
        return controller(mock(AuthTokenService.class), mock(SteamUserService.class),
                mock(UserRepository.class), new OpenIdNonceStore());
    }

    @Test
    void verificationRequestCarriesTheResponseTimeout() {
        assertEquals(java.time.Duration.ofSeconds(10),
                emptyController().verificationRequest("openid.mode=check_authentication").timeout().orElseThrow());
    }

    @Test
    void aBlankRedirectBaseRefusesToStart() {
        // A present-but-empty REDIRECT_BASE beats the placeholder default and would produce a
        // relative openid.return_to and a null://null realm; the guard must stop startup.
        final AuthController controller = emptyController();
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "defaultRedirectBase", " ");

        assertThrows(IllegalStateException.class, controller::requireRedirectBase);

        org.springframework.test.util.ReflectionTestUtils.setField(controller, "defaultRedirectBase", "steam5.org");
        assertThrows(IllegalStateException.class, controller::requireRedirectBase);

        org.springframework.test.util.ReflectionTestUtils.setField(controller, "defaultRedirectBase", "https://steam5.org");
        controller.requireRedirectBase();
    }

    /** Controller whose Steam verification step is stubbed to succeed. */
    private static AuthController verifiedController(OpenIdNonceStore nonceStore) {
        AuthTokenService token = mock(AuthTokenService.class);
        SteamUserService users = mock(SteamUserService.class);
        UserRepository userRepo = mock(UserRepository.class);
        when(token.generateToken(anyString())).thenReturn("fresh-token");
        return new AuthController(token, users, userRepo, nonceStore) {
            @Override
            boolean steamVerifies(Map<String, String> params) {
                return true;
            }
        };
    }

    /** Builds an assertion param map for a callback issued against {@code returnToBase}. */
    private static Map<String, String> assertionParams(OpenIdNonceStore nonceStore, String returnToBase) {
        final String nonce = nonceStore.issue(returnToBase);
        final Map<String, String> params = new HashMap<>();
        params.put("openid.mode", "id_res");
        params.put("openid.claimed_id", CLAIMED_ID);
        params.put("openid.identity", CLAIMED_ID);
        params.put("openid.signed", "assoc_handle,signed,claimed_id,identity,return_to");
        params.put("openid.return_to", returnToBase + "?state=abc&nonce=" + nonce);
        return params;
    }

    @Test
    void startLogin_redirectsToSteamWithSingleUseNonce() {
        AuthController controller = emptyController();
        ResponseEntity<Void> res = controller.startLogin(null, null);
        assertEquals(302, res.getStatusCode().value());
        assertNotNull(res.getHeaders().getLocation());
        final String location = res.getHeaders().getLocation().toString();
        assertTrue(location.contains("steamcommunity.com/openid/login"));
        final String returnTo = URLDecoder.decode(
                location.substring(location.indexOf("openid.return_to=") + "openid.return_to=".length(),
                        location.indexOf("&openid.realm=")),
                StandardCharsets.UTF_8);
        assertTrue(returnTo.contains("nonce="));
        assertTrue(returnTo.substring(returnTo.indexOf("nonce=") + 6).length() >= 32);
    }

    @Test
    void validate_returns200WithNoStoreForValidTokenAnd401ForMissing() {
        AuthTokenService token = mock(AuthTokenService.class);
        UserRepository userRepo = mock(UserRepository.class);
        when(userRepo.findById("123")).thenReturn(Optional.empty());
        AuthController controller = controller(token, mock(SteamUserService.class), userRepo, new OpenIdNonceStore());

        // validate() takes the identity the @CurrentUser resolver extracted (header scheme
        // parsing and the cookie fallback live there, covered by
        // CurrentUserArgumentResolverTest); it only decides 200 vs 401.
        var ok = controller.validate("123");
        assertEquals(200, ok.getStatusCode().value());
        assertNotNull(ok.getBody());
        assertEquals(true, ((Map<?, ?>) ok.getBody()).get("valid"));
        // Per-user token validation must never be stored by any cache (shared or private).
        assertEquals("no-store", ok.getHeaders().getCacheControl());

        var bad = controller.validate(null);
        assertEquals(401, bad.getStatusCode().value());
        assertNotNull(bad.getBody());
        assertEquals(false, ((Map<?, ?>) bad.getBody()).get("valid"));
    }

    @Test
    void callback_validAssertion_returnsTokenWithNoStoreAndReplayIsRejected() {
        final OpenIdNonceStore nonceStore = new OpenIdNonceStore();
        final AuthController controller = verifiedController(nonceStore);
        final Map<String, String> params = assertionParams(nonceStore, CALLBACK_BASE);

        final var res = controller.callback(params);
        assertEquals(200, res.getStatusCode().value());
        assertNotNull(res.getBody());
        assertEquals(STEAM_ID, ((Map<?, ?>) res.getBody()).get("steamId"));
        assertEquals("fresh-token", ((Map<?, ?>) res.getBody()).get("token"));
        assertEquals("no-store", res.getHeaders().getCacheControl());
        // Same nonce again → 401 (single-use).
        assertEquals(401, controller.callback(params).getStatusCode().value());
    }

    @ParameterizedTest
    @MethodSource("rejectedCallbackParams")
    void callback_rejectsInvalidAssertion(Function<OpenIdNonceStore, Map<String, String>> paramsFactory,
                                          int expectedStatus) {
        final OpenIdNonceStore nonceStore = new OpenIdNonceStore();
        final AuthController controller = verifiedController(nonceStore);

        assertEquals(expectedStatus,
                controller.callback(paramsFactory.apply(nonceStore)).getStatusCode().value());
    }

    private static Stream<Arguments> rejectedCallbackParams() {
        return Stream.of(
                Arguments.of((Function<OpenIdNonceStore, Map<String, String>>) ignored -> {
                    final Map<String, String> params = new HashMap<>();
                    params.put("openid.claimed_id", CLAIMED_ID);
                    params.put("openid.identity", CLAIMED_ID);
                    params.put("openid.signed", "claimed_id");
                    params.put("openid.return_to", CALLBACK_BASE);
                    return params;
                }, 401),
                Arguments.of((Function<OpenIdNonceStore, Map<String, String>>) nonceStore -> {
                    // Nonce issued for the real callback base, but the assertion echoes a
                    // different return_to (attacker-controlled realm/redirect).
                    final String nonce = nonceStore.issue(CALLBACK_BASE);
                    final Map<String, String> params = new HashMap<>();
                    params.put("openid.claimed_id", CLAIMED_ID);
                    params.put("openid.identity", CLAIMED_ID);
                    params.put("openid.signed", "claimed_id");
                    params.put("openid.return_to", "https://evil.example.com/api/auth/steam/callback?nonce=" + nonce);
                    return params;
                }, 401),
                Arguments.of((Function<OpenIdNonceStore, Map<String, String>>) nonceStore -> {
                    final Map<String, String> params = assertionParams(nonceStore, CALLBACK_BASE);
                    params.put("openid.identity", "https://steamcommunity.com/openid/id/11111111111111111");
                    return params;
                }, 400),
                Arguments.of((Function<OpenIdNonceStore, Map<String, String>>) nonceStore -> {
                    final Map<String, String> params = assertionParams(nonceStore, CALLBACK_BASE);
                    params.put("openid.signed", "identity");
                    return params;
                }, 400),
                Arguments.of((Function<OpenIdNonceStore, Map<String, String>>) nonceStore -> {
                    final Map<String, String> params = assertionParams(nonceStore, CALLBACK_BASE);
                    // Unanchored matching would accept this; matches() must not.
                    params.put("openid.claimed_id", CLAIMED_ID + "/../evil");
                    params.put("openid.identity", CLAIMED_ID + "/../evil");
                    return params;
                }, 400));
    }

    @Test
    void baseOf_stripsQueryButKeepsPath() {
        assertEquals(CALLBACK_BASE, AuthController.baseOf(CALLBACK_BASE + "?state=abc&nonce=xyz"));
        assertNull(AuthController.baseOf("not a url"));
        assertNull(AuthController.baseOf(null));
    }

    @Test
    void queryParam_extractsValues() {
        assertEquals("xyz", AuthController.queryParam(CALLBACK_BASE + "?nonce=xyz", "nonce"));
        assertEquals("xyz", AuthController.queryParam(CALLBACK_BASE + "?state=abc&nonce=xyz", "nonce"));
        assertNull(AuthController.queryParam(CALLBACK_BASE, "nonce"));
        assertNull(AuthController.queryParam(null, "nonce"));
    }

    @Test
    void logout_invalidatesTokensForTheCurrentUserAndNeverCaches() {
        AuthTokenService token = mock(AuthTokenService.class);
        AuthController controller = controller(token, mock(SteamUserService.class), mock(UserRepository.class), new OpenIdNonceStore());

        final ResponseEntity<?> res = controller.logout(STEAM_ID);

        assertEquals(200, res.getStatusCode().value());
        assertEquals("no-store", res.getHeaders().getCacheControl());
        org.mockito.Mockito.verify(token).invalidateTokensIssuedBefore(
                org.mockito.ArgumentMatchers.eq(STEAM_ID), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void logout_withoutAValidSessionReturns401() {
        AuthTokenService token = mock(AuthTokenService.class);
        AuthController controller = controller(token, mock(SteamUserService.class), mock(UserRepository.class), new OpenIdNonceStore());

        final ResponseEntity<?> res = controller.logout(null);

        assertEquals(401, res.getStatusCode().value());
        verifyNoInteractions(token);
    }
}
