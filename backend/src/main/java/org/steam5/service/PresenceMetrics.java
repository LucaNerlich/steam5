package org.steam5.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * Micrometer metrics for the round-presence WebSocket feature.
 */
@Component
public class PresenceMetrics {

    private final Counter handshakeRejected;
    private final Counter broadcastFailures;
    private final Counter ticketsIssued;
    private final Counter ticketsInvalid;
    private final Counter idleTimeouts;
    private final MeterRegistry meterRegistry;

    public PresenceMetrics(final MeterRegistry meterRegistry, @Lazy final RoundPresenceService presenceService) {
        this.meterRegistry = meterRegistry;
        this.handshakeRejected = counter("presence.handshake.rejected", "Presence WebSocket handshakes rejected");
        this.broadcastFailures = counter("presence.broadcast.failures", "Failed presence snapshot broadcasts to a session");
        this.ticketsIssued = counter("presence.ticket.issued", "Short-lived WebSocket tickets issued");
        this.ticketsInvalid = counter("presence.ticket.invalid", "Invalid or expired WebSocket tickets presented at handshake");
        this.idleTimeouts = counter("presence.session.idle_timeout", "Presence sessions closed due to inactivity");

        Gauge.builder("presence.connections.active", presenceService::activeConnectionCount)
                .description("Active presence WebSocket connections")
                .register(meterRegistry);
    }

    public void recordHandshakeRejected() {
        handshakeRejected.increment();
    }

    public void recordBroadcastFailure() {
        broadcastFailures.increment();
    }

    public void recordTicketIssued() {
        ticketsIssued.increment();
    }

    public void recordTicketInvalid() {
        ticketsInvalid.increment();
    }

    public void recordIdleTimeout() {
        idleTimeouts.increment();
    }

    public void recordRegistrationRejected(final String reason) {
        counter("presence.registration.rejected", "Presence session registrations rejected after handshake", "reason", reason)
                .increment();
    }

    private Counter counter(final String name, final String description, final String... tags) {
        final Counter.Builder builder = Counter.builder(name).description(description);
        for (int i = 0; i < tags.length; i += 2) {
            builder.tag(tags[i], tags[i + 1]);
        }
        return builder.register(meterRegistry);
    }
}
