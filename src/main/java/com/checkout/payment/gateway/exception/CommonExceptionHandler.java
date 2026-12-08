package com.checkout.payment.gateway.exception;

import com.checkout.payment.gateway.enums.ErrorCode;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.ErrorResponse;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@ControllerAdvice
public class CommonExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(CommonExceptionHandler.class);

  @ExceptionHandler(EventProcessingException.class)
  public ResponseEntity<ErrorResponse> handleException(EventProcessingException ex) {
    LOG.error("Exception happened", ex);
    return new ResponseEntity<>(
        new ErrorResponse(null, ErrorCode.PAYMENT_NOT_FOUND,
            "Payment not found", List.of()),
        HttpStatus.NOT_FOUND);
  }

  @ExceptionHandler(InvalidPaymentException.class)
  public ResponseEntity<ErrorResponse> handleInvalidPayment(InvalidPaymentException ex) {
    LOG.info("Rejected payment request: {}", ex.getErrors());
    return new ResponseEntity<>(
        new ErrorResponse(PaymentStatus.REJECTED, ErrorCode.VALIDATION_ERROR,
            "Payment request is invalid", ex.getErrors()),
        HttpStatus.BAD_REQUEST);
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  public ResponseEntity<ErrorResponse> handleIdempotencyConflict(IdempotencyConflictException ex) {
    LOG.info("Rejected idempotency key conflict: {}", ex.getMessage());
    return new ResponseEntity<>(
        new ErrorResponse(PaymentStatus.REJECTED, ErrorCode.IDEMPOTENCY_KEY_CONFLICT,
            "Idempotency key has already been used with a different request",
            List.of(ex.getMessage())),
        HttpStatus.CONFLICT);
  }

  @ExceptionHandler(BankCommunicationException.class)
  public ResponseEntity<ErrorResponse> handleBankCommunication(BankCommunicationException ex) {
    LOG.error("Unable to process payment with the acquiring bank", ex);
    return new ResponseEntity<>(
        new ErrorResponse(null, ErrorCode.BANK_COMMUNICATION_ERROR,
            "Unable to process payment with the acquiring bank", List.of()),
        HttpStatus.BAD_GATEWAY);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ErrorResponse> handleUnreadableMessage(
      HttpMessageNotReadableException ex) {
    //amount = "1050"（stringAmountIsRejected）
    //amount = 10.50 （nonIntegerAmountIsRejected）
    //(Spring MVC binding phase)
    LOG.info("Rejected malformed payment request");
    return new ResponseEntity<>(
        new ErrorResponse(PaymentStatus.REJECTED, ErrorCode.MALFORMED_REQUEST,
            "Malformed request body",
            List.of("request body is malformed or contains invalid field types")),
        HttpStatus.BAD_REQUEST);
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
    //invalidPaymentIdReturnsBadRequest test cover
    return new ResponseEntity<>(
        new ErrorResponse(PaymentStatus.REJECTED, ErrorCode.INVALID_PAYMENT_ID,
            "Invalid payment id", List.of("id must be a valid UUID")),
        HttpStatus.BAD_REQUEST);
  }
}
