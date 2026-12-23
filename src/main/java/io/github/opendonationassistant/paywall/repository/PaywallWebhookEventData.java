package io.github.opendonationassistant.paywall.repository;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import java.time.Instant;

@MappedEntity("paywall_webhook_events")
public record PaywallWebhookEventData(
  @Id String webhookId,
  String tokenId,
  Instant receivedAt
) {}
