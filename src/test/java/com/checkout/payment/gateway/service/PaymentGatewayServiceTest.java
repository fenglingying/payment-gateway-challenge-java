package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.client.BankClient;
import com.checkout.payment.gateway.client.BankPaymentRequest;
import com.checkout.payment.gateway.client.BankPaymentResponse;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.IdempotencyConflictException;
import com.checkout.payment.gateway.exception.InvalidPaymentException;
import com.checkout.payment.gateway.model.GetPaymentResponse;
import com.checkout.payment.gateway.model.PaymentData;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.validation.PaymentValidator;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentGatewayServiceTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2030-06-15T10:15:30Z"), ZoneOffset.UTC);

  @Mock
  private PaymentsRepository paymentsRepository;
  @Mock
  private BankClient bankClient;
  @Captor
  private ArgumentCaptor<BankPaymentRequest> bankRequestCaptor;
  @Captor
  private ArgumentCaptor<PaymentData> paymentDataCaptor;

  private PaymentGatewayService service() {
    return new PaymentGatewayService(
        paymentsRepository, new PaymentValidator("GBP,USD,EUR", CLOCK), bankClient);
  }

  @Test
  void authorizedPaymentIsStoredAndReturned() {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    PostPaymentResponse payment = service().processPayment(validRequest()).payment();

    assertThat(payment.getId()).isNotNull();
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.AUTHORIZED);
    assertThat(payment.getCardNumberLastFour()).isEqualTo("3456");
    assertThat(payment.getExpiryMonth()).isEqualTo(12);
    assertThat(payment.getExpiryYear()).isEqualTo(YearMonth.now(CLOCK).getYear() + 1);
    assertThat(payment.getCurrency()).isEqualTo("GBP");
    assertThat(payment.getAmount()).isEqualTo(1050);
    verify(paymentsRepository).add(paymentDataCaptor.capture());
    assertThat(paymentDataCaptor.getValue().getBankAuthorizationCode())
        .isEqualTo("authorization-code");
    assertThat(paymentDataCaptor.getValue().getIdempotencyKey()).isEqualTo("idempotency-key");
  }

  @Test
  void declinedPaymentIsStoredWithDeclinedStatus() {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(false, ""));

    PostPaymentResponse payment = service().processPayment(validRequest()).payment();

    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.DECLINED);
    verify(paymentsRepository).add(paymentDataCaptor.capture());
    assertThat(paymentDataCaptor.getValue().getBankAuthorizationCode()).isEmpty();
  }

  @Test
  void leadingZeroLastFourIsPreserved() {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));
    PostPaymentRequest request = validRequest();
    request.setCardNumber("1234567890120123");

    PostPaymentResponse payment = service().processPayment(request).payment();

    assertThat(payment.getCardNumberLastFour()).isEqualTo("0123");
  }

  @Test
  void requestIsSentToBankInTheExpectedFormat() {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    service().processPayment(validRequest());

    verify(bankClient).processPayment(bankRequestCaptor.capture());
    BankPaymentRequest bankRequest = bankRequestCaptor.getValue();
    assertThat(bankRequest.cardNumber()).isEqualTo("1234567890123456");
    assertThat(bankRequest.expiryDate())
        .isEqualTo("12/" + (YearMonth.now(CLOCK).getYear() + 1));
    assertThat(bankRequest.currency()).isEqualTo("GBP");
    assertThat(bankRequest.amount()).isEqualTo(1050);
    assertThat(bankRequest.cvv()).isEqualTo("123");
  }

  @Test
  void requestValuesAreNormalisedBeforeProcessing() {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));
    PostPaymentRequest request = validRequest();
    request.setCurrency(" gbp ");
    request.setCardNumber(" 1234567890123456 ");
    request.setCvv(" 123 ");

    PostPaymentResponse payment = service().processPayment(request).payment();

    assertThat(payment.getCurrency()).isEqualTo("GBP");
    verify(bankClient).processPayment(bankRequestCaptor.capture());
    assertThat(bankRequestCaptor.getValue().cardNumber()).isEqualTo("1234567890123456");
    assertThat(bankRequestCaptor.getValue().cvv()).isEqualTo("123");
  }

  @Test
  void invalidPaymentIsRejectedWithoutCallingTheBank() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber("not-a-card-number");

    assertThatThrownBy(() -> service().processPayment(request))
        .isInstanceOf(InvalidPaymentException.class);

    verify(bankClient, never()).processPayment(any());
    verify(paymentsRepository, never()).add(any(PaymentData.class));
  }

  @Test
  void duplicateRequestWithSameIdempotencyKeyIsNotSentToBankAgain() {
    PaymentsRepository repository = new PaymentsRepository();
    PaymentGatewayService service = new PaymentGatewayService(
        repository, new PaymentValidator("GBP,USD,EUR", CLOCK), bankClient);
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    PaymentProcessingResult first = service.processPayment(validRequest());
    PaymentProcessingResult second = service.processPayment(validRequest());

    assertThat(first.idempotentReplay()).isFalse();
    assertThat(second.idempotentReplay()).isTrue();
    assertThat(second.payment().getId()).isEqualTo(first.payment().getId());
    assertThat(second.payment().getCardNumberLastFour())
        .isEqualTo(first.payment().getCardNumberLastFour());
    verify(bankClient, times(1)).processPayment(any());
  }

  @Test
  void duplicateRequestWithSameIdempotencyKeyButDifferentPayloadIsRejected() {
    PaymentsRepository repository = new PaymentsRepository();
    PaymentGatewayService service = new PaymentGatewayService(
        repository, new PaymentValidator("GBP,USD,EUR", CLOCK), bankClient);
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    service.processPayment(validRequest());

    PostPaymentRequest differentPayload = validRequest();
    differentPayload.setAmount(999);

    assertThatThrownBy(() -> service.processPayment(differentPayload))
        .isInstanceOf(IdempotencyConflictException.class)
        .hasMessageContaining("idempotency_key");

    verify(bankClient, times(1)).processPayment(any());
  }

  @Test
  void requestWithDifferentIdempotencyKeyIsSentToBankAgain() {
    PaymentsRepository repository = new PaymentsRepository();
    PaymentGatewayService service = new PaymentGatewayService(
        repository, new PaymentValidator("GBP,USD,EUR", CLOCK), bankClient);
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    PostPaymentRequest secondRequest = validRequest();
    secondRequest.setIdempotencyKey("another-idempotency-key");

    PaymentProcessingResult first = service.processPayment(validRequest());
    PaymentProcessingResult second = service.processPayment(secondRequest);

    assertThat(first.idempotentReplay()).isFalse();
    assertThat(second.idempotentReplay()).isFalse();
    assertThat(second.payment().getId()).isNotEqualTo(first.payment().getId());
    verify(bankClient, times(2)).processPayment(any());
  }

  @Test
  void paymentCanBeRetrievedById() {
    PaymentData payment = new PaymentData();
    payment.setId(UUID.randomUUID());
    payment.setStatus(PaymentStatus.DECLINED);
    payment.setCardNumberLastFour("4321");
    payment.setExpiryMonth(12);
    payment.setExpiryYear(2030);
    payment.setCurrency("GBP");
    payment.setAmount(1050);
    when(paymentsRepository.get(payment.getId())).thenReturn(Optional.of(payment));

    GetPaymentResponse response = service().getPaymentById(payment.getId());

    assertThat(response.getId()).isEqualTo(payment.getId());
    assertThat(response.getStatus()).isEqualTo(PaymentStatus.DECLINED);
    assertThat(response.getCardNumberLastFour()).isEqualTo("4321");
    assertThat(response.getExpiryMonth()).isEqualTo(12);
    assertThat(response.getExpiryYear()).isEqualTo(2030);
    assertThat(response.getCurrency()).isEqualTo("GBP");
    assertThat(response.getAmount()).isEqualTo(1050);
  }

  @Test
  void unknownPaymentIdThrowsEventProcessingException() {
    UUID id = UUID.randomUUID();
    when(paymentsRepository.get(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service().getPaymentById(id))
        .isInstanceOf(EventProcessingException.class);
  }

  private PostPaymentRequest validRequest() {
    PostPaymentRequest request = new PostPaymentRequest();
    request.setCardNumber("1234567890123456");
    request.setExpiryMonth(12);
    request.setExpiryYear(YearMonth.now(CLOCK).getYear() + 1);
    request.setCurrency("GBP");
    request.setAmount(1050);
    request.setCvv("123");
    request.setIdempotencyKey("idempotency-key");
    return request;
  }
}
