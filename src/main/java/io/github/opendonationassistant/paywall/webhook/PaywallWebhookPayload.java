package io.github.opendonationassistant.paywall.webhook;

import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;

@Serdeable
public record PaywallWebhookPayload(@Nullable EventObject object) {
  @Serdeable
  public record EventObject(
    @Nullable String id,
    @Nullable String created_at,
    @Nullable Price price,
    @Nullable Price price_extra,
    @Nullable String consumer_email,
    @Nullable String consumerEmail,
    @Nullable String email,
    @Nullable String telegram_username,
    @Nullable String telegramUsername,
    @Nullable String username,
    @Nullable String consumer_telegram_id,
    @Nullable String consumerTelegramId,
    @Nullable Consumer consumer
  ) {}

  @Serdeable
  public record Price(@Nullable Object amount, @Nullable Object currency) {}

  @Serdeable
  public record Consumer(
    @Nullable String consumer_email,
    @Nullable String consumerEmail,
    @Nullable String email,
    @Nullable String telegram_username,
    @Nullable String telegramUsername,
    @Nullable String username,
    @Nullable String consumer_telegram_id,
    @Nullable String consumerTelegramId
  ) {}
}
