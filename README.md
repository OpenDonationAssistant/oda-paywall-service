---

## Paywall webhook

A streamer connects the paywall integration by creating a `Paywall` token in `oda-recipient-service` (the console
wizard does this). The token id is the webhook id: when `oda-recipient-service` publishes `TokenSettingsChanged` for a
`Paywall` token, this service stores its settings row (`paywall_settings`), which registers
`https://<api>/paywall/webhook/<tokenId>` as a webhook for that recipient; no separate registration call exists. The
streamer configures that URL in the Paywall platform's **New webhooks** tab and stores the address's signing secret as
the token value. Deleting the `Paywall` token in `oda-recipient-service` removes its settings row, so later deliveries
answer `200 OK` without creating anything. The signing secret is not stored by this service at all: it lives in
`oda-recipient-service` as the value of the `Paywall` token and is resolved over `TokenRPC`.

The Paywall platform's new webhooks deliver

```
POST /paywall/webhook/{webhookId}
Webhook-Event: payment.first_succeeded
Webhook-Id: <event id>
Webhook-Signature: sha256=<hex>
Content-Type: application/json

{"object": {...}}
```

`Webhook-Signature` is `sha256=` followed by the hex HMAC-SHA256 of `Webhook-Event` + `Webhook-Id` + the raw request
body, keyed with the address's secret (copied from the Paywall address modal). `PaywallAccount` verifies the signature
and resolves the secret from the value of the `Paywall` token in `oda-recipient-service` over the existing token RPC
(`TokenRPC`, looked up on every delivery without caching); this service keeps no secret column (migration `V8` drops the earlier
`webhook_secret` column). The console keeps the secret in the `Paywall` token value (the access-token field), not in
the broadcast token settings map, so it never reaches `TokenSettingsChanged` consumers or their logs. The webhook is
anonymous; new-format deliveries without a valid signature (or with no configured secret) are answered `401` and are
not processed. The raw body is verified byte for byte before parsing.

The handler deduplicates verified events by `Webhook-Id` per token in `paywall_webhook_events` (`V5`, indexed by
`V6`; the key is a SHA-256 of `token_id` and `Webhook-Id` so it is unambiguous and fixed length); a repeated delivery
is answered `200 OK` and ignored, and rows older than 30 days are pruned. Events of categories the integration does
not use (`project.*`, `plan.*`, `promotion.*`, `promo_code.*`, `user.*`, `chat.*`, `post.*`) are verified,
acknowledged with `200 OK` and ignored when their body carries an `object`; a malformed body or missing `object`
answers `400`. Test events (`"test": true` at the root) are processed like real ones.

Each handled event becomes an `AddHistoryItemCommand` on the `commands` exchange:

| `Webhook-Event` | history `type` | money event |
|---|---|---|
| `payment.first_succeeded` | `payment` | yes |
| `payment.recurring_succeeded` | `payment` | yes |
| `payment.product_succeeded` | `payment` | yes |
| `payment.trial_succeeded` | `trial` | no |
| `payment.refunded` | `refund` | no |
| `payment.chargeback` | `chargeback` | no |
| `payment.recurring_failed` | `recurring_failed` | no |
| `subscription.cancelled` | `cancel` | no |
| `subscription.access_lost` | `access_lost` | no |
| `subscription.trial_extended` | `trial_extended` | no |

| Aspect | Value |
|---|---|
| `system` | `paywall` |
| `originId` (history dedupe key) | money events: `object.id`; other handled events: `<history type>:<object.id>`, so a refund or a later subscription lifecycle event does not collide with the original payment/subscription row |
| amount | `object.price.amount` in minor units (`object.price_extra.amount` is added when the currencies match), currency from `object.price.currency` (default `RUB`) |
| nickname | `consumer_email`/`email`, `consumer_telegram_id`, `telegram_username`/`username` on the object (or nested `consumer`), else `paywall-user` |
| message | `Subscription started`/`renewed`, `Purchase succeeded`, `Trial started`, `Refund`, `Chargeback`, `Subscription renewal failed`, `Subscription cancelled`, `Subscription access lost`, `Trial extended` |
| timestamp | `object.created_at`, falling back to the receipt time |

`payment` is the history type the rest of the platform keys on (the console's alert templates,
`oda-automation-service`'s donation trigger, `oda-indexes-service`, `oda-streamelements-service`). The
`triggerAlert`, `triggerReel`, `triggerDonaton`, `addToGoal` and `addToTop` flags of the command come from the token
settings described below and are only applied to money events; lifecycle events set all five to `false`. A webhook of
an unknown, disabled or deleted webhook id is acknowledged with `200 OK` and ignored, so the platform stops retrying.

The old flat payloads (`type`, `paymentId`, `planPrice`, … as JSON or form-encoded) are no longer accepted: a JSON
delivery without the `Webhook-Event` header (or with no `object`) answers `400`, and a form-encoded delivery is not
supported by the endpoint. A handled event whose `object` has no `id` is also rejected with `400` instead of being
stored as a synthetic payment.

## Token settings

The streamer configures the integration in the console, which stores the flags in the `settings` map of the `Paywall`
token in `oda-recipient-service`. That service publishes `TokenSettingsChanged` on the `recipient` exchange with the
routing key `event.TokenSettingsChanged` (including `TOKEN_DELETED` when the token is deleted); this service binds the
queue `paywall.events` to it, ignores tokens of other systems, and stores one row per token in `paywall_settings`
(unique index on `token_id`).

| Token setting | `AddHistoryItemCommand` flag / storage |
|---|---|
| `triggerAlerts` | `triggerAlert` |
| `triggerReel` | `triggerReel` |
| `triggerDonaton` | `triggerDonaton` |
| `addToGoal` | `addToGoal` |
| `countInTop` | `addToTop` |
| token value | webhook signing secret, stored only in `oda-recipient-service` and resolved over `TokenRPC` (not stored in this service, not part of `TokenSettingsChanged`) |

An absent key or a non-boolean value means `false`, except `triggerDonaton`, whose default is `true` to preserve the
behaviour the integration had before the settings existed. The flags are not merged with the stored row: every event
carries the whole settings map and replaces it. `TokenSettingsChanged` is null-safe for a missing `settings` map.

The token id is also the webhook id: a token event alone makes `POST /paywall/webhook/<tokenId>` resolve as soon as
the console creates the token, so the webhook is created automatically and no separate registration call is needed.
`Paywall` tokens that existed before this service consumed `TokenSettingsChanged` have no row yet; saving their
settings or token value once emits the event and creates it. A disabled token switches the row's `enabled` off;
deleting the token removes the row. A delivery that arrives for an unknown, disabled or deleted token id answers
`200 OK` and publishes nothing, so the platform stops retrying.
