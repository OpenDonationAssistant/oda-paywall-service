package io.github.opendonationassistant.paywall.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micronaut.data.exceptions.EntityExistsException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class PaywallWebhookEventsRepositoryTest {

  private final PaywallWebhookEventDataRepository data = mock(
    PaywallWebhookEventDataRepository.class
  );
  private final PaywallWebhookEventsRepository repository =
    new PaywallWebhookEventsRepository(data);

  @Test
  public void keysAreScopedByTokenAndFixedLength() {
    var first = PaywallWebhookEventsRepository.eventKey("token-1", "event-1");
    var sameEventOtherToken = PaywallWebhookEventsRepository.eventKey(
      "token-2",
      "event-1"
    );

    assertEquals(64, first.length());
    assertFalse(first.equals(sameEventOtherToken));
    assertEquals(
      first,
      PaywallWebhookEventsRepository.eventKey("token-1", "event-1")
    );
  }

  @Test
  public void markIfNewSavesTheScopedKeyAndPrunesOldRows() {
    assertTrue(repository.markIfNew("token-1", "event-1"));

    var captor = ArgumentCaptor.forClass(PaywallWebhookEventData.class);
    verify(data).save(captor.capture());
    verify(data).deleteByReceivedAtBefore(any());
    assertEquals(
      PaywallWebhookEventsRepository.eventKey("token-1", "event-1"),
      captor.getValue().webhookId()
    );
    assertEquals("token-1", captor.getValue().tokenId());
  }

  @Test
  public void duplicateInsertIsNotNew() {
    when(data.save(any())).thenThrow(new EntityExistsException("duplicate"));

    assertFalse(repository.markIfNew("token-1", "event-1"));
  }

  @Test
  public void containsUsesTheScopedKey() {
    when(
      data.existsById(
        PaywallWebhookEventsRepository.eventKey("token-1", "event-1")
      )
    ).thenReturn(true);

    assertTrue(repository.contains("token-1", "event-1"));
  }
}
