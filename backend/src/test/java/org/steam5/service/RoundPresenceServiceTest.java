package org.steam5.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.steam5.config.PresenceProperties;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RoundPresenceServiceTest {

    private RoundPresenceService service;
    private PresenceProperties properties;

    @BeforeEach
    void setUp() {
        properties = new PresenceProperties();
        properties.setMaxGlobalConnections(100);
        properties.setMaxScopeConnections(50);
        properties.setMaxIpConnections(5);
        properties.setIdleTimeoutSeconds(90);

        @SuppressWarnings("unchecked")
        final ObjectProvider<PresenceMetrics> metricsProvider = mock(ObjectProvider.class);
        when(metricsProvider.getObject()).thenReturn(mock(PresenceMetrics.class));

        service = new RoundPresenceService(new ObjectMapper(), properties, metricsProvider);
    }

    @Test
    void registerAddsSessionToItsScope() {
        final WebSocketSession session = sessionFor("2026-07-12", "127.0.0.1", null, null, null);

        assertEquals(RoundPresenceService.RegisterResult.OK, service.register(session));

        assertEquals(1, service.scopeSize("2026-07-12"));
        assertEquals(0, service.scopeSize("2026-07-13"));
    }

    @Test
    void registerIsolatesScopesFromEachOther() {
        final WebSocketSession scopeA1 = sessionFor("scopeA", "1.1.1.1", null, null, null);
        final WebSocketSession scopeA2 = sessionFor("scopeA", "1.1.1.2", null, null, null);
        final WebSocketSession scopeB1 = sessionFor("scopeB", "1.1.1.3", null, null, null);

        service.register(scopeA1);
        service.register(scopeA2);
        service.register(scopeB1);

        assertEquals(2, service.scopeSize("scopeA"));
        assertEquals(1, service.scopeSize("scopeB"));
    }

    @Test
    void unregisterRemovesSessionFromScope() {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(session);
        assertEquals(1, service.scopeSize("scopeA"));

        service.unregister(session);

        assertEquals(0, service.scopeSize("scopeA"));
    }

    @Test
    void registerRejectsWhenIpLimitExceeded() {
        for (int i = 0; i < 5; i++) {
            assertEquals(RoundPresenceService.RegisterResult.OK,
                    service.register(sessionFor("scopeA", "10.0.0.1", null, null, null)));
        }

        final WebSocketSession overflow = sessionFor("scopeA", "10.0.0.1", null, null, null);
        assertEquals(RoundPresenceService.RegisterResult.IP_LIMIT, service.register(overflow));
    }

    @Test
    void snapshotDeduplicatesAuthenticatedPlayersBySteamId() {
        final WebSocketSession tab1 = sessionFor("scopeA", "1.1.1.1", "76561", "Alice", "http://avatar/alice");
        final WebSocketSession tab2 = sessionFor("scopeA", "1.1.1.2", "76561", "Alice", "http://avatar/alice");
        final WebSocketSession tab3 = sessionFor("scopeA", "1.1.1.3", "99999", "Bob", "http://avatar/bob");
        final WebSocketSession anon = sessionFor("scopeA", "1.1.1.4", null, null, null);

        final RoundPresenceService.Snapshot snapshot =
                service.computeSnapshot(List.of(tab1, tab2, tab3, anon));

        assertEquals(4, snapshot.totalCount());
        assertEquals(1, snapshot.anonymousCount());
        assertEquals(3, snapshot.uniquePlayerCount());
        assertEquals(2, snapshot.players().size());
        assertEquals(List.of("76561", "99999"),
                snapshot.players().stream().map(RoundPresenceService.PlayerInfo::steamId).toList());
    }

    @Test
    void snapshotGroupsAnonymousSessionsByIpForUniqueCount() {
        final WebSocketSession anonTab1 = sessionFor("scopeA", "9.9.9.9", null, null, null);
        final WebSocketSession anonTab2 = sessionFor("scopeA", "9.9.9.9", null, null, null);

        final RoundPresenceService.Snapshot snapshot =
                service.computeSnapshot(List.of(anonTab1, anonTab2));

        assertEquals(2, snapshot.totalCount());
        assertEquals(2, snapshot.anonymousCount());
        assertEquals(1, snapshot.uniquePlayerCount());
        assertTrue(snapshot.players().isEmpty());
    }

    @Test
    void snapshotSkipsClosedSessions() {
        final WebSocketSession open = sessionFor("scopeA", "1.1.1.1", "1", "Alice", "http://avatar/a");
        final WebSocketSession closed = sessionFor("scopeA", "1.1.1.2", "2", "Bob", "http://avatar/b");
        when(closed.isOpen()).thenReturn(false);

        final RoundPresenceService.Snapshot snapshot =
                service.computeSnapshot(List.of(open, closed));

        assertEquals(1, snapshot.totalCount());
        assertEquals(1, snapshot.uniquePlayerCount());
        assertEquals(1, snapshot.players().size());
        assertEquals("1", snapshot.players().get(0).steamId());
    }

    @Test
    void broadcastPrunesClosedSessions() {
        final WebSocketSession open = sessionFor("scopeA", "1.1.1.1", "1", "Alice", "http://avatar/a");
        final WebSocketSession closed = sessionFor("scopeA", "1.1.1.2", "2", "Bob", "http://avatar/b");
        when(closed.isOpen()).thenReturn(false);

        service.register(open);
        service.register(closed);
        assertEquals(2, service.scopeSize("scopeA"));

        service.broadcastSnapshot("scopeA");

        assertEquals(1, service.scopeSize("scopeA"));
        assertTrue(service.sessionsFor("scopeA").contains(open));
    }

    @Test
    void broadcastPrunesSessionsThatExceedTheSendLimit() throws IOException {
        // ConcurrentWebSocketSessionDecorator signals a hopeless client with
        // SessionLimitExceededException, a RuntimeException the old catch missed: it aborted
        // the loop, so every later session in the scope missed the snapshot and the offender
        // stayed registered.
        final WebSocketSession healthy = sessionFor("scopeA", "1.1.1.1", "1", "Alice", "http://avatar/a");
        final WebSocketSession stuck = sessionFor("scopeA", "1.1.1.2", "2", "Bob", "http://avatar/b");
        doThrow(new SessionLimitExceededException("buffer", CloseStatus.SESSION_NOT_RELIABLE))
                .when(stuck).sendMessage(any(TextMessage.class));

        // Offender first: the healthy session must still receive the snapshot after it.
        service.register(stuck);
        service.register(healthy);

        service.broadcastSnapshot("scopeA");

        assertEquals(1, service.scopeSize("scopeA"));
        assertFalse(service.sessionsFor("scopeA").contains(stuck));
        verify(healthy).sendMessage(any(TextMessage.class));
    }

    @Test
    void broadcastPrunesSessionsThatFailToSend() throws IOException {
        final WebSocketSession healthy = sessionFor("scopeA", "1.1.1.1", "1", "Alice", "http://avatar/a");
        final WebSocketSession faulty = sessionFor("scopeA", "1.1.1.2", "2", "Bob", "http://avatar/b");
        doThrow(new IOException("boom")).when(faulty).sendMessage(any(TextMessage.class));

        service.register(healthy);
        service.register(faulty);

        service.broadcastSnapshot("scopeA");

        assertEquals(1, service.scopeSize("scopeA"));
        assertFalse(service.sessionsFor("scopeA").contains(faulty));
        verify(healthy, atLeastOnce()).sendMessage(any(TextMessage.class));
    }

    @Test
    void broadcastIsSafeWhenScopeHasNoSessions() {
        assertDoesNotThrow(() -> service.broadcastSnapshot("unknownScope"));
    }

    @Test
    void broadcastSendsFullSnapshotToAnonymousSessionsToo() throws IOException {
        final WebSocketSession authed = sessionFor("scopeA", "1.1.1.1", "1", "Alice", "http://avatar/a");
        final WebSocketSession anon = sessionFor("scopeA", "1.1.1.2", null, null, null);

        service.register(authed);
        service.register(anon);
        service.broadcastSnapshot("scopeA");

        final var authedCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(authed).sendMessage(authedCaptor.capture());
        final var authedSnapshot = new ObjectMapper().readValue(
                authedCaptor.getValue().getPayload(), RoundPresenceService.Snapshot.class);
        assertEquals(2, authedSnapshot.totalCount());
        assertEquals(2, authedSnapshot.uniquePlayerCount());
        assertEquals(1, authedSnapshot.players().size());

        final var anonCaptor = ArgumentCaptor.forClass(TextMessage.class);
        verify(anon).sendMessage(anonCaptor.capture());
        final var anonSnapshot = new ObjectMapper().readValue(
                anonCaptor.getValue().getPayload(), RoundPresenceService.Snapshot.class);
        assertEquals(2, anonSnapshot.totalCount());
        assertEquals(1, anonSnapshot.anonymousCount());
        assertEquals(2, anonSnapshot.uniquePlayerCount());
        assertEquals(1, anonSnapshot.players().size());
    }

    @Test
    void sweepClosesIdleSessions() throws IOException {
        properties.setIdleTimeoutSeconds(1);
        final WebSocketSession idle = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(idle);
        idle.getAttributes().put(RoundPresenceService.ATTR_LAST_ACTIVITY, System.currentTimeMillis() - 5_000L);

        service.sweepIdleAndClosed();

        verify(idle).close(CloseStatus.GOING_AWAY);
        assertEquals(0, service.scopeSize("scopeA"));
    }

    @Test
    void handleClientMessageUpdatesActivityOnPing() {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        session.getAttributes().put(RoundPresenceService.ATTR_LAST_ACTIVITY, 1L);

        service.handleClientMessage(session, "{\"type\":\"ping\"}");

        final Long updated = (Long) session.getAttributes().get(RoundPresenceService.ATTR_LAST_ACTIVITY);
        assertNotNull(updated);
        assertTrue(updated > 1L);
    }

    private static final AtomicInteger SESSION_ID = new AtomicInteger();

    // --- A failed broadcast must not evict a live session (a concurrent write used to) ---

    @Test
    void overlappingBroadcastsReachTheSessionAndKeepItRegistered() throws IOException {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(session);

        // Two broadcasts for one scope, as a join/leave racing the sweep produces. With
        // the serializing wrapper each send is delivered in turn instead of colliding.
        service.broadcastSnapshot("scopeA");
        service.broadcastSnapshot("scopeA");

        verify(session, times(2)).sendMessage(any(TextMessage.class));
        assertEquals(1, service.scopeSize("scopeA"), "the session must stay in its scope");
    }

    @Test
    void concurrentBroadcastsForTheSameScopeAreSerializedBeforeComputing() throws Exception {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(session);
        final RoundPresenceService spy = spy(service);
        final CountDownLatch firstComputing = new CountDownLatch(1);
        final CountDownLatch releaseFirst = new CountDownLatch(1);
        final AtomicInteger computes = new AtomicInteger();
        doAnswer(invocation -> {
            if (computes.incrementAndGet() == 1) {
                firstComputing.countDown();
                releaseFirst.await(2, TimeUnit.SECONDS);
            }
            return invocation.callRealMethod();
        }).when(spy).computeSnapshot(org.mockito.ArgumentMatchers.anyList());

        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Future<?> first = pool.submit(() -> spy.broadcastSnapshot("scopeA"));
            assertTrue(firstComputing.await(2, TimeUnit.SECONDS));
            final Future<?> second = pool.submit(() -> spy.broadcastSnapshot("scopeA"));
            Thread.sleep(150);
            assertEquals(1, computes.get(), "a same-scope broadcast must wait for the in-flight one");
            releaseFirst.countDown();
            first.get(2, TimeUnit.SECONDS);
            second.get(2, TimeUnit.SECONDS);
            assertEquals(2, computes.get());
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void aFailedBroadcastToAnOpenSessionKeepsTheSession() throws IOException {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(session);
        doThrow(new IllegalStateException("concurrent write")).when(session).sendMessage(any(TextMessage.class));

        service.broadcastSnapshot("scopeA");

        assertEquals(1, service.scopeSize("scopeA"), "a still-open session must not be pruned");

        // ...and it keeps receiving the following broadcasts.
        doNothing().when(session).sendMessage(any(TextMessage.class));
        service.broadcastSnapshot("scopeA");
        verify(session, times(2)).sendMessage(any(TextMessage.class));
    }

    @Test
    void aClosedSessionIsStillPruned() throws IOException {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(session);
        when(session.isOpen()).thenReturn(false);

        service.broadcastSnapshot("scopeA");

        assertEquals(0, service.scopeSize("scopeA"), "a closed session must be pruned");
        verify(session, never()).sendMessage(any(TextMessage.class));
    }

    private static WebSocketSession sessionFor(final String scopeKey,
                                               final String clientIp,
                                               final String steamId,
                                               final String personaName,
                                               final String avatar) {
        final Map<String, Object> attrs = new HashMap<>();
        attrs.put(RoundPresenceService.ATTR_SCOPE_KEY, scopeKey);
        if (clientIp != null) attrs.put(RoundPresenceService.ATTR_CLIENT_IP, clientIp);
        if (steamId != null) attrs.put(RoundPresenceService.ATTR_STEAM_ID, steamId);
        if (personaName != null) attrs.put(RoundPresenceService.ATTR_PERSONA_NAME, personaName);
        if (avatar != null) attrs.put(RoundPresenceService.ATTR_AVATAR, avatar);

        final WebSocketSession session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(attrs);
        when(session.isOpen()).thenReturn(true);
        when(session.getId()).thenReturn("session-" + SESSION_ID.incrementAndGet());
        return session;
    }

    @Test
    void pruneSessionReleasesTheSendWrapperEvenWhenTheSessionIsAlreadyGone() throws Exception {
        final WebSocketSession session = sessionFor("scopeA", "1.1.1.1", null, null, null);
        service.register(session);
        service.broadcastSnapshot("scopeA"); // creates the send wrapper

        // The race: the broadcast snapshot still holds the session after unregister removed it.
        final Method prune = RoundPresenceService.class.getDeclaredMethod(
                "pruneSession", CopyOnWriteArrayList.class, WebSocketSession.class);
        prune.setAccessible(true);
        assertFalse((boolean) prune.invoke(service, new CopyOnWriteArrayList<>(), session),
                "the session was already absent from the scope list");

        final Field sendSessions = RoundPresenceService.class.getDeclaredField("sendSessions");
        sendSessions.setAccessible(true);
        assertTrue(((Map<?, ?>) sendSessions.get(service)).isEmpty(),
                "a wrapper created for an unregistered session must not leak");
    }

    @Test
    void unregisterReleasesThePerIpSlotForTheNextRegister() {
        // The counter fix keeps check/increment/decrement/remove in one critical section;
        // this pins the release invariant a broken decrement would silently lose.
        final WebSocketSession first = sessionFor("scopeA", "10.0.0.1", null, null, null);
        service.register(first);
        for (int i = 1; i < 5; i++) {
            assertEquals(RoundPresenceService.RegisterResult.OK,
                    service.register(sessionFor("scopeA", "10.0.0.1", null, null, null)));
        }
        assertEquals(RoundPresenceService.RegisterResult.IP_LIMIT,
                service.register(sessionFor("scopeA", "10.0.0.1", null, null, null)));

        service.unregister(first);

        assertEquals(RoundPresenceService.RegisterResult.OK,
                service.register(sessionFor("scopeA", "10.0.0.1", null, null, null)));
    }
}
