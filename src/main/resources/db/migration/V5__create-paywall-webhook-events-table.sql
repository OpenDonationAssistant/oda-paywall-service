CREATE TABLE paywall_webhook_events (
  webhook_id VARCHAR(255) PRIMARY KEY,
  token_id VARCHAR(255) NOT NULL,
  received_at TIMESTAMP WITH TIME ZONE NOT NULL
);
