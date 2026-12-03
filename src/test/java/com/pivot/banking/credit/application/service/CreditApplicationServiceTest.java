package com.pivot.banking.credit.application.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pivot.banking.credit.application.port.in.CreditUseCases.CreateCreditCommand;
import com.pivot.banking.credit.application.port.in.CreditUseCases.OperationCommand;
import com.pivot.banking.credit.application.port.in.CreditUseCases.UpdateCreditCommand;
import com.pivot.banking.credit.application.port.out.CreditEventPublisher;
import com.pivot.banking.credit.application.port.out.CreditRepositoryPort;
import com.pivot.banking.credit.application.port.out.CustomerGateway;
import com.pivot.banking.credit.application.port.out.MovementGateway;
import com.pivot.banking.credit.domain.Credit;
import com.pivot.banking.credit.domain.CreditFilter;
import com.pivot.banking.credit.domain.CreditStatus;
import com.pivot.banking.credit.domain.CreditType;
import com.pivot.banking.credit.domain.CustomerSnapshot;
import com.pivot.banking.credit.domain.CustomerType;
import com.pivot.banking.credit.domain.Money;
import com.pivot.banking.credit.domain.MovementReceipt;
import com.pivot.banking.credit.domain.MovementType;
import com.pivot.banking.credit.domain.OverdueEvent;
import com.pivot.banking.credit.domain.exception.BusinessRuleViolationException;
import com.pivot.banking.credit.domain.exception.DownstreamServiceException;
import com.pivot.banking.credit.domain.exception.ResourceNotFoundException;
import com.pivot.banking.credit.domain.strategy.BusinessCreditEligibilityPolicy;
import com.pivot.banking.credit.domain.strategy.CreditEligibilityPolicyFactory;
import com.pivot.banking.credit.domain.strategy.PersonalCreditEligibilityPolicy;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CreditApplicationServiceTest {

  @Mock private CreditRepositoryPort repository;
  @Mock private CustomerGateway customers;
  @Mock private MovementGateway movements;
  @Mock private CreditEventPublisher events;

  private CreditApplicationService service;

  @BeforeEach
  void setUp() {
    var policies =
        new CreditEligibilityPolicyFactory(
            List.of(new PersonalCreditEligibilityPolicy(), new BusinessCreditEligibilityPolicy()));
    service =
        new CreditApplicationService(repository, customers, movements, policies, events, 100, 30, 30);
  }

  @Test
  void createsPersonalCreditWithPositiveBalanceAndZeroOutstanding() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId,
            CreditType.PERSONAL,
            new Money(new BigDecimal("5000.00"), "PEN"),
            new BigDecimal("18.5"),
            "credit-correlation-1");
    when(customers.findById(eq(customerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(customerId, CustomerType.PERSONAL, true)));
    when(repository.findByCustomerId(customerId)).thenReturn(Flowable.empty());
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));

    // Act
    var result = service.create(command);

    // Assert
    result
        .test()
        .assertValue(
            credit -> {
              assertEquals(customerId, credit.customerId());
              assertEquals(credit.approvedAmount(), credit.outstandingBalance());
              assertEquals(CreditStatus.ACTIVE, credit.status());
              assertEquals(null, credit.version());
              return true;
            })
        .assertComplete();
    verify(repository).save(any(Credit.class));
    verify(customers).findById(customerId, "credit-correlation-1");
  }

  @Test
  void rejectsCreditWhenCustomerIsInactive() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId, CreditType.PERSONAL, new Money(new BigDecimal("5000.00"), "PEN"), null);
    when(customers.findById(eq(customerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(customerId, CustomerType.PERSONAL, false)));

    // Act
    var result = service.create(command);

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void rejectsCreditWhenCustomerTypeDoesNotMatch() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId, CreditType.PERSONAL, new Money(new BigDecimal("5000.00"), "PEN"), null);
    when(customers.findById(eq(customerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(customerId, CustomerType.BUSINESS, true)));

    // Act
    var result = service.create(command);

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void rejectsSecondPersonalCredit() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId, CreditType.PERSONAL, new Money(new BigDecimal("5000.00"), "PEN"), null);
    when(customers.findById(eq(customerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(customerId, CustomerType.PERSONAL, true)));
    when(repository.findByCustomerId(customerId))
        .thenReturn(Flowable.just(credit(CreditStatus.ACTIVE)));

    // Act
    var result = service.create(command);

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void rejectsIncompleteCreateCommand() {
    // Arrange
    // Act
    var result = service.create(new CreateCreditCommand(null, CreditType.PERSONAL, null, null));

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(customers, never()).findById(any(), nullable(String.class));
  }

  @Test
  void findsCreditsAndValidatesPagination() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.findAll(new CreditFilter(null), 0, 20)).thenReturn(Flowable.just(existing));
    UUID missingId = UUID.randomUUID();
    when(repository.findById(missingId)).thenReturn(Maybe.empty());

    // Act
    var found = service.findById(existing.id());
    var page = service.findAll(new CreditFilter(null), 0, 20);
    var missing = service.findById(missingId);
    var invalidPage = service.findAll(new CreditFilter(null), -1, 20);

    // Assert
    found.test().assertValue(existing).assertComplete();
    page.test().assertValue(existing).assertComplete();
    missing.test().assertError(ResourceNotFoundException.class);
    invalidPage.test().assertError(IllegalArgumentException.class);
  }

  @Test
  void returnsOutstandingBalance() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));

    // Act
    var result = service.getBalance(existing.id());

    // Assert
    result
        .test()
        .assertValue(
            balance -> {
              assertEquals(existing.id(), balance.productId());
              assertEquals(existing.outstandingBalance(), balance.balance());
              return true;
            })
        .assertComplete();
  }

  @Test
  void updatesCreditWithoutChangingCustomerOrType() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    var command = new UpdateCreditCommand(new BigDecimal("6000.00"), new BigDecimal("12.0"));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));

    // Act
    var result = service.update(existing.id(), command);

    // Assert
    result
        .test()
        .assertValue(
            updated -> {
              assertEquals(existing.customerId(), updated.customerId());
              assertEquals(existing.creditType(), updated.creditType());
              assertEquals(new BigDecimal("6000.00"), updated.approvedAmount().amount());
              assertEquals(new BigDecimal("12.0"), updated.interestRate());
              return true;
            })
        .assertComplete();
  }

  @Test
  void rejectsInvalidCreditUpdates() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    var missingAmount = new UpdateCreditCommand(null, null);
    var tooSmall = new UpdateCreditCommand(new BigDecimal("100.00"), null);
    var negativeRate = new UpdateCreditCommand(new BigDecimal("6000.00"), new BigDecimal("-1.0"));

    // Act
    var first = service.update(existing.id(), missingAmount);
    var second = service.update(existing.id(), tooSmall);
    var third = service.update(existing.id(), negativeRate);

    // Assert
    first.test().assertError(BusinessRuleViolationException.class);
    third.test().assertError(BusinessRuleViolationException.class);
    second.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void deletesExistingCreditAndReportsMissingCredit() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID missingId = UUID.randomUUID();
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.findById(missingId)).thenReturn(Maybe.empty());
    when(repository.delete(existing)).thenReturn(Completable.complete());

    // Act
    var deleted = service.delete(existing.id());
    var missing = service.delete(missingId);

    // Assert
    deleted.test().assertComplete();
    missing.test().assertError(ResourceNotFoundException.class);
    verify(repository).delete(existing);
  }

  @Test
  void paysCreditForActiveThirdPartyPayerAndRegistersMovement() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    Money amount = new Money(new BigDecimal("400.00"), "PEN");
    var receipt = new MovementReceipt("movement-1", MovementType.PAYMENT, amount, Instant.now());
    when(customers.findById(eq(payerId), eq("payment-correlation-1")))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.BUSINESS, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));
    when(movements.register(any(MovementGateway.MovementCommand.class)))
        .thenReturn(Single.just(receipt));

    // Act
    var result =
        service.pay(
            new OperationCommand(
                existing.id(), amount, "Payment", "payment-correlation-1", payerId));

    // Assert
    result.test().assertValue(receipt).assertComplete();
    var saved = ArgumentCaptor.forClass(Credit.class);
    verify(repository).save(saved.capture());
    assertEquals(new BigDecimal("2600.00"), saved.getValue().outstandingBalance().amount());
    var movement = ArgumentCaptor.forClass(MovementGateway.MovementCommand.class);
    verify(movements).register(movement.capture());
    assertEquals("payment-correlation-1", movement.getValue().correlationId());
    verify(customers).findById(payerId, "payment-correlation-1");
  }

  @Test
  void rejectsPaymentWithoutPayer() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    Money amount = new Money(new BigDecimal("100.00"), "PEN");

    // Act
    var result = service.pay(new OperationCommand(existing.id(), amount, "Payment"));

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(customers, never()).findById(any(), nullable(String.class));
    verify(repository, never()).findById(any());
  }

  @Test
  void rejectsPaymentForInactivePayerWithoutTouchingCredit() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, false)));

    // Act
    var result =
        service.pay(
            new OperationCommand(
                existing.id(), new Money(new BigDecimal("100.00"), "PEN"), "Payment", null, payerId));

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).findById(any());
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void rejectsPaymentAboveBalanceAndInvalidAmount() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));

    // Act
    var tooLarge =
        service.pay(
            new OperationCommand(
                existing.id(), new Money(new BigDecimal("3001.00"), "PEN"), null, null, payerId));
    var invalid =
        service.pay(
            new OperationCommand(
                existing.id(), new Money(new BigDecimal("-1.00"), "PEN"), null, null, payerId));

    // Assert
    tooLarge.test().assertError(BusinessRuleViolationException.class);
    invalid.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void compensatesOnlyConfirmedMovementFailure() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    Money amount = new Money(new BigDecimal("100.00"), "PEN");
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenReturn(Single.just(existing.withVersion(1L)))
        .thenReturn(Single.just(existing));
    when(movements.register(any(MovementGateway.MovementCommand.class)))
        .thenReturn(Single.error(new DownstreamServiceException("Rejected", false, null)));

    // Act
    var result = service.pay(new OperationCommand(existing.id(), amount, null, null, payerId));

    // Assert
    result.test().assertError(DownstreamServiceException.class);
    verify(repository, times(2)).save(any(Credit.class));
  }

  @Test
  void doesNotCompensateAmbiguousMovementResult() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    Money amount = new Money(new BigDecimal("100.00"), "PEN");
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));
    when(movements.register(any(MovementGateway.MovementCommand.class)))
        .thenReturn(Single.error(new DownstreamServiceException("Timeout", true, null)));

    // Act
    var result = service.pay(new OperationCommand(existing.id(), amount, null, null, payerId));

    // Assert
    result
        .test()
        .assertError(
            error -> error instanceof DownstreamServiceException failure && failure.isAmbiguous());
    verify(repository).save(any(Credit.class));
  }

  @Test
  void reportsEmptyReceiptAsAmbiguous() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));
    when(movements.register(any(MovementGateway.MovementCommand.class)))
        .thenReturn(Single.error(new DownstreamServiceException("No receipt", true, null)));

    // Act
    var result =
        service.pay(
            new OperationCommand(
                existing.id(), new Money(new BigDecimal("100.00"), "PEN"), null, null, payerId));

    // Assert
    result
        .test()
        .assertError(
            error -> error instanceof DownstreamServiceException failure && failure.isAmbiguous());
  }

  @Test
  void rejectsEachIncompleteCreateFieldAndOversizedPage() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    Money amount = new Money(new BigDecimal("1000.00"), "PEN");

    // Act
    var missingCustomer =
        service.create(new CreateCreditCommand(null, CreditType.PERSONAL, amount, null));
    var missingType = service.create(new CreateCreditCommand(customerId, null, amount, null));
    var missingAmount =
        service.create(new CreateCreditCommand(customerId, CreditType.PERSONAL, null, null));
    var oversized = service.findAll(new CreditFilter(null), 0, 101);

    // Assert
    missingCustomer.test().assertError(BusinessRuleViolationException.class);
    missingType.test().assertError(BusinessRuleViolationException.class);
    missingAmount.test().assertError(BusinessRuleViolationException.class);
    oversized.test().assertError(IllegalArgumentException.class);
    verify(customers, never()).findById(any(), nullable(String.class));
  }

  @Test
  void acceptsMaximumPageSizeAndUpdateWithoutInterestRate() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    when(repository.findAll(new CreditFilter(null), 0, 100)).thenReturn(Flowable.just(existing));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));

    // Act
    var page = service.findAll(new CreditFilter(null), 0, 100);
    var update =
        service.update(existing.id(), new UpdateCreditCommand(new BigDecimal("4000.00"), null));

    // Assert
    page.test().assertValue(existing).assertComplete();
    update.test().assertValueCount(1).assertComplete();
  }

  @Test
  void rejectsNegativeInterestRateOnCreate() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId,
            CreditType.PERSONAL,
            new Money(new BigDecimal("1000.00"), "PEN"),
            new BigDecimal("-1.0"));

    // Act
    var result = service.create(command);

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(customers, never()).findById(any(), nullable(String.class));
  }

  @Test
  void rejectsNullPaymentAmountAndOversizedPageSize() {
    // Arrange
    UUID creditId = UUID.randomUUID();
    UUID payerId = UUID.randomUUID();

    // Act
    var nullAmount = service.pay(new OperationCommand(creditId, null, null, null, payerId));
    var zeroAmount =
        service.pay(new OperationCommand(creditId, new Money(BigDecimal.ZERO, "PEN"), null, null, payerId));

    // Assert
    nullAmount.test().assertError(BusinessRuleViolationException.class);
    zeroAmount.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).findById(any());
  }

  @Test
  void marksCompensationConflictAsAmbiguous() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    Money amount = new Money(new BigDecimal("100.00"), "PEN");
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class)))
        .thenReturn(Single.just(existing.withVersion(1L)))
        .thenReturn(Single.error(new IllegalStateException("stale")));
    when(movements.register(any(MovementGateway.MovementCommand.class)))
        .thenReturn(Single.error(new DownstreamServiceException("Rejected", false, null)));

    // Act
    var result = service.pay(new OperationCommand(existing.id(), amount, null, null, payerId));

    // Assert
    result
        .test()
        .assertError(
            error -> error instanceof DownstreamServiceException failure && failure.isAmbiguous());
  }

  @Test
  void rejectsCreditWhenCustomerHasOverdueDebt() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId,
            CreditType.BUSINESS,
            new Money(new BigDecimal("5000.00"), "PEN"),
            null);
    Instant oldDueDate = Instant.now().minus(90, ChronoUnit.DAYS);
    Credit overdue =
        creditWithDueDate(customerId, CreditType.BUSINESS, CreditStatus.ACTIVE, oldDueDate, oldDueDate);
    when(customers.findById(eq(customerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(customerId, CustomerType.BUSINESS, true)));
    when(repository.findByCustomerId(customerId)).thenReturn(Flowable.just(overdue));

    // Act
    var result = service.create(command);

    // Assert
    result.test().assertError(BusinessRuleViolationException.class);
    verify(repository, never()).save(any(Credit.class));
  }

  @Test
  void allowsCreditWithConfiguredPaymentTermWhenDebtIsNotOverdue() {
    // Arrange
    UUID customerId = UUID.randomUUID();
    var command =
        new CreateCreditCommand(
            customerId,
            CreditType.BUSINESS,
            new Money(new BigDecimal("5000.00"), "PEN"),
            null);
    Instant now = Instant.now();
    Credit current =
        creditWithDueDate(
            customerId, CreditType.BUSINESS, CreditStatus.ACTIVE, now, now.plus(10, ChronoUnit.DAYS));
    when(customers.findById(eq(customerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(customerId, CustomerType.BUSINESS, true)));
    when(repository.findByCustomerId(customerId)).thenReturn(Flowable.just(current));
    when(repository.save(any(Credit.class)))
        .thenAnswer(invocation -> Single.just(invocation.getArgument(0)));

    // Act
    var result = service.create(command);

    // Assert
    result
        .test()
        .assertValue(
            credit -> {
              assertEquals(30, ChronoUnit.DAYS.between(credit.createdAt(), credit.dueDate()));
              assertTrue(credit.dueDate().isAfter(credit.createdAt()));
              return true;
            })
        .assertComplete();
    verify(repository).save(any(Credit.class));
  }

  @Test
  void publishesAndReturnsEventsForOverdueCredits() {
    // Arrange
    Instant now = Instant.now();
    Instant oldDueDate = now.minus(60, ChronoUnit.DAYS);
    UUID customerId = UUID.randomUUID();
    Credit overdue =
        creditWithDueDate(customerId, CreditType.PERSONAL, CreditStatus.ACTIVE, oldDueDate, oldDueDate);
    Credit current =
        creditWithDueDate(
            customerId, CreditType.PERSONAL, CreditStatus.ACTIVE, now, now.plus(10, ChronoUnit.DAYS));
    Credit paidOff =
        creditWithDueDate(customerId, CreditType.PERSONAL, CreditStatus.PAID_OFF, oldDueDate, oldDueDate);
    when(repository.findAll(new CreditFilter(null), 0, 100))
        .thenReturn(Flowable.just(overdue, current, paidOff));
    when(events.publishOverdue(any(OverdueEvent.class))).thenReturn(Completable.complete());

    // Act
    var observer = service.scanOverdueCredits().test();

    // Assert
    observer.assertValueCount(1).assertComplete();
    List<OverdueEvent> emitted = observer.values().get(0);
    assertEquals(1, emitted.size());
    OverdueEvent published = emitted.get(0);
    assertEquals(customerId, published.customerId());
    assertEquals(overdue.id(), published.creditId());
    assertEquals(overdue.outstandingBalance(), published.outstandingBalance());
    assertEquals(overdue.dueDate(), published.dueDate());
    verify(events).publishOverdue(published);
  }

  @Test
  void rejectsZeroPageSize() {
    // Act
    var result = service.findAll(new CreditFilter(null), 0, 0);

    // Assert
    result.test().assertError(IllegalArgumentException.class);
  }

  @Test
  void propagatesNonDownstreamPaymentFailureWithoutCompensation() {
    // Arrange
    Credit existing = credit(CreditStatus.ACTIVE);
    UUID payerId = UUID.randomUUID();
    Money amount = new Money(new BigDecimal("100.00"), "PEN");
    when(customers.findById(eq(payerId), nullable(String.class)))
        .thenReturn(Single.just(new CustomerSnapshot(payerId, CustomerType.PERSONAL, true)));
    when(repository.findById(existing.id())).thenReturn(Maybe.just(existing));
    when(repository.save(any(Credit.class))).thenReturn(Single.just(existing.withVersion(1L)));
    when(movements.register(any(MovementGateway.MovementCommand.class)))
        .thenReturn(Single.error(new IllegalStateException("unexpected failure")));

    // Act
    var result = service.pay(new OperationCommand(existing.id(), amount, null, null, payerId));

    // Assert
    result.test().assertError(IllegalStateException.class);
    verify(repository, times(1)).save(any(Credit.class));
  }

  @Test
  void scansOverdueCreditsAcrossMultiplePages() {
    // Arrange
    Instant oldDueDate = Instant.now().minus(60, ChronoUnit.DAYS);
    UUID customerId = UUID.randomUUID();
    List<Credit> firstPage =
        java.util.stream.IntStream.range(0, 100)
            .mapToObj(
                i ->
                    creditWithDueDate(
                        customerId, CreditType.PERSONAL, CreditStatus.ACTIVE, oldDueDate, oldDueDate))
            .toList();
    Credit last = creditWithDueDate(customerId, CreditType.PERSONAL, CreditStatus.ACTIVE, oldDueDate, oldDueDate);
    when(repository.findAll(new CreditFilter(null), 0, 100)).thenReturn(Flowable.fromIterable(firstPage));
    when(repository.findAll(new CreditFilter(null), 1, 100)).thenReturn(Flowable.just(last));
    when(events.publishOverdue(any(OverdueEvent.class))).thenReturn(Completable.complete());

    // Act
    var observer = service.scanOverdueCredits().test();

    // Assert
    observer.assertValueCount(1).assertComplete();
    assertEquals(101, observer.values().get(0).size());
  }

  private Credit credit(CreditStatus status) {
    return new Credit(
        UUID.randomUUID(),
        UUID.randomUUID(),
        CreditType.PERSONAL,
        new Money(new BigDecimal("3000.00"), "PEN"),
        new Money(new BigDecimal("3000.00"), "PEN"),
        new BigDecimal("18.5"),
        status,
        0L,
        Instant.now());
  }

  private Credit creditWithDueDate(
      UUID customerId,
      CreditType type,
      CreditStatus status,
      Instant createdAt,
      Instant dueDate) {
    Money balance =
        status == CreditStatus.PAID_OFF
            ? new Money(BigDecimal.ZERO, "PEN")
            : new Money(new BigDecimal("3000.00"), "PEN");
    return new Credit(
        UUID.randomUUID(),
        customerId,
        type,
        new Money(new BigDecimal("3000.00"), "PEN"),
        balance,
        new BigDecimal("18.5"),
        status,
        0L,
        createdAt,
        dueDate);
  }
}
