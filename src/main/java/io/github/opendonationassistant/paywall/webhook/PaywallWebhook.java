package io.github.opendonationassistant.paywall.webhook;

import io.github.opendonationassistant.commons.Amount;
import io.github.opendonationassistant.commons.logging.ODALogger;
import io.github.opendonationassistant.events.history.AddHistoryItemCommand;
import io.github.opendonationassistant.paywall.repository.PaywallAccountData;
import io.github.opendonationassistant.paywall.repository.PaywallAccountRepository;
import io.github.opendonationassistant.paywall.repository.PaywallWebhookEventsRepository;
import io.github.opendonationassistant.rabbit.RabbitClient;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Header;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@Controller
public class PaywallWebhook {

  private static final String SYSTEM = "paywall";
  private static final String WEBHOOK_EVENT_HEADER = "Webhook-Event";
  private static final String WEBHOOK_ID_HEADER = "Webhook-Id";
  private static final String WEBHOOK_SIGNATURE_HEADER = "Webhook-Signature";

  private final ODALogger log = new ODALogger(this);
  private final RabbitClient commandsClient;
  private final PaywallAccountRepository accounts;
  private final PaywallWebhookEventsRepository webhookEvents;
  private final ObjectMapper objectMapper;

  @Inject
  public PaywallWebhook(
    @Named("commands") RabbitClient commandsClient,
    PaywallAccountRepository accounts,
    PaywallWebhookEventsRepository webhookEvents,
    ObjectMapper objectMapper
  ) {
    this.commandsClient = commandsClient;
    this.accounts = accounts;
    this.webhookEvents = webhookEvents;
    this.objectMapper = objectMapper;
  }

  @Post("/paywall/webhook/{id}")
  @Consumes(MediaType.APPLICATION_JSON)
  @Secured(SecurityRule.IS_ANONYMOUS)
  @ExecuteOn(TaskExecutors.BLOCKING)
  public HttpResponse<String> handleJsonWebhook(
    @PathVariable String id,
    @Body byte[] body,
    @Header(name = WEBHOOK_EVENT_HEADER) @Nullable String event,
    @Header(name = WEBHOOK_ID_HEADER) @Nullable String webhookId,
    @Header(name = WEBHOOK_SIGNATURE_HEADER) @Nullable String signature
  ) {
    if (event == null || event.isBlank()) {
      return HttpResponse.badRequest("missing Webhook-Event");
    }
    if (webhookId == null || webhookId.isBlank()) {
      return HttpResponse.badRequest("missing Webhook-Id");
    }
    var stored = accounts.findByTokenId(id);
    if (stored.isEmpty()) {
      log.info(
        "Unknown webhook, skipping event",
        Map.of("id", mask(id), "event", event)
      );
      return HttpResponse.ok("OK");
    }
    var paywall = stored.get();
    if (isSwitchedOff(paywall.data())) {
      log.info(
        "Paywall integration is switched off, skipping event",
        Map.of(
          "id",
          mask(id),
          "recipientId",
          paywall.data().recipientId(),
          "event",
          event
        )
      );
      return HttpResponse.ok("OK");
    }
    if (!paywall.checkSignature(event, webhookId, body, signature)) {
      log.warn(
        "Rejected paywall webhook",
        Map.of("id", mask(id), "event", event)
      );
      return HttpResponse.unauthorized();
    }
    if (webhookEvents.contains(paywall.data().tokenId(), webhookId)) {
      log.info(
        "Duplicate paywall webhook, skipping event",
        Map.of("id", mask(id), "event", event)
      );
      return HttpResponse.ok("OK");
    }
    final PaywallWebhookPayload payload;
    try {
      payload = objectMapper.readValue(body, PaywallWebhookPayload.class);
    } catch (IOException | RuntimeException e) {
      log.warn(
        "Unparsable paywall webhook",
        Map.of("id", mask(id), "event", event)
      );
      return HttpResponse.badRequest("invalid payload");
    }
    if (payload == null) {
      return HttpResponse.badRequest("invalid payload");
    }
    var object = payload.object();
    if (object == null) {
      return HttpResponse.badRequest("missing object");
    }
    final NormalizedEvent normalized;
    try {
      normalized = normalizeNewEvent(event, object);
    } catch (IllegalArgumentException e) {
      log.warn(
        "Invalid paywall webhook payload",
        Map.of(
          "id",
          mask(id),
          "event",
          event,
          "reason",
          String.valueOf(e.getMessage())
        )
      );
      return HttpResponse.badRequest("invalid payload");
    }
    if (normalized == null) {
      log.info(
        "Ignoring unhandled paywall event",
        Map.of("id", mask(id), "event", event)
      );
      return HttpResponse.ok("OK");
    }
    log.info(
      "Received Paywall webhook",
      Map.of(
        "id",
        mask(id),
        "event",
        event,
        "paymentId",
        String.valueOf(normalized.paymentId())
      )
    );
    sendCommand(paywall.data(), normalized);
    if (!webhookEvents.markIfNew(paywall.data().tokenId(), webhookId)) {
      log.info(
        "Concurrent duplicate paywall webhook delivery",
        Map.of("id", mask(id), "event", event)
      );
    }
    return HttpResponse.ok("OK");
  }

  private boolean isSwitchedOff(PaywallAccountData stored) {
    return stored.deleted() || !stored.enabled();
  }

  private void sendCommand(PaywallAccountData stored, NormalizedEvent event) {
    var money = event.money();
    commandsClient.sendCommand(
      new AddHistoryItemCommand(
        event.paymentId(),
        event.nickname(),
        stored.recipientId(),
        event.amount(),
        event.message(),
        event.timestamp(),
        SYSTEM,
        event.externalId(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        null,
        null,
        event.historyType(),
        null,
        null,
        null,
        money && stored.triggerAlerts(),
        money && stored.triggerReel(),
        money && stored.triggerDonaton(),
        money && stored.addToGoal(),
        money && stored.countInTop()
      )
    );
  }

  private @Nullable NormalizedEvent normalizeNewEvent(
    String eventType,
    PaywallWebhookPayload.EventObject object
  ) {
    var mapping = mappingFor(eventType);
    if (mapping == null) {
      return null;
    }
    var rawId = object.id();
    if (rawId == null || rawId.isBlank()) {
      throw new IllegalArgumentException("object id is missing");
    }
    var objectId = rawId.trim();
    var originId = mapping.money()
      ? objectId
      : mapping.historyType() + ":" + objectId;
    return new NormalizedEvent(
      originId,
      objectId,
      resolveNickname(object),
      mapping.message(),
      parseObjectAmount(object),
      mapping.historyType(),
      parseTimestamp(object.created_at()),
      mapping.money()
    );
  }

  private static @Nullable EventMapping mappingFor(String eventType) {
    return switch (eventType) {
      case "payment.first_succeeded" -> new EventMapping(
        "payment",
        "Subscription started",
        true
      );
      case "payment.recurring_succeeded" -> new EventMapping(
        "payment",
        "Subscription renewed",
        true
      );
      case "payment.product_succeeded" -> new EventMapping(
        "payment",
        "Purchase succeeded",
        true
      );
      case "payment.trial_succeeded" -> new EventMapping(
        "trial",
        "Trial started",
        false
      );
      case "payment.refunded" -> new EventMapping("refund", "Refund", false);
      case "payment.chargeback" -> new EventMapping(
        "chargeback",
        "Chargeback",
        false
      );
      case "payment.recurring_failed" -> new EventMapping(
        "recurring_failed",
        "Subscription renewal failed",
        false
      );
      case "subscription.cancelled" -> new EventMapping(
        "cancel",
        "Subscription cancelled",
        false
      );
      case "subscription.access_lost" -> new EventMapping(
        "access_lost",
        "Subscription access lost",
        false
      );
      case "subscription.trial_extended" -> new EventMapping(
        "trial_extended",
        "Trial extended",
        false
      );
      default -> null;
    };
  }

  private static Amount parseObjectAmount(
    PaywallWebhookPayload.EventObject object
  ) {
    var price = object.price();
    var minor = 0L;
    var currency = "RUB";
    if (price != null) {
      var parsed = parseMoney(price);
      minor = parsed.minor();
      currency = parsed.currency();
    }
    var extra = object.price_extra();
    if (extra != null) {
      var parsed = parseMoney(extra);
      if (parsed.currency().equalsIgnoreCase(currency)) {
        minor += parsed.minor();
      }
    }
    return amountFromMinor(minor, currency);
  }

  private static Money parseMoney(PaywallWebhookPayload.Price price) {
    var amount = price.amount();
    if (amount == null) {
      throw new IllegalArgumentException("price amount is missing");
    }
    final long minor;
    if (amount instanceof Number number) {
      minor = number.longValue();
    } else if (amount instanceof String value) {
      try {
        minor = Long.parseLong(value.trim());
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException("price amount is not an integer");
      }
    } else {
      throw new IllegalArgumentException("price amount is not a number");
    }
    var currency = "RUB";
    var currencyValue = price.currency();
    if (currencyValue != null) {
      if (!(currencyValue instanceof String value)) {
        throw new IllegalArgumentException("price currency is not a string");
      }
      var trimmed = value.trim();
      if (!trimmed.isEmpty()) {
        currency = trimmed.toUpperCase(Locale.ROOT);
      }
    }
    return new Money(minor, currency);
  }

  private static Amount amountFromMinor(long minor, String currency) {
    return new Amount(
      (int) Math.floorDiv(minor, 100L),
      (int) Math.floorMod(minor, 100L),
      currency
    );
  }

  private static Instant parseTimestamp(@Nullable String value) {
    if (value == null || value.isBlank()) {
      return Instant.now();
    }
    try {
      return OffsetDateTime.parse(value.trim()).toInstant();
    } catch (DateTimeParseException e) {
      return Instant.now();
    }
  }

  private static String resolveNickname(
    PaywallWebhookPayload.EventObject object
  ) {
    var nickname = nicknameFrom(
      object.telegram_username(),
      object.telegramUsername(),
      object.username(),
      object.consumer_email(),
      object.consumerEmail(),
      object.email(),
      object.consumer_telegram_id(),
      object.consumerTelegramId()
    );
    if (nickname != null) {
      return nickname;
    }
    var consumer = object.consumer();
    if (consumer != null) {
      nickname = nicknameFrom(
        consumer.telegram_username(),
        consumer.telegramUsername(),
        consumer.username(),
        consumer.consumer_email(),
        consumer.consumerEmail(),
        consumer.email(),
        consumer.consumer_telegram_id(),
        consumer.consumerTelegramId()
      );
      if (nickname != null) {
        return nickname;
      }
    }
    return "paywall-user";
  }

  private static @Nullable String nicknameFrom(@Nullable String... values) {
    for (var value : values) {
      if (value != null && !value.isBlank()) {
        return value.trim();
      }
    }
    return null;
  }

  private static String mask(String id) {
    return id.length() <= 6 ? "…" : id.substring(0, 6) + "…";
  }

  private record NormalizedEvent(
    @Nullable String paymentId,
    @Nullable String externalId,
    String nickname,
    String message,
    Amount amount,
    String historyType,
    Instant timestamp,
    boolean money
  ) {}

  private record EventMapping(
    String historyType,
    String message,
    boolean money
  ) {}

  private record Money(long minor, String currency) {}
}
