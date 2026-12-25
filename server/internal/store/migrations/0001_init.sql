CREATE TABLE IF NOT EXISTS profiles (
    sub text PRIMARY KEY,
    display_name text NOT NULL DEFAULT '',
    username text NOT NULL DEFAULT '',
    email text NOT NULL DEFAULT '',
    group_names jsonb NOT NULL DEFAULT '[]'::jsonb,
    is_admin boolean NOT NULL DEFAULT false,
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS channel_prefs (
    sub text NOT NULL REFERENCES profiles(sub) ON DELETE CASCADE,
    channel_id integer NOT NULL,
    favorite boolean NOT NULL DEFAULT false,
    hidden boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (sub, channel_id)
);

CREATE TABLE IF NOT EXISTS watch_progress (
    sub text NOT NULL REFERENCES profiles(sub) ON DELETE CASCADE,
    recording_id integer NOT NULL,
    position_ms bigint NOT NULL DEFAULT 0,
    duration_ms bigint NOT NULL DEFAULT 0,
    completed boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (sub, recording_id)
);

CREATE TABLE IF NOT EXISTS recording_owners (
    recording_id integer PRIMARY KEY,
    owner_sub text NOT NULL REFERENCES profiles(sub),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS series_rule_owners (
    rule_key text PRIMARY KEY,
    owner_sub text NOT NULL REFERENCES profiles(sub),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS audit_log (
    id bigserial PRIMARY KEY,
    sub text NOT NULL,
    action text NOT NULL,
    resource text NOT NULL,
    resource_id text,
    detail jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS audit_log_created_at_idx ON audit_log (created_at DESC);
