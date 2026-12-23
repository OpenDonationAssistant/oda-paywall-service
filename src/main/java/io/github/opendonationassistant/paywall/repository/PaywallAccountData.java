package io.github.opendonationassistant.paywall.repository;

import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import java.time.Instant;

@MappedEntity("paywall_settings")
public record PaywallAccountData(
  @Id String id,
  String tokenId,
  String recipientId,
  boolean enabled,
  boolean deleted,
  boolean triggerAlerts,
  boolean triggerReel,
  boolean triggerDonaton,
  boolean addToGoal,
  boolean countInTop,
  Instant createdAt
) {}
