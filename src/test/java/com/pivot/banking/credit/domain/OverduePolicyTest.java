package com.pivot.banking.credit.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Unit tests for the pure overdue rule. */
class OverduePolicyTest {

  private static final Instant DUE_DATE = Instant.parse("2026-01-01T00:00:00Z");

  @Test
  void detectsDebtOnlyAfterTheGracePeriod() {
    // Arrange
    OverduePolicy policy = new OverduePolicy(30);
    Credit credit = credit(CreditStatus.ACTIVE, "100.00", DUE_DATE);

    // Act
    boolean beforeGraceEnds = policy.isOverdue(credit, DUE_DATE.plus(30, ChronoUnit.DAYS));
    boolean afterGraceEnds = policy.isOverdue(credit, DUE_DATE.plus(31, ChronoUnit.DAYS));

    // Assert
    assertFalse(beforeGraceEnds);
    assertTrue(afterGraceEnds);
  }

  @Test
  void ignoresPaidOffZeroBalanceAndMissingDueDate() {
    // Arrange
    OverduePolicy policy = new OverduePolicy(30);
    Instant late = DUE_DATE.plus(90, ChronoUnit.DAYS);

    // Act
    boolean paidOff = policy.isOverdue(credit(CreditStatus.PAID_OFF, "100.00", DUE_DATE), late);
    boolean zeroBalance = policy.isOverdue(credit(CreditStatus.ACTIVE, "0.00", DUE_DATE), late);
    boolean noDueDate = policy.isOverdue(credit(CreditStatus.ACTIVE, "100.00", null), late);

    // Assert
    assertFalse(paidOff);
    assertFalse(zeroBalance);
    assertFalse(noDueDate);
  }

  @Test
  void honorsTheConfiguredGracePeriod() {
    // Arrange
    Instant now = DUE_DATE.plus(10, ChronoUnit.DAYS);
    Credit credit = credit(CreditStatus.ACTIVE, "100.00", DUE_DATE);

    // Act
    boolean shortGrace = new OverduePolicy(5).isOverdue(credit, now);
    boolean longGrace = new OverduePolicy(30).isOverdue(credit, now);

    // Assert
    assertTrue(shortGrace);
    assertFalse(longGrace);
  }

  @Test
  void treatsMissingInputsAsNotOverdue() {
    // Arrange
    OverduePolicy policy = new OverduePolicy(30);

    // Act
    boolean nullCredit = policy.isOverdue(null, DUE_DATE);
    boolean nullNow = policy.isOverdue(credit(CreditStatus.ACTIVE, "100.00", DUE_DATE), null);

    // Assert
    assertFalse(nullCredit);
    assertFalse(nullNow);
  }

  private Credit credit(CreditStatus status, String outstanding, Instant dueDate) {
    return new Credit(
        UUID.randomUUID(),
        UUID.randomUUID(),
        CreditType.PERSONAL,
        new Money(new BigDecimal("100.00"), "PEN"),
        new Money(new BigDecimal(outstanding), "PEN"),
        null,
        status,
        0L,
        DUE_DATE,
        dueDate);
  }
}
