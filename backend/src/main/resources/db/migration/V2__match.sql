-- The match row is the lock row: every ball tx bumps last_seq with a fencing check
-- (UPDATE ... WHERE last_seq = ?), and prediction tx read it FOR SHARE.
CREATE TABLE matches (
    id              text   PRIMARY KEY,
    title           text   NOT NULL,
    current_edition int    NOT NULL DEFAULT 0,
    last_seq        bigint NOT NULL DEFAULT 0
);

INSERT INTO matches (id, title) VALUES ('demo', 'Krikbuzz Demo Series');

-- One row per loop of the demo match. Squads are random per edition and stored as JSON.
CREATE TABLE editions (
    match_id      text        NOT NULL REFERENCES matches (id),
    edition       int         NOT NULL,
    home          jsonb       NOT NULL,
    away          jsonb       NOT NULL,
    batting_first text        NOT NULL CHECK (batting_first IN ('home', 'away')),
    started_at    timestamptz NOT NULL,
    finished_at   timestamptz,
    result        text,
    PRIMARY KEY (match_id, edition)
);

-- seq is one increasing integer per match that never resets. PK(match_id, seq) is the final
-- guard against two writers. payload is the exact WebSocket ball message (without ts).
CREATE TABLE balls (
    match_id          text        NOT NULL REFERENCES matches (id),
    seq               bigint      NOT NULL,
    edition           int         NOT NULL,
    innings           smallint    NOT NULL CHECK (innings IN (1, 2)),
    over_no           smallint    NOT NULL CHECK (over_no BETWEEN 1 AND 20),
    ball_in_over      smallint    NOT NULL CHECK (ball_in_over BETWEEN 0 AND 6),
    is_legal          boolean     NOT NULL,
    batter            text        NOT NULL,
    non_striker       text        NOT NULL,
    bowler            text        NOT NULL,
    runs_bat          smallint    NOT NULL,
    extra_type        text        CHECK (extra_type IN ('wide', 'noball', 'bye', 'legbye')),
    extra_runs        smallint    NOT NULL DEFAULT 0,
    wicket_kind       text        CHECK (wicket_kind IN ('bowled', 'caught', 'lbw', 'runout', 'stumped')),
    player_out        text,
    fielder           text,
    free_hit          boolean     NOT NULL DEFAULT false,
    created_at        timestamptz NOT NULL,
    payload           text        NOT NULL,
    commentary        text,
    commentary_source text,
    PRIMARY KEY (match_id, seq)
);

CREATE INDEX balls_edition_idx ON balls (match_id, edition, innings, over_no);

-- An over row is inserted in the same tx as the over's first delivery: that is the
-- prediction lock. runs is set when the over completes (or the innings ends mid-over).
CREATE TABLE overs (
    match_id  text     NOT NULL REFERENCES matches (id),
    edition   int      NOT NULL,
    innings   smallint NOT NULL,
    over_no   smallint NOT NULL,
    first_seq bigint   NOT NULL,
    runs      int,
    status    text     NOT NULL CHECK (status IN ('started', 'complete')),
    PRIMARY KEY (match_id, edition, innings, over_no)
);
