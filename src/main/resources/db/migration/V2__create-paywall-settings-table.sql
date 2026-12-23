CREATE TABLE paywall_settings (
  id VARCHAR(255) PRIMARY KEY,
  token_id VARCHAR(255) NOT NULL,
  recipient_id VARCHAR(255) NOT NULL,
  enabled BOOLEAN NOT NULL DEFAULT FALSE,
  deleted BOOLEAN NOT NULL DEFAULT FALSE,
  trigger_alerts BOOLEAN NOT NULL DEFAULT FALSE,
  trigger_reel BOOLEAN NOT NULL DEFAULT FALSE,
  trigger_donaton BOOLEAN NOT NULL DEFAULT TRUE,
  add_to_goal BOOLEAN NOT NULL DEFAULT FALSE,
  count_in_top BOOLEAN NOT NULL DEFAULT FALSE,
  created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX paywall_settings_token_id_idx
  ON paywall_settings (token_id);
