CREATE TABLE IF NOT EXISTS comskip_runs (
    recording_id integer PRIMARY KEY,
    trigger text NOT NULL DEFAULT 'manual',
    status text NOT NULL DEFAULT 'queued',
    requested_by text NOT NULL DEFAULT '',
    queued_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    finished_at timestamptz,
    detail jsonb NOT NULL DEFAULT '{}'::jsonb,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS comskip_runs_updated_at_idx ON comskip_runs (updated_at DESC);
