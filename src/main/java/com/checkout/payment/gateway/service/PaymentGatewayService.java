package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.client.BankClient;
import com.checkout.payment.gateway.client.BankPaymentRequest;
import com.checkout.payment.gateway.client.BankPaymentResponse;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.IdempotencyConflictException;
import com.checkout.payment.gateway.model.GetPaymentResponse;
import com.checkout.payment.gateway.model.PaymentData;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.validation.PaymentValidator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class PaymentGatewayService {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayService.class);

  private final PaymentsRepository paymentsRepository;
  private final PaymentValidator paymentValidator;
  private final BankClient bankClient;
  private final ConcurrentHashMap<String, Object> idempotencyLocks = new ConcurrentHashMap<>();

  public PaymentGatewayService(PaymentsRepository paymentsRepository,
      PaymentValidator paymentValidator, BankClient bankClient) {
    this.paymentsRepository = paymentsRepository;
    this.paymentValidator = paymentValidator;
    this.bankClient = bankClient;
  }

  public GetPaymentResponse getPaymentById(UUID id) {
    LOG.debug("Requesting access to payment with ID {}", id);
    PaymentData payment = paymentsRepository.get(id)
        .orElseThrow(() -> new EventProcessingException("Invalid ID"));
    return toGetPaymentResponse(payment);
  }

  public PaymentProcessingResult processPayment(PostPaymentRequest paymentRequest) {
    normalise(paymentRequest);
    paymentValidator.validate(paymentRequest);

    String idempotencyKey = paymentRequest.getIdempotencyKey();
    String requestFingerprint = fingerprint(paymentRequest);
    Optional<PaymentData> existing =
        paymentsRepository.getByIdempotencyKey(idempotencyKey);
    if (existing.isPresent()) {
      return returnExistingPayment(idempotencyKey, requestFingerprint, existing.get());
    }

    Object lock = idempotencyLocks.computeIfAbsent(idempotencyKey, key -> new Object());
    synchronized (lock) {
        // Re-check after acquiring the lock in case a concurrent request already stored it.
        existing = paymentsRepository.getByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
          return returnExistingPayment(idempotencyKey, requestFingerprint, existing.get());
        }

        BankPaymentResponse bankResponse =
            bankClient.processPayment(toBankRequest(paymentRequest));
        PaymentStatus status = Boolean.TRUE.equals(bankResponse.authorized())
            ? PaymentStatus.AUTHORIZED
            : PaymentStatus.DECLINED;

        PaymentData payment = toPaymentData(paymentRequest, status,
            bankResponse.bankAuthorizationCode(), requestFingerprint);
        paymentsRepository.add(payment);

        LOG.info("Payment {} processed with status {}", payment.getId(), status.getName());
        return new PaymentProcessingResult(toPostPaymentResponse(payment), false);

    }
  }

  private PaymentProcessingResult returnExistingPayment(String idempotencyKey,
      String requestFingerprint, PaymentData payment) {
    if (payment.getRequestFingerprint() != null
        && !payment.getRequestFingerprint().equals(requestFingerprint)) {
      throw new IdempotencyConflictException(
          "idempotency_key has already been used with a different request payload");
    }
    LOG.info("Idempotent replay for key {} returning existing payment {} with status {}",
        idempotencyKey, payment.getId(), payment.getStatus().getName());
    return new PaymentProcessingResult(toPostPaymentResponse(payment), true);
  }

  private void normalise(PostPaymentRequest request) {
    if (request == null) {
      return;
    }
    if (request.getCardNumber() != null) {
      request.setCardNumber(request.getCardNumber().trim());
    }
    if (request.getCurrency() != null) {
      request.setCurrency(request.getCurrency().trim().toUpperCase(Locale.ROOT));
    }
    if (request.getCvv() != null) {
      request.setCvv(request.getCvv().trim());
    }
    if (request.getIdempotencyKey() != null) {
      request.setIdempotencyKey(request.getIdempotencyKey().trim());
    }
  }

  private String fingerprint(PostPaymentRequest request) {
    String canonical = String.join("|",
        safe(request.getCardNumber()),
        String.valueOf(request.getExpiryMonth()),
        String.valueOf(request.getExpiryYear()),
        safe(request.getCurrency()),
        String.valueOf(request.getAmount()),
        safe(request.getCvv()));
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  private String safe(String value) {
    return value == null ? "" : value;
  }

  private BankPaymentRequest toBankRequest(PostPaymentRequest request) {
    String expiryDate = String.format("%02d/%d", request.getExpiryMonth(),
        request.getExpiryYear());

    return new BankPaymentRequest(
        request.getCardNumber(),
        expiryDate,
        request.getCurrency(),
        request.getAmount(),
        request.getCvv());
  }

  private PaymentData toPaymentData(PostPaymentRequest request, PaymentStatus status,
      String bankAuthorizationCode, String requestFingerprint) {
    String cardNumber = request.getCardNumber();

    PaymentData payment = new PaymentData();
    payment.setId(UUID.randomUUID());
    payment.setStatus(status);
    payment.setCardNumberLastFour(cardNumber.substring(cardNumber.length() - 4));
    payment.setExpiryMonth(request.getExpiryMonth());
    payment.setExpiryYear(request.getExpiryYear());
    payment.setCurrency(request.getCurrency());
    payment.setAmount(request.getAmount());
    payment.setBankAuthorizationCode(bankAuthorizationCode);
    payment.setIdempotencyKey(request.getIdempotencyKey());
    payment.setRequestFingerprint(requestFingerprint);
    return payment;
  }

  private PostPaymentResponse toPostPaymentResponse(PaymentData payment) {
    PostPaymentResponse response = new PostPaymentResponse();
    response.setId(payment.getId());
    response.setStatus(payment.getStatus());
    response.setCardNumberLastFour(payment.getCardNumberLastFour());
    response.setExpiryMonth(payment.getExpiryMonth());
    response.setExpiryYear(payment.getExpiryYear());
    response.setCurrency(payment.getCurrency());
    response.setAmount(payment.getAmount());
    return response;
  }

  private GetPaymentResponse toGetPaymentResponse(PaymentData payment) {
    GetPaymentResponse response = new GetPaymentResponse();
    response.setId(payment.getId());
    response.setStatus(payment.getStatus());
    response.setCardNumberLastFour(payment.getCardNumberLastFour());
    response.setExpiryMonth(payment.getExpiryMonth());
    response.setExpiryYear(payment.getExpiryYear());
    response.setCurrency(payment.getCurrency());
    response.setAmount(payment.getAmount());
    return response;
  }
}
