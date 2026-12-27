-- Accounts. Emails are stored lower-cased so uniqueness is case-insensitive without citext.
CREATE TABLE users (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email         text        NOT NULL,
    password_hash text        NOT NULL,
    name          text        NOT NULL,
    role          text        NOT NULL DEFAULT 'fan',
    created_at    timestamptz NOT NULL,
    CONSTRAINT users_role_check CHECK (role IN ('fan', 'admin')),
    CONSTRAINT users_email_lowercase CHECK (email = lower(email))
);

CREATE UNIQUE INDEX users_email_key ON users (email);
