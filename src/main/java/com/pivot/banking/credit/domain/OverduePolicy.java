package com.pivot.banking.credit.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Pure rule that decides whether a credit debt is overdue. */
public record OverduePolicy(int graceDays) {

  /**
   * Returns whether the credit still owes money after its due date and grace period.
   *
   * <p>A paid-off credit, a credit without outstanding balance and a credit without a due date are
   * never overdue. Otherwise the credit is overdue strictly after the due date plus the configured
   * grace period.
   */
  public boolean isOverdue(Credit credit, Instant now) {
    if (credit == null
        || now == null
        || credit.status() == CreditStatus.PAID_OFF
        || credit.outstandingBalance() == null
        || credit.outstandingBalance().amount().signum() <= 0
        || credit.dueDate() == null) {
      return false;
    }
    return now.isAfter(credit.dueDate().plus(graceDays, ChronoUnit.DAYS));
  }
}
