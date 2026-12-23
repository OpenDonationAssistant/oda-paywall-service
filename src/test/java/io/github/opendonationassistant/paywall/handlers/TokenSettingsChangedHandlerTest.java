package io.github.opendonationassistant.paywall.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.opendonationassistant.events.token.TokenSettingsChanged;
import io.github.opendonationassistant.events.token.TokenSettingsChanged.Event;
import io.github.opendonationassistant.paywall.repository.PaywallAccountData;
import io.github.opendonationassistant.paywall.repository.PaywallAccountDataRepository;
import io.micronaut.serde.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class TokenSettingsChangedHandlerTest {

  private static final String TOKEN_ID = "token-1";
  private static final String RECIPIENT_ID = "recipient-1";

  private final PaywallAccountDataRepository settings = mock(
    PaywallAccountDataRepository.class
  );
  private final TokenSettingsChangedHandler handler =
    new TokenSettingsChangedHandler(mock(ObjectMapper.class), settings);

  @Test
  public void dispatchesTokenSettingsChangedMessages() {
    assertEquals("TokenSettingsChanged", handler.type());
  }

  @Test
  public void deserializesTheProducerPayload() throws Exception {
    givenNoStoredSettings();
    var realHandler = new TokenSettingsChangedHandler(
      ObjectMapper.getDefault(),
      settings
    );
    var payload = """
      {"id":"token-1","type":"paywall","recipientId":"recipient-1","system":"Paywall","enabled":true,"deleted":false,"settings":{"triggerAlerts":true,"triggerDonaton":false,"triggerReel":true,"addToGoal":false,"countInTop":true},"event":"TOKEN_UPDATED"}
      """;

    realHandler.handle(payload.getBytes(StandardCharsets.UTF_8));

    var saved = captured(SubCall.SAVE);
    assertEquals(TOKEN_ID, saved.tokenId());
    assertEquals(RECIPIENT_ID, saved.recipientId());
    assertTrue(saved.enabled());
    assertFalse(saved.deleted());
    assertTrue(saved.triggerAlerts());
    assertFalse(saved.triggerDonaton());
    assertTrue(saved.triggerReel());
    assertFalse(saved.addToGoal());
    assertTrue(saved.countInTop());
  }

  @Test
  public void ignoresTokensOfAnotherSystem() {
    givenNoStoredSettings();

    handler.handle(event("Tribute", true, false, flags()));

    verifyNoInteractions(settings);
  }

  @Test
  public void storesTheTokenFlagsOnCreation() {
    givenNoStoredSettings();

    handler.handle(event("Paywall", true, false, flags()));

    var saved = captured(SubCall.SAVE);
    assertNotNull(saved.id());
    assertEquals(TOKEN_ID, saved.tokenId());
    assertEquals(RECIPIENT_ID, saved.recipientId());
    assertTrue(saved.enabled());
    assertFalse(saved.deleted());
    assertTrue(saved.triggerAlerts());
    assertTrue(saved.triggerReel());
    assertTrue(saved.triggerDonaton());
    assertTrue(saved.addToGoal());
    assertTrue(saved.countInTop());
    verify(settings, never()).update(any());
  }

  @Test
  public void overwritesTheRowOfTheSameToken() {
    var existing = stored("existing-id");
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(Optional.of(existing));

    handler.handle(event("Paywall", true, false, Map.of("triggerReel", true)));

    var updated = captured(SubCall.UPDATE);
    assertEquals("existing-id", updated.id());
    assertEquals(existing.createdAt(), updated.createdAt());
    assertEquals(TOKEN_ID, updated.tokenId());
    assertTrue(updated.triggerReel());
    assertFalse(updated.triggerAlerts());
    assertFalse(updated.deleted());
    verify(settings, never()).save(any());
  }

  @Test
  public void deletedTokenDeletesTheStoredWebhook() {
    var existing = stored("existing-id");
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(Optional.of(existing));

    handler.handle(deletedEvent());

    verify(settings).delete(existing);
    verify(settings, never()).update(any());
    verify(settings, never()).save(any());
    verify(settings, never()).upsertSettings(
      any(),
      any(),
      any(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      any()
    );
  }

  @Test
  public void deletedTokenWithoutStoredWebhookDoesNothing() {
    givenNoStoredSettings();

    handler.handle(deletedEvent());

    verify(settings, never()).delete(any());
    verify(settings, never()).update(any());
    verify(settings, never()).save(any());
  }

  @Test
  public void ignoresTheDeletionOfAWebhookOwnedByAnotherRecipient() {
    var existing = stored("existing-id", "someone-else");
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(Optional.of(existing));

    handler.handle(deletedEvent());

    verify(settings, never()).delete(any());
    verify(settings, never()).update(any());
    verify(settings, never()).save(any());
  }

  @Test
  public void tokenDeletedEventDeletesTheStoredWebhook() {
    var existing = stored("existing-id");
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(Optional.of(existing));
    var message = new TokenSettingsChanged(
      TOKEN_ID,
      "paywall",
      RECIPIENT_ID,
      "Paywall",
      true,
      false,
      flags(),
      Event.TOKEN_DELETED
    );

    handler.handle(message);

    verify(settings).delete(existing);
  }

  @Test
  public void deletedFlagDeletesTheStoredWebhookWithoutADeletedEvent() {
    var existing = stored("existing-id");
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(Optional.of(existing));
    var message = new TokenSettingsChanged(
      TOKEN_ID,
      "paywall",
      RECIPIENT_ID,
      "Paywall",
      true,
      true,
      flags(),
      Event.SETTINGS_CHANGED
    );

    handler.handle(message);

    verify(settings).delete(existing);
    verify(settings, never()).update(any());
    verify(settings, never()).save(any());
  }

  @Test
  public void disabledTokenDisablesTheWebhook() {
    givenNoStoredSettings();

    handler.handle(event("Paywall", false, false, flags()));

    assertFalse(captured(SubCall.SAVE).enabled());
  }

  @Test
  public void tokenBecomesAWebhookIdOfTheRecipient() {
    givenNoStoredSettings();

    handler.handle(event("Paywall", true, false, flags()));

    var saved = captured(SubCall.SAVE);
    assertEquals(TOKEN_ID, saved.tokenId());
    assertEquals(RECIPIENT_ID, saved.recipientId());
  }

  @Test
  public void ignoresTheTokenOfAWebhookIdOwnedByAnotherRecipient() {
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(
      Optional.of(stored("existing-id", "someone-else"))
    );

    handler.handle(event("Paywall", true, false, flags()));

    verify(settings, never()).save(any());
    verify(settings, never()).update(any());
    verify(settings, never()).upsertSettings(
      any(),
      any(),
      any(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      anyBoolean(),
      any()
    );
  }

  @Test
  public void nullSettingsKeepTheDefaults() {
    givenNoStoredSettings();

    handler.handle(
      new TokenSettingsChanged(
        TOKEN_ID,
        "paywall",
        RECIPIENT_ID,
        "Paywall",
        true,
        false,
        null,
        Event.TOKEN_UPDATED
      )
    );

    var saved = captured(SubCall.SAVE);
    assertFalse(saved.triggerAlerts());
    assertTrue(saved.triggerDonaton());
  }

  @Test
  public void missingFlagsKeepTheDefaults() {
    givenNoStoredSettings();

    handler.handle(event("Paywall", true, false, Map.of()));

    var saved = captured(SubCall.SAVE);
    assertFalse(saved.triggerAlerts());
    assertFalse(saved.triggerReel());
    assertTrue(saved.triggerDonaton());
    assertFalse(saved.addToGoal());
    assertFalse(saved.countInTop());
  }

  @Test
  public void nonBooleanFlagsKeepTheDefaults() {
    givenNoStoredSettings();

    handler.handle(
      event(
        "Paywall",
        true,
        false,
        Map.of("triggerDonaton", "false", "triggerReel", 1, "countInTop", "")
      )
    );

    var saved = captured(SubCall.SAVE);
    assertTrue(saved.triggerDonaton());
    assertFalse(saved.triggerAlerts());
    assertFalse(saved.countInTop());
  }

  private void givenNoStoredSettings() {
    when(settings.findByTokenId(TOKEN_ID)).thenReturn(Optional.empty());
  }

  private PaywallAccountData captured(SubCall call) {
    if (call == SubCall.UPDATE) {
      var captor = ArgumentCaptor.forClass(PaywallAccountData.class);
      verify(settings).update(captor.capture());
      return captor.getValue();
    }
    var id = ArgumentCaptor.forClass(String.class);
    var tokenId = ArgumentCaptor.forClass(String.class);
    var recipientId = ArgumentCaptor.forClass(String.class);
    var enabled = ArgumentCaptor.forClass(Boolean.class);
    var deleted = ArgumentCaptor.forClass(Boolean.class);
    var triggerAlerts = ArgumentCaptor.forClass(Boolean.class);
    var triggerReel = ArgumentCaptor.forClass(Boolean.class);
    var triggerDonaton = ArgumentCaptor.forClass(Boolean.class);
    var addToGoal = ArgumentCaptor.forClass(Boolean.class);
    var countInTop = ArgumentCaptor.forClass(Boolean.class);
    var createdAt = ArgumentCaptor.forClass(java.time.Instant.class);
    verify(settings).upsertSettings(
      id.capture(),
      tokenId.capture(),
      recipientId.capture(),
      enabled.capture(),
      deleted.capture(),
      triggerAlerts.capture(),
      triggerReel.capture(),
      triggerDonaton.capture(),
      addToGoal.capture(),
      countInTop.capture(),
      createdAt.capture()
    );
    return new PaywallAccountData(
      id.getValue(),
      tokenId.getValue(),
      recipientId.getValue(),
      enabled.getValue(),
      deleted.getValue(),
      triggerAlerts.getValue(),
      triggerReel.getValue(),
      triggerDonaton.getValue(),
      addToGoal.getValue(),
      countInTop.getValue(),
      createdAt.getValue()
    );
  }

  private enum SubCall {
    SAVE,
    UPDATE,
  }

  private static TokenSettingsChanged event(
    String system,
    boolean enabled,
    boolean deleted,
    Map<String, Object> settings
  ) {
    return new TokenSettingsChanged(
      TOKEN_ID,
      "paywall",
      RECIPIENT_ID,
      system,
      enabled,
      deleted,
      settings,
      Event.TOKEN_UPDATED
    );
  }

  private static TokenSettingsChanged deletedEvent() {
    return new TokenSettingsChanged(
      TOKEN_ID,
      "paywall",
      RECIPIENT_ID,
      "Paywall",
      true,
      true,
      flags(),
      Event.TOKEN_DELETED
    );
  }

  private static PaywallAccountData stored(String id) {
    return stored(id, RECIPIENT_ID);
  }

  private static PaywallAccountData stored(String id, String recipientId) {
    return new PaywallAccountData(
      id,
      TOKEN_ID,
      recipientId,
      true,
      false,
      true,
      false,
      true,
      false,
      true,
      Instant.parse("2026-01-01T00:00:00Z")
    );
  }

  private static Map<String, Object> flags() {
    return Map.of(
      "triggerAlerts",
      true,
      "triggerReel",
      true,
      "triggerDonaton",
      true,
      "addToGoal",
      true,
      "countInTop",
      true
    );
  }
}
