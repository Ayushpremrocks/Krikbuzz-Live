-- Browser push subscriptions for wicket alerts. An endpoint belongs to one browser; a user
-- keeps at most a few (oldest dropped). Gone endpoints (404/410 from the push service) are deleted.
CREATE TABLE push_subscriptions (
  id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id    bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  endpoint   text NOT NULL UNIQUE CHECK (char_length(endpoint) <= 1024),
  p256dh     text NOT NULL,
  auth       text NOT NULL,
  created_at timestamptz NOT NULL
);

CREATE INDEX push_subscriptions_user_idx ON push_subscriptions (user_id, created_at DESC);
