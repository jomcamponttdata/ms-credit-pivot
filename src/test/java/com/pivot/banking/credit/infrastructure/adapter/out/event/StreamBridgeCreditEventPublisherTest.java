package com.pivot.banking.credit.infrastructure.adapter.out.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pivot.banking.credit.domain.Money;
import com.pivot.banking.credit.domain.OverdueEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.stream.function.StreamBridge;

/** Unit tests for the Spring Cloud Stream event publisher. */
@ExtendWith(MockitoExtension.class)
class StreamBridgeCreditEventPublisherTest {

  @Mock private StreamBridge streamBridge;

  @Test
  void publishesEventThroughTheConfiguredBinding() {
    // Arrange
    var publisher = new StreamBridgeCreditEventPublisher(streamBridge);
    OverdueEvent event = event();
    when(streamBridge.send(eq(StreamBridgeCreditEventPublisher.OVERDUE_BINDING), eq(event)))
        .thenReturn(true);

    // Act
    var result = publisher.publishOverdue(event).test().awaitDone(5, TimeUnit.SECONDS);

    // Assert
    result.assertComplete();
    verify(streamBridge).send(eq(StreamBridgeCreditEventPublisher.OVERDUE_BINDING), eq(event));
  }

  @Test
  void propagatesBridgeFailures() {
    // Arrange
    var publisher = new StreamBridgeCreditEventPublisher(streamBridge);
    when(streamBridge.send(anyString(), any()))
        .thenThrow(new IllegalStateException("broker unavailable"));

    // Act
    var result = publisher.publishOverdue(event()).test().awaitDone(5, TimeUnit.SECONDS);

    // Assert
    result.assertError(
        failure ->
            failure instanceof IllegalStateException
                && "broker unavailable".equals(failure.getMessage()));
  }

  private OverdueEvent event() {
    Instant detectedAt = Instant.parse("2026-02-01T00:00:00Z");
    return new OverdueEvent(
        UUID.randomUUID(),
        UUID.randomUUID(),
        new Money(new BigDecimal("150.00"), "PEN"),
        Instant.parse("2026-01-01T00:00:00Z"),
        detectedAt);
  }
}
