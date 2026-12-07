package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.model.PostPaymentResponse;

public record PaymentProcessingResult(PostPaymentResponse payment, boolean idempotentReplay) {
}
