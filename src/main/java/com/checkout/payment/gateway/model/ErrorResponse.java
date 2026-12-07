package com.checkout.payment.gateway.model;

import com.checkout.payment.gateway.enums.ErrorCode;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ErrorResponse {

  private final PaymentStatus status;
  private final ErrorCode code;
  private final String message;
  private final List<String> errors;

  public ErrorResponse(PaymentStatus status, ErrorCode code, String message, List<String> errors) {
    this.status = status;
    this.code = code;
    this.message = message;
    this.errors = errors == null ? List.of() : List.copyOf(errors);
  }

  public PaymentStatus getStatus() {
    return status;
  }

  public ErrorCode getCode() {
    return code;
  }

  public String getMessage() {
    return message;
  }

  public List<String> getErrors() {
    return errors;
  }

  @Override
  public String toString() {
    return "ErrorResponse{" +
        "status=" + status +
        ", code=" + code +
        ", message='" + message + '\'' +
        ", errors=" + errors +
        '}';
  }
}
