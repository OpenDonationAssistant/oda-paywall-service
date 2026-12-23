package io.github.opendonationassistant.paywall.handlers;

import io.github.opendonationassistant.commons.logging.ODALogger;
import io.github.opendonationassistant.events.AbstractMessageHandler;
import io.github.opendonationassistant.events.token.TokenSettingsChanged;
import io.github.opendonationassistant.events.token.TokenSettingsChanged.Event;
import io.github.opendonationassistant.paywall.repository.PaywallAccountData;
import io.github.opendonationassistant.paywall.repository.PaywallAccountDataRepository;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.validation.Validated;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Singleton
@Validated
public class TokenSettingsChangedHandler
  extends AbstractMessageHandler<TokenSettingsChanged> {

  static final String SYSTEM = "Paywall";

  private final ODALogger log = new ODALogger(this);
  private final PaywallAccountDataRepository settings;

  @Inject
  public TokenSettingsChangedHandler(
    ObjectMapper mapper,
    PaywallAccountDataRepository settings
  ) {
    super(mapper);
    this.settings = settings;
  }

  @Override
  public void handle(@Valid TokenSettingsChanged message) {
    if (!SYSTEM.equals(message.system())) {
      return;
    }
    var existing = settings.findByTokenId(message.id());
    if (
      existing.isPresent() &&
      !existing.get().recipientId().equals(message.recipientId())
    ) {
      log.warn(
        "Ignoring settings of a webhook id owned by another recipient",
        Map.of("id", message.id(), "recipientId", message.recipientId())
      );
      return;
    }
    if (message.deleted() || message.event() == Event.TOKEN_DELETED) {
      if (existing.isPresent()) {
        settings.delete(existing.get());
      }
      log.info(
        "Deleted paywall token settings",
        Map.of("recipientId", message.recipientId())
      );
      return;
    }
    var values = message.settings() == null ? Map.<String, Object>of() : message.settings();
    var enabled = message.enabled();
    var updated = new PaywallAccountData(
      existing
        .map(PaywallAccountData::id)
        .orElseGet(TokenSettingsChangedHandler::newId),
      message.id(),
      message.recipientId(),
      enabled,
      false,
      booleanSetting(values, "triggerAlerts", false),
      booleanSetting(values, "triggerReel", false),
      booleanSetting(values, "triggerDonaton", true),
      booleanSetting(values, "addToGoal", false),
      booleanSetting(values, "countInTop", false),
      existing.map(PaywallAccountData::createdAt).orElseGet(Instant::now)
    );
    if (existing.isPresent()) {
      settings.update(updated);
    } else {
      settings.upsertSettings(
        updated.id(),
        updated.tokenId(),
        updated.recipientId(),
        updated.enabled(),
        updated.deleted(),
        updated.triggerAlerts(),
        updated.triggerReel(),
        updated.triggerDonaton(),
        updated.addToGoal(),
        updated.countInTop(),
        updated.createdAt()
      );
    }
    log.info(
      "Stored paywall token settings",
      Map.of("recipientId", message.recipientId(), "enabled", enabled)
    );
  }

  private static String newId() {
    return UUID.randomUUID().toString();
  }

  private static boolean booleanSetting(
    Map<String, Object> settings,
    String key,
    boolean fallback
  ) {
    return settings.get(key) instanceof Boolean value ? value : fallback;
  }
}
