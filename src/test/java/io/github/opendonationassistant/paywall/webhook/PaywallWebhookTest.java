package io.github.opendonationassistant.paywall.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.opendonationassistant.events.history.AddHistoryItemCommand;
import io.github.opendonationassistant.paywall.repository.PaywallAccount;
import io.github.opendonationassistant.paywall.repository.PaywallAccountData;
import io.github.opendonationassistant.paywall.repository.PaywallAccountRepository;
import io.github.opendonationassistant.paywall.repository.PaywallWebhookEventsRepository;
import io.github.opendonationassistant.rabbit.RabbitClient;
import io.github.opendonationassistant.rabbit.TokenRPC;
import io.github.opendonationassistant.rabbit.TokenRPC.TokenResponse;
import io.micronaut.http.HttpResponse;
import io.micronaut.serde.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class PaywallWebhookTest {

  private static final String WEBHOOK_ID = "webhook-1";
  private static final String WEBHOOK_EVENT_ID = "evt-1";
  private static final String SECRET = "webhook-secret";
  private static final String RECIPIENT_ID = "recipient-1";

  private final RabbitClient commands = mock(RabbitClient.class);
  private final PaywallAccountRepository accounts = mock(
    PaywallAccountRepository.class
  );
  private final PaywallWebhookEventsRepository webhookEvents = mock(
    PaywallWebhookEventsRepository.class
  );
  private final TokenRPC tokenRPC = mock(TokenRPC.class);
  private final ObjectMapper mapper = ObjectMapper.getDefault();
  private final PaywallWebhook webhook = new PaywallWebhook(
    commands,
    accounts,
    webhookEvents,
    mapper
  );

  @Test
  public void firstSucceededIsStoredAsAPayment() {
    givenStoredSettings();

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(200, response.getStatus().getCode());
    var command = sentCommand();
    assertEquals("payment", command.event());
    assertEquals("paywall", command.system());
    assertEquals(RECIPIENT_ID, command.recipientId());
    assertEquals("9C31AF7E02", command.paymentId());
    assertEquals("paywall-user", command.nickname());
    assertEquals(499, command.amount().getMajor());
    assertEquals(0, command.amount().getMinor());
    assertEquals("RUB", command.amount().getCurrency());
    assertEquals("Subscription started", command.message());
    assertEquals(Instant.parse("2026-06-26T11:30:00Z"), command.authorizationTimestamp());
    assertFalse(command.triggerAlert());
    assertFalse(command.triggerReel());
    assertTrue(command.triggerDonaton());
    assertFalse(command.addToGoal());
    assertFalse(command.addToTop());
  }

  @Test
  public void recurringSucceededIsStoredAsAPayment() {
    givenStoredSettings();

    deliver("payment.recurring_succeeded", paymentBody());

    var command = sentCommand();
    assertEquals("payment", command.event());
    assertEquals("Subscription renewed", command.message());
    assertTrue(command.triggerDonaton());
  }

  @Test
  public void productSucceededIsStoredAsAPayment() {
    givenStoredSettings();

    deliver(
      "payment.product_succeeded",
      paymentBody().replace("\"PLAIN\"", "\"PRODUCT\"")
    );

    var command = sentCommand();
    assertEquals("payment", command.event());
    assertEquals("Purchase succeeded", command.message());
  }

  @Test
  public void trialSucceededKeepsItsOwnType() {
    givenStoredSettings();

    deliver("payment.trial_succeeded", paymentBody());

    var command = sentCommand();
    assertEquals("trial", command.event());
    assertEquals("trial:9C31AF7E02", command.paymentId());
    assertEquals("Trial started", command.message());
    assertFalse(command.triggerDonaton());
  }

  @Test
  public void refundedKeepsItsOwnType() {
    givenStoredSettings();

    deliver("payment.refunded", paymentBody());

    var command = sentCommand();
    assertEquals("refund", command.event());
    assertEquals("refund:9C31AF7E02", command.paymentId());
  }

  @Test
  public void chargebackKeepsItsOwnType() {
    givenStoredSettings();

    deliver("payment.chargeback", paymentBody());

    var command = sentCommand();
    assertEquals("chargeback", command.event());
    assertEquals("chargeback:9C31AF7E02", command.paymentId());
  }

  @Test
  public void recurringFailedKeepsItsOwnType() {
    givenStoredSettings();

    deliver("payment.recurring_failed", paymentBody());

    var command = sentCommand();
    assertEquals("recurring_failed", command.event());
    assertFalse(command.triggerDonaton());
  }

  @Test
  public void cancelledSubscriptionKeepsTheCancelType() {
    givenStoredSettings();

    deliver("subscription.cancelled", subscriptionBody());

    var command = sentCommand();
    assertEquals("cancel", command.event());
    assertEquals("cancel:55EE21B4C7", command.paymentId());
    assertEquals("Subscription cancelled", command.message());
    assertFalse(command.triggerDonaton());
  }

  @Test
  public void accessLostIsStoredAsItsOwnType() {
    givenStoredSettings();

    deliver("subscription.access_lost", subscriptionBody());

    var command = sentCommand();
    assertEquals("access_lost", command.event());
    assertEquals("access_lost:55EE21B4C7", command.paymentId());
  }

  @Test
  public void trialExtendedIsStoredAsItsOwnType() {
    givenStoredSettings();

    deliver("subscription.trial_extended", subscriptionBody());

    var command = sentCommand();
    assertEquals("trial_extended", command.event());
    assertEquals("trial_extended:55EE21B4C7", command.paymentId());
  }

  @Test
  public void ignoresUnhandledEvents() {
    givenStoredSettings();

    var response = deliver("project.updated", paymentBody());

    assertEquals(200, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void storedSettingsDriveTheFlags() {
    givenStoredSettings(storedWithFlags(true, false, true, false, true));

    deliver("payment.first_succeeded", paymentBody());

    var command = sentCommand();
    assertTrue(command.triggerAlert());
    assertFalse(command.triggerReel());
    assertTrue(command.triggerDonaton());
    assertFalse(command.addToGoal());
    assertTrue(command.addToTop());
  }

  @Test
  public void lifecycleEventsNeverCreditMoneyFlags() {
    givenStoredSettings(storedWithFlags(true, true, true, true, true));

    deliver("payment.refunded", paymentBody());

    var command = sentCommand();
    assertFalse(command.triggerDonaton());
    assertFalse(command.triggerAlert());
    assertFalse(command.triggerReel());
    assertFalse(command.addToGoal());
    assertFalse(command.addToTop());
  }

  @Test
  public void priceExtraIsAddedToThePaymentAmount() {
    givenStoredSettings();
    var body = paymentBody().replace(
      "\"price_extra\": null",
      "\"price_extra\": {\"amount\": 15000, \"currency\": \"RUB\"}"
    );

    deliver("payment.first_succeeded", body);

    var command = sentCommand();
    assertEquals(649, command.amount().getMajor());
    assertEquals(0, command.amount().getMinor());
  }

  @Test
  public void nicknamePrefersTheEmailFromTheObject() {
    givenStoredSettings();
    var body = paymentBody().replace(
      "\"click_id\": null",
      "\"click_id\": null, \"email\": \"buyer@example.com\""
    );

    deliver("payment.first_succeeded", body);

    assertEquals("buyer@example.com", sentCommand().nickname());
  }

  @Test
  public void ignoresAnUnknownWebhook() {
    when(accounts.findByTokenId(WEBHOOK_ID)).thenReturn(Optional.empty());

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(200, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void ignoresWebhooksOfADisabledSettingsRow() {
    givenStoredSettings(storedDisabled());

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(200, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void ignoresWebhooksOfADeletedSettingsRow() {
    givenStoredSettings(storedDeleted());

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(200, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void rejectsAMissingSignature() {
    givenStoredSettings();

    var response = postJson("payment.first_succeeded", paymentBody(), null);

    assertEquals(401, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void rejectsASignatureComputedWithAnotherSecret() {
    givenStoredSettings();

    var body = paymentBody();
    var response = postJson(
      "payment.first_succeeded",
      body,
      sign("other-secret", "payment.first_succeeded", WEBHOOK_EVENT_ID, body)
    );

    assertEquals(401, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void rejectsATamperedBody() {
    givenStoredSettings();
    var body = paymentBody();
    var signature = sign(
      SECRET,
      "payment.first_succeeded",
      WEBHOOK_EVENT_ID,
      body
    );

    var response = postJson(
      "payment.first_succeeded",
      body.replace("\"amount\": 49900", "\"amount\": 1"),
      signature
    );

    assertEquals(401, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void rejectsWhenNoSecretIsStored() {
    givenMissingSecret();

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(401, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void rejectsAMissingWebhookId() {
    givenStoredSettings();
    var body = paymentBody();

    var response = webhook.handleJsonWebhook(
      WEBHOOK_ID,
      body.getBytes(StandardCharsets.UTF_8),
      "payment.first_succeeded",
      null,
      sign(SECRET, "payment.first_succeeded", WEBHOOK_EVENT_ID, body)
    );

    assertEquals(400, response.getStatus().getCode());
  }

  @Test
  public void rejectsUnparsableJson() {
    givenStoredSettings();
    var body = "not-json";

    var response = postJson(
      "payment.first_succeeded",
      body,
      sign(SECRET, "payment.first_succeeded", WEBHOOK_EVENT_ID, body)
    );

    assertEquals(400, response.getStatus().getCode());
  }

  @Test
  public void rejectsAMissingObject() {
    givenStoredSettings();
    var body = "{}";

    var response = postJson(
      "payment.first_succeeded",
      body,
      sign(SECRET, "payment.first_succeeded", WEBHOOK_EVENT_ID, body)
    );

    assertEquals(400, response.getStatus().getCode());
  }

  @Test
  public void rejectsAnEmptyObject() {
    givenStoredSettings();
    var body = "{\"object\": {}}";

    var response = postJson(
      "payment.first_succeeded",
      body,
      sign(SECRET, "payment.first_succeeded", WEBHOOK_EVENT_ID, body)
    );

    assertEquals(400, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void rejectsAnUnparsablePrice() {
    givenStoredSettings();
    var body = paymentBody().replace("\"amount\": 49900", "\"amount\": \"10.00\"");

    var response = postJson(
      "payment.first_succeeded",
      body,
      sign(SECRET, "payment.first_succeeded", WEBHOOK_EVENT_ID, body)
    );

    assertEquals(400, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void duplicateWebhookIdIsIgnored() {
    givenStoredSettings();
    when(webhookEvents.contains(WEBHOOK_ID, WEBHOOK_EVENT_ID)).thenReturn(true);

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(200, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void testEventsAreProcessedLikeRealOnes() {
    givenStoredSettings();
    var body = paymentBody().replaceFirst("\\{", "{\"test\":true,");

    var response = deliver("payment.first_succeeded", body);

    assertEquals(200, response.getStatus().getCode());
    assertEquals("payment", sentCommand().event());
  }

  @Test
  public void newEnvelopeWithoutEventHeaderIsRejected() {
    givenStoredSettings();

    var response = webhook.handleJsonWebhook(
      WEBHOOK_ID,
      paymentBody().getBytes(StandardCharsets.UTF_8),
      null,
      null,
      null
    );

    assertEquals(400, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void processedWebhookIdIsSaved() {
    givenStoredSettings();

    deliver("payment.first_succeeded", paymentBody());

    verify(webhookEvents).markIfNew(WEBHOOK_ID, WEBHOOK_EVENT_ID);
  }

  @Test
  public void newPayloadIsRejectedWhenSecretLookupFails() {
    givenStoredSettings();
    givenTokenUnavailable();

    var response = deliver("payment.first_succeeded", paymentBody());

    assertEquals(401, response.getStatus().getCode());
    verify(commands, never()).sendCommand(any());
  }

  @Test
  public void priceExtraWithAnotherCurrencyIsIgnored() {
    givenStoredSettings();
    var body = paymentBody().replace(
      "\"price_extra\": null",
      "\"price_extra\": {\"amount\": 15000, \"currency\": \"USD\"}"
    );

    deliver("payment.first_succeeded", body);

    assertEquals(499, sentCommand().amount().getMajor());
  }

  @Test
  public void nestedConsumerEmailIsUsedAsNickname() {
    givenStoredSettings();
    var body = paymentBody().replace(
      "\"price_extra\": null",
      "\"price_extra\": null, \"consumer\": {\"email\": \"nested@example.com\"}"
    );

    deliver("payment.first_succeeded", body);

    assertEquals("nested@example.com", sentCommand().nickname());
  }

  @Test
  public void publishFailureDoesNotMarkTheWebhookAsProcessed() {
    givenStoredSettings();
    doThrow(new RuntimeException("broker down"))
      .when(commands)
      .sendCommand(any());

    assertThrows(
      RuntimeException.class,
      () -> deliver("payment.first_succeeded", paymentBody())
    );

    verify(webhookEvents, never()).markIfNew(any(), any());
  }

  private HttpResponse<String> deliver(String event, String body) {
    return postJson(
      event,
      body,
      sign(SECRET, event, WEBHOOK_EVENT_ID, body)
    );
  }

  private HttpResponse<String> postJson(
    String event,
    String body,
    @Nullable String signature
  ) {
    return webhook.handleJsonWebhook(
      WEBHOOK_ID,
      body.getBytes(StandardCharsets.UTF_8),
      event,
      WEBHOOK_EVENT_ID,
      signature
    );
  }

  private static String sign(
    String secret,
    String event,
    String webhookId,
    String body
  ) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(
        new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")
      );
      mac.update(event.getBytes(StandardCharsets.UTF_8));
      mac.update(webhookId.getBytes(StandardCharsets.UTF_8));
      mac.update(body.getBytes(StandardCharsets.UTF_8));
      var digest = mac.doFinal();
      var hex = new StringBuilder();
      for (var b : digest) {
        hex.append(String.format("%02x", b));
      }
      return "sha256=" + hex;
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private void givenStoredSettings() {
    givenStoredSettings(storedWithFlags(false, false, true, false, false));
  }

  private void givenStoredSettings(PaywallAccountData data) {
    when(accounts.findByTokenId(WEBHOOK_ID)).thenReturn(
      Optional.of(new PaywallAccount(data, tokenRPC))
    );
    when(tokenRPC.token(any())).thenReturn(new TokenResponse(SECRET, ""));
  }

  private void givenMissingSecret() {
    when(accounts.findByTokenId(WEBHOOK_ID)).thenReturn(
      Optional.of(new PaywallAccount(storedWithoutSecret(), tokenRPC))
    );
    when(tokenRPC.token(any())).thenReturn(new TokenResponse("", ""));
  }

  private void givenTokenUnavailable() {
    when(tokenRPC.token(any())).thenThrow(new RuntimeException("rpc failed"));
  }

  private static PaywallAccountData storedWithFlags(
    boolean triggerAlerts,
    boolean triggerReel,
    boolean triggerDonaton,
    boolean addToGoal,
    boolean countInTop
  ) {
    return stored(
      true,
      false,
      triggerAlerts,
      triggerReel,
      triggerDonaton,
      addToGoal,
      countInTop
    );
  }

  private static PaywallAccountData storedWithoutSecret() {
    return stored(true, false, false, false, true, false, false);
  }

  private static PaywallAccountData storedDisabled() {
    return stored(
      false,
      false,
      true,
      true,
      true,
      true,
      true
    );
  }

  private static PaywallAccountData storedDeleted() {
    return stored(
      false,
      true,
      true,
      true,
      true,
      true,
      true
    );
  }

  private static PaywallAccountData stored(
    boolean enabled,
    boolean deleted,
    boolean triggerAlerts,
    boolean triggerReel,
    boolean triggerDonaton,
    boolean addToGoal,
    boolean countInTop
  ) {
    return new PaywallAccountData(
      "settings-1",
      WEBHOOK_ID,
      RECIPIENT_ID,
      enabled,
      deleted,
      triggerAlerts,
      triggerReel,
      triggerDonaton,
      addToGoal,
      countInTop,
      Instant.parse("2026-01-01T00:00:00Z")
    );
  }

  private AddHistoryItemCommand sentCommand() {
    var captor = ArgumentCaptor.forClass(AddHistoryItemCommand.class);
    verify(commands).sendCommand(captor.capture());
    return captor.getValue();
  }

  private static String paymentBody() {
    return """
      {
        "object": {
          "id": "9C31AF7E02",
          "consumer_id": 1384471905,
          "project_id": 1828032743,
          "plan_id": 1593222711,
          "product_id": null,
          "subscription_id": "55EE21B4C7",
          "type": "PLAIN",
          "status": "PAID",
          "price": {"amount": 49900, "currency": "RUB"},
          "is_trial": false,
          "is_recurrent": false,
          "created_at": "2026-06-26T11:30:00+00:00",
          "click_id": null,
          "promotion": null,
          "promo_code": null,
          "price_extra": null
        }
      }
      """;
  }

  private static String subscriptionBody() {
    return """
      {
        "object": {
          "id": "55EE21B4C7",
          "status": "ACTIVE",
          "type": "PLAIN",
          "is_trial": false,
          "consumer_id": 1384471905,
          "project_id": 1828032743,
          "plan_id": 1593222711,
          "promo_code_id": null,
          "promotion_id": null,
          "price": {"amount": 49900, "currency": "RUB"},
          "price_extra": null,
          "next_at": "2026-07-26T11:30:00+00:00",
          "cancelled_at": null,
          "activated_at": "2026-05-26T11:30:00+00:00",
          "created_at": "2026-05-26T11:30:00+00:00"
        }
      }
      """;
  }
}
