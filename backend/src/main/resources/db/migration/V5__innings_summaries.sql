-- G2: one summary with three highlights per innings, written once when the innings ends.
-- Highlights are computed from the balls; only the summary sentence may come from the LLM.
CREATE TABLE innings_summaries (
    match_id    text        NOT NULL REFERENCES matches (id),
    edition     integer     NOT NULL,
    innings     smallint    NOT NULL CHECK (innings IN (1, 2)),
    ball_seq    bigint      NOT NULL,
    summary     text        NOT NULL,
    highlights  jsonb       NOT NULL,
    source      text        NOT NULL,
    created_at  timestamptz NOT NULL,
    PRIMARY KEY (match_id, edition, innings)
);
