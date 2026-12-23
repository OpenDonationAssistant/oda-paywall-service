INSERT INTO paywall_settings (
  id,
  token_id,
  recipient_id,
  enabled,
  deleted,
  trigger_alerts,
  trigger_reel,
  trigger_donaton,
  add_to_goal,
  count_in_top,
  created_at
)
SELECT
  md5(random()::text || clock_timestamp()::text),
  r.id,
  r.recipient_id,
  r.enabled,
  FALSE,
  FALSE,
  FALSE,
  TRUE,
  FALSE,
  FALSE,
  NOW()
FROM paywall_recipients r
WHERE
  NOT EXISTS (
    SELECT 1
    FROM paywall_settings s
    WHERE s.token_id = r.id
  );

DROP TABLE paywall_recipients;
