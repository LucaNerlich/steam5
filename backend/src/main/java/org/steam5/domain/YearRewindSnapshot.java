package org.steam5.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.OffsetDateTime;

@Entity
@Table(name = "year_rewind_snapshots")
@IdClass(YearRewindSnapshot.Pk.class)
@Data
@NoArgsConstructor
@AllArgsConstructor
public class YearRewindSnapshot {

    @Id
    @Column(name = "steam_id", nullable = false, length = 32)
    private String steamId;

    @Id
    @Column(name = "year_label", nullable = false)
    private int year;

    @Column(name = "rounds", nullable = false)
    private long rounds;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "computed_at", nullable = false)
    private OffsetDateTime computedAt;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Pk implements Serializable {
        private String steamId;
        private int year;
    }
}
