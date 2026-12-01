-- Persisted "Your Year in Steam5" payloads. Frozen Dec1→Dec1 windows are
-- materialized by YearRewindJob only; the public API reads this table and
-- never recomputes on request.
CREATE TABLE year_rewind_snapshots (
    steam_id    VARCHAR(32)  NOT NULL,
    year_label  INTEGER      NOT NULL,
    rounds      BIGINT       NOT NULL,
    payload     TEXT         NOT NULL,
    computed_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_year_rewind_snapshots PRIMARY KEY (steam_id, year_label)
);

CREATE INDEX ix_year_rewind_snapshots_year
    ON year_rewind_snapshots (year_label);
