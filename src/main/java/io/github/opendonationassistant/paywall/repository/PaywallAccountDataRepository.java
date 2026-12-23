package io.github.opendonationassistant.paywall.repository;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.jdbc.annotation.JdbcRepository;
import io.micronaut.data.model.query.builder.sql.Dialect;
import io.micronaut.data.repository.CrudRepository;
import java.time.Instant;
import java.util.Optional;

@JdbcRepository(dialect = Dialect.POSTGRES)
public interface PaywallAccountDataRepository
  extends CrudRepository<PaywallAccountData, String> {
  Optional<PaywallAccountData> findByTokenId(String tokenId);

  @Query(
    value = "INSERT INTO paywall_settings (id, token_id, recipient_id, enabled, deleted, trigger_alerts, trigger_reel, trigger_donaton, add_to_goal, count_in_top, created_at) " +
    "VALUES (:id, :tokenId, :recipientId, :enabled, :deleted, :triggerAlerts, :triggerReel, :triggerDonaton, :addToGoal, :countInTop, :createdAt) " +
    "ON CONFLICT (token_id) DO UPDATE SET recipient_id = EXCLUDED.recipient_id, enabled = EXCLUDED.enabled, deleted = EXCLUDED.deleted, trigger_alerts = EXCLUDED.trigger_alerts, trigger_reel = EXCLUDED.trigger_reel, trigger_donaton = EXCLUDED.trigger_donaton, add_to_goal = EXCLUDED.add_to_goal, count_in_top = EXCLUDED.count_in_top " +
    "WHERE paywall_settings.recipient_id = EXCLUDED.recipient_id",
    nativeQuery = true
  )
  void upsertSettings(
    String id,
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
  );
}
