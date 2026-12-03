package com.pivot.banking.credit.infrastructure.adapter.out.event;

import com.pivot.banking.credit.application.port.out.CreditEventPublisher;
import com.pivot.banking.credit.domain.OverdueEvent;
import io.reactivex.rxjava3.core.Completable;
import org.springframework.cloud.stream.function.StreamBridge;
import org.springframework.stereotype.Component;
import reactor.adapter.rxjava.RxJava3Adapter;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Publishes credit events through a Spring Cloud Stream output binding. */
@Component
public class StreamBridgeCreditEventPublisher implements CreditEventPublisher {

  /** Name of the output binding declared in the service configuration. */
  public static final String OVERDUE_BINDING = "overdueOut-out-0";

  private final StreamBridge streamBridge;

  /** Creates the publisher with the Spring Cloud Stream bridge. */
  public StreamBridgeCreditEventPublisher(StreamBridge streamBridge) {
    this.streamBridge = streamBridge;
  }

  /** Sends an overdue event to the configured Kafka destination. */
  @Override
  public Completable publishOverdue(OverdueEvent event) {
    // StreamBridge.send() is synchronous: run it on the elastic scheduler.
    return RxJava3Adapter.monoToCompletable(
        Mono.fromRunnable(() -> streamBridge.send(OVERDUE_BINDING, event))
            .subscribeOn(Schedulers.boundedElastic()));
  }
}
