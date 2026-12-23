DELETE FROM paywall_webhook_events
WHERE length(webhook_id) <> 64;
