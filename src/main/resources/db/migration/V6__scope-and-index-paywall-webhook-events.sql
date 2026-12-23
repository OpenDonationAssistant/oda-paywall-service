UPDATE paywall_webhook_events
SET webhook_id = token_id || ':' || webhook_id;

CREATE INDEX paywall_webhook_events_received_at_idx
  ON paywall_webhook_events (received_at);
