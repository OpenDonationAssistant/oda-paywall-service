package io.github.opendonationassistant.paywall.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.opendonationassistant.paywall.repository.PaywallAccount.Token;
import io.github.opendonationassistant.rabbit.TokenRPC;
import io.github.opendonationassistant.rabbit.TokenRPC.TokenRequest;
import io.github.opendonationassistant.rabbit.TokenRPC.TokenResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

public class PaywallAccountTest {

  private static final String RECIPIENT_ID = "recipient-1";
  private static final String TOKEN_ID = "token-1";
  private static final String SECRET = "webhook-secret";
  private static final String EVENT = "payment.first_succeeded";
  private static final String EVENT_ID = "evt-1";
  private static final byte[] BODY =
    "{\"object\":{\"id\":\"9C31AF7E02\"}}".getBytes(StandardCharsets.UTF_8);
  private static final String SIGNATURE =
    "sha256=5a4ba36934c779d9df5d2c829d7dfcb37838f614f9cd4da8741d6b7f4b137ca5";

  private final TokenRPC tokenRPC = mock(TokenRPC.class);
  private final PaywallAccount account = new PaywallAccount(data(), tokenRPC);

  @Test
  public void acceptsAValidSignature() {
    givenToken(SECRET);

    assertTrue(account.checkSignature(EVENT, EVENT_ID, BODY, SIGNATURE));
  }

  @Test
  public void acceptsAnUppercaseSignature() {
    givenToken(SECRET);

    assertTrue(
      account.checkSignature(
        EVENT,
        EVENT_ID,
        BODY,
        SIGNATURE.toUpperCase()
      )
    );
  }

  @Test
  public void rejectsATamperedBody() {
    givenToken(SECRET);
    var tampered = "{\"object\":{\"id\":\"9C31AF7E03\"}}"
      .getBytes(StandardCharsets.UTF_8);

    assertFalse(account.checkSignature(EVENT, EVENT_ID, tampered, SIGNATURE));
  }

  @Test
  public void rejectsAnotherEvent() {
    givenToken(SECRET);

    assertFalse(
      account.checkSignature(
        "payment.recurring_succeeded",
        EVENT_ID,
        BODY,
        SIGNATURE
      )
    );
  }

  @Test
  public void rejectsAnotherEventId() {
    givenToken(SECRET);

    assertFalse(account.checkSignature(EVENT, "evt-2", BODY, SIGNATURE));
  }

  @Test
  public void rejectsAnotherSecret() {
    givenToken("other-secret");

    assertFalse(account.checkSignature(EVENT, EVENT_ID, BODY, SIGNATURE));
  }

  @Test
  public void rejectsMissingParts() {
    givenToken(SECRET);

    assertFalse(account.checkSignature(null, EVENT_ID, BODY, SIGNATURE));
    assertFalse(account.checkSignature(EVENT, null, BODY, SIGNATURE));
    assertFalse(account.checkSignature(EVENT, EVENT_ID, BODY, null));
    assertFalse(account.checkSignature(EVENT, EVENT_ID, BODY, ""));
    assertFalse(
      account.checkSignature(
        EVENT,
        EVENT_ID,
        BODY,
        SIGNATURE.substring("sha256=".length())
      )
    );
  }

  @Test
  public void rejectsWhenTheTokenIsNotConfigured() {
    when(tokenRPC.token(any())).thenReturn(new TokenResponse("", ""));

    assertFalse(account.checkSignature(EVENT, EVENT_ID, BODY, SIGNATURE));
  }

  @Test
  public void rejectsWhenTheTokenLookupFails() {
    when(tokenRPC.token(any())).thenThrow(new RuntimeException("rpc failed"));

    assertFalse(account.checkSignature(EVENT, EVENT_ID, BODY, SIGNATURE));
  }

  @Test
  public void resolvesTheTokenForEverySignatureCheck() {
    givenToken(SECRET);

    account.checkSignature(EVENT, EVENT_ID, BODY, SIGNATURE);
    account.checkSignature(EVENT, EVENT_ID, BODY, SIGNATURE);

    verify(tokenRPC, times(2)).token(any());
  }

  @Test
  public void resolvesTheTokenValueOverRpc() {
    givenToken("token-secret");

    var resolved = account.token();

    assertEquals(Token.Status.CONFIGURED, resolved.status());
    assertEquals("token-secret", resolved.secret());
    assertTrue(resolved.configured());
  }

  @Test
  public void trimsTheResolvedTokenValue() {
    givenToken(" token-secret ");

    assertEquals("token-secret", account.token().secret());
  }

  @Test
  public void blankTokenValueIsNotConfigured() {
    givenToken(" ");

    assertEquals(Token.Status.NOT_CONFIGURED, account.token().status());
  }

  @Test
  public void doesNotCacheTheTokenValue() {
    givenToken("token-secret");

    account.token();
    account.token();

    verify(tokenRPC, times(2)).token(any());
  }

  @Test
  public void reportsUnavailableWhenTheRpcFails() {
    when(tokenRPC.token(new TokenRequest(RECIPIENT_ID, TOKEN_ID))).thenThrow(
      new RuntimeException("rpc failed")
    );

    var resolved = account.token();

    assertEquals(Token.Status.UNAVAILABLE, resolved.status());
    assertNull(resolved.secret());
  }

  @Test
  public void reportsUnavailableWhenTokenIsMissing() {
    when(tokenRPC.token(new TokenRequest(RECIPIENT_ID, TOKEN_ID))).thenReturn(
      new TokenResponse(null, "Token not found")
    );

    assertEquals(Token.Status.UNAVAILABLE, account.token().status());
  }

  @Test
  public void retriesAfterAnUnavailableLookup() {
    when(tokenRPC.token(new TokenRequest(RECIPIENT_ID, TOKEN_ID)))
      .thenThrow(new RuntimeException("rpc failed"))
      .thenReturn(new TokenResponse("token-secret", ""));

    account.token();
    var resolved = account.token();

    assertEquals("token-secret", resolved.secret());
  }

  @Test
  public void blankTokenIdIsNotConfiguredWithoutCallingRpc() {
    var account = new PaywallAccount(data(" ", RECIPIENT_ID), tokenRPC);

    assertEquals(Token.Status.NOT_CONFIGURED, account.token().status());
    verify(tokenRPC, never()).token(any());
  }

  @Test
  public void scopesTheLookupByRecipientAndToken() {
    when(tokenRPC.token(new TokenRequest("recipient-2", TOKEN_ID))).thenReturn(
      new TokenResponse("other-secret", "")
    );
    when(tokenRPC.token(new TokenRequest(RECIPIENT_ID, TOKEN_ID))).thenReturn(
      new TokenResponse("token-secret", "")
    );

    assertEquals("token-secret", account.token().secret());
    assertEquals(
      "other-secret",
      new PaywallAccount(data("recipient-2"), tokenRPC).token().secret()
    );
    verify(tokenRPC, times(2)).token(any());
  }

  private void givenToken(String token) {
    when(tokenRPC.token(new TokenRequest(RECIPIENT_ID, TOKEN_ID))).thenReturn(
      new TokenResponse(token, "")
    );
  }

  private static PaywallAccountData data() {
    return data(TOKEN_ID, RECIPIENT_ID);
  }

  private static PaywallAccountData data(String recipientId) {
    return data(TOKEN_ID, recipientId);
  }

  private static PaywallAccountData data(
    String tokenId,
    String recipientId
  ) {
    return new PaywallAccountData(
      "settings-1",
      tokenId,
      recipientId,
      true,
      false,
      false,
      false,
      true,
      false,
      false,
      Instant.parse("2026-01-01T00:00:00Z")
    );
  }
}
