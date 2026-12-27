-- Fan chat. Kept for the latest 3 editions, like balls (pruned when a new edition starts).
CREATE TABLE chat_messages (
  id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  match_id   text NOT NULL REFERENCES matches (id),
  edition    int NOT NULL,
  user_id    bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  text       text NOT NULL CHECK (char_length(text) BETWEEN 1 AND 280),
  created_at timestamptz NOT NULL
);

CREATE INDEX chat_messages_recent_idx ON chat_messages (match_id, id DESC);
CREATE INDEX chat_messages_edition_idx ON chat_messages (match_id, edition);
