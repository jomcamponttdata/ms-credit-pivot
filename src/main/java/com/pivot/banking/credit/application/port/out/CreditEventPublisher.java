package com.pivot.banking.credit.application.port.out;

import com.pivot.banking.credit.domain.OverdueEvent;
import io.reactivex.rxjava3.core.Completable;

/** Outbound boundary for credit domain events. */
public interface CreditEventPublisher {

  /** Publishes one overdue-credit event to downstream consumers. */
  Completable publishOverdue(OverdueEvent event);
}
