package io.github.opendonationassistant.paywall.repository;

import io.github.opendonationassistant.rabbit.TokenRPC;
import io.github.opendonationassistant.rabbit.TokenRPC.TokenRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

public class PaywallAccount {

  private static final String ALGORITHM = "HmacSHA256";
  private static final String PREFIX = "sha256=";

  private final PaywallAccountData data;
  private final TokenRPC tokenRPC;

  public PaywallAccount(PaywallAccountData data, TokenRPC tokenRPC) {
    this.data = data;
    this.tokenRPC = tokenRPC;
  }

  public PaywallAccountData data() {
    return data;
  }

  public boolean checkSignature(
    @Nullable String event,
    @Nullable String webhookId,
    byte[] body,
    @Nullable String signature
  ) {
    var token = token();
    if (!token.configured() || token.secret() == null) {
      return false;
    }
    return verify(token.secret(), event, webhookId, body, signature);
  }

  Token token() {
    if (data.tokenId().isBlank()) {
      return Token.notConfigured();
    }
    try {
      var response = tokenRPC.token(
        new TokenRequest(data.recipientId(), data.tokenId())
      );
      if (response == null || response.token() == null) {
        return Token.unavailable();
      }
      if (response.token().isBlank()) {
        return Token.notConfigured();
      }
      return Token.configured(response.token().trim());
    } catch (RuntimeException e) {
      return Token.unavailable();
    }
  }

  private static boolean verify(
    String secret,
    @Nullable String event,
    @Nullable String webhookId,
    byte[] body,
    @Nullable String signature
  ) {
    if (
      secret.isBlank() ||
      event == null ||
      event.isBlank() ||
      webhookId == null ||
      webhookId.isBlank() ||
      signature == null ||
      signature.isBlank()
    ) {
      return false;
    }
    var expected =
      PREFIX +
      toHex(
        hmac(
          secret,
          event.getBytes(StandardCharsets.UTF_8),
          webhookId.getBytes(StandardCharsets.UTF_8),
          body
        )
      );
    return MessageDigest.isEqual(
      expected.getBytes(StandardCharsets.UTF_8),
      signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)
    );
  }

  private static byte[] hmac(
    String secret,
    byte[] event,
    byte[] webhookId,
    byte[] body
  ) {
    try {
      var mac = Mac.getInstance(ALGORITHM);
      mac.init(
        new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM)
      );
      mac.update(event);
      mac.update(webhookId);
      mac.update(body);
      return mac.doFinal();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 is not available", e);
    }
  }

  private static String toHex(byte[] bytes) {
    var hex = new StringBuilder(bytes.length * 2);
    for (var b : bytes) {
      hex.append(Character.forDigit((b >> 4) & 0xF, 16));
      hex.append(Character.forDigit(b & 0xF, 16));
    }
    return hex.toString();
  }

  public record Token(Status status, @Nullable String secret) {
    public enum Status {
      CONFIGURED,
      NOT_CONFIGURED,
      UNAVAILABLE,
    }

    public static Token configured(String secret) {
      return new Token(Status.CONFIGURED, secret);
    }

    public static Token notConfigured() {
      return new Token(Status.NOT_CONFIGURED, null);
    }

    public static Token unavailable() {
      return new Token(Status.UNAVAILABLE, null);
    }

    public boolean configured() {
      return status == Status.CONFIGURED;
    }
  }
}
