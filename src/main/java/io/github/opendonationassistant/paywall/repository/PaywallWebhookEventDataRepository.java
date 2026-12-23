package io.github.opendonationassistant.paywall.repository;

import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;
import java.time.Instant;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface PaywallWebhookEventDataRepository
  extends CrudRepository<PaywallWebhookEventData, String> {
  long deleteByReceivedAtBefore(Instant receivedAt);
}
