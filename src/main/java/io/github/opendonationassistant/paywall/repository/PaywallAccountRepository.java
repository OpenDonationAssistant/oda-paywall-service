package io.github.opendonationassistant.paywall.repository;

import io.github.opendonationassistant.rabbit.TokenRPC;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Optional;

@Singleton
public class PaywallAccountRepository {

  private final PaywallAccountDataRepository repository;
  private final TokenRPC tokenRPC;

  @Inject
  public PaywallAccountRepository(
    PaywallAccountDataRepository repository,
    TokenRPC tokenRPC
  ) {
    this.repository = repository;
    this.tokenRPC = tokenRPC;
  }

  public Optional<PaywallAccount> findByTokenId(String tokenId) {
    return repository.findByTokenId(tokenId).map(this::convert);
  }

  private PaywallAccount convert(PaywallAccountData data) {
    return new PaywallAccount(data, tokenRPC);
  }
}
