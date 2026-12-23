package io.github.opendonationassistant.paywall.repository;

import io.micronaut.data.exceptions.EntityExistsException;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;

@Singleton
public class PaywallWebhookEventsRepository {

  private static final Duration RETENTION = Duration.ofDays(30);

  private final PaywallWebhookEventDataRepository repository;

  public PaywallWebhookEventsRepository(
    PaywallWebhookEventDataRepository repository
  ) {
    this.repository = repository;
  }

  public boolean contains(String tokenId, String webhookId) {
    return repository.existsById(eventKey(tokenId, webhookId));
  }

  public boolean markIfNew(String tokenId, String webhookId) {
    repository.deleteByReceivedAtBefore(Instant.now().minus(RETENTION));
    try {
      repository.save(
        new PaywallWebhookEventData(
          eventKey(tokenId, webhookId),
          tokenId,
          Instant.now()
        )
      );
      return true;
    } catch (EntityExistsException e) {
      return false;
    }
  }

  static String eventKey(String tokenId, String webhookId) {
    try {
      var digest = MessageDigest.getInstance("SHA-256").digest(
        (tokenId + "\u0000" + webhookId).getBytes(StandardCharsets.UTF_8)
      );
      var hex = new StringBuilder(digest.length * 2);
      for (var b : digest) {
        hex.append(Character.forDigit((b >> 4) & 0xF, 16));
        hex.append(Character.forDigit(b & 0xF, 16));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
