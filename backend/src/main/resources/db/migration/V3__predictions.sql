-- Predictions: one per fan per over. The over locks when its `overs` row is inserted, in the
-- same transaction as its first delivery; prediction transactions read `matches` FOR SHARE,
-- so they serialise against that ball transaction.

-- Highest innings that has finished in an edition (0, 1 or 2). Overs of a finished innings that
-- never started can no longer be predicted (they would be void at once).
ALTER TABLE editions ADD COLUMN closed_innings smallint NOT NULL DEFAULT 0 CHECK (closed_innings BETWEEN 0 AND 2);

CREATE TABLE predictions (
  id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id     bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  match_id    text NOT NULL REFERENCES matches (id),
  edition     int NOT NULL CHECK (edition >= 1),
  innings     smallint NOT NULL CHECK (innings IN (1, 2)),
  over_no     smallint NOT NULL CHECK (over_no BETWEEN 1 AND 20),
  bucket      text NOT NULL CHECK (bucket IN ('0-5', '6-10', '11+')),
  status      text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'scored', 'void')),
  points      int NOT NULL DEFAULT 0 CHECK (points IN (0, 3, 10)),
  actual_runs int,
  created_at  timestamptz NOT NULL,
  scored_at   timestamptz,
  CONSTRAINT predictions_one_per_over UNIQUE (user_id, match_id, edition, innings, over_no)
);

-- Scoring and voiding touch only the pending rows of one over or innings.
CREATE INDEX predictions_pending_idx ON predictions (match_id, edition, innings, over_no) WHERE status = 'pending';
-- Leaderboard and "my predictions".
CREATE INDEX predictions_user_idx ON predictions (match_id, user_id, created_at DESC);
