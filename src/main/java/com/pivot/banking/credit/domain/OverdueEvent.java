package com.pivot.banking.credit.domain;

import java.time.Instant;
import java.util.UUID;

/** Event emitted when an overdue credit is detected. */
public record OverdueEvent(
    UUID customerId,
    UUID creditId,
    Money outstandingBalance,
    Instant dueDate,
    Instant detectedAt) {}
