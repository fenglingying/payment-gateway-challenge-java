package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.client.BankClient;
import com.checkout.payment.gateway.client.BankPaymentResponse;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.exception.BankCommunicationException;
import com.checkout.payment.gateway.model.PaymentData;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.jayway.jsonpath.JsonPath;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentGatewayControllerTest {

  @Autowired
  private MockMvc mvc;
  @Autowired
  private PaymentsRepository paymentsRepository;
  @MockBean
  private BankClient bankClient;

  @BeforeEach
  void clearPayments() {
    paymentsRepository.clear();
  }

  @Test
  void whenPaymentWithIdExistThenCorrectPaymentIsReturned() throws Exception {
    PaymentData payment = new PaymentData();
    payment.setId(UUID.randomUUID());
    payment.setAmount(10);
    payment.setCurrency("USD");
    payment.setStatus(PaymentStatus.AUTHORIZED);
    payment.setExpiryMonth(12);
    payment.setExpiryYear(2024);
    payment.setCardNumberLastFour("4321");

    paymentsRepository.add(payment);

    mvc.perform(MockMvcRequestBuilders.get("/payment/" + payment.getId()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value(payment.getStatus().getName()))
        .andExpect(jsonPath("$.card_number_last_four").value(payment.getCardNumberLastFour()))
        .andExpect(jsonPath("$.expiry_month").value(payment.getExpiryMonth()))
        .andExpect(jsonPath("$.expiry_year").value(payment.getExpiryYear()))
        .andExpect(jsonPath("$.currency").value(payment.getCurrency()))
        .andExpect(jsonPath("$.amount").value(payment.getAmount()));
  }

  @Test
  void whenPaymentWithIdDoesNotExistThen404IsReturned() throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/payment/" + UUID.randomUUID()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.status").doesNotExist())
        .andExpect(jsonPath("$.code").value("PAYMENT_NOT_FOUND"))
        .andExpect(jsonPath("$.message").value("Payment not found"))
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors").isEmpty());
  }

  @Test
  void invalidPaymentIdReturnsBadRequest() throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/payment/not-a-uuid"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("INVALID_PAYMENT_ID"))
        .andExpect(jsonPath("$.message").value("Invalid payment id"))
        .andExpect(jsonPath("$.errors").isArray());
  }

  @Test
  void missingRequestBodyIsRejected() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
        .andExpect(jsonPath("$.message").value("Malformed request body"))
        .andExpect(jsonPath("$.errors").isArray());

    verify(bankClient, never()).processPayment(any());
  }

  @Test
  void stringAmountIsRejected() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "card_number": "1234567890123451",
                  "expiry_month": 12,
                  "expiry_year": 2030,
                  "currency": "GBP",
                  "amount": "1050",
                  "cvv": "123"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
        .andExpect(jsonPath("$.message").value("Malformed request body"));

    verify(bankClient, never()).processPayment(any());
  }

  @Test
  void authorizedPaymentIsCreatedAndCanBeRetrieved() throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    MvcResult result = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123451")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").isNotEmpty())
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.card_number_last_four").value("3451"))
        .andExpect(jsonPath("$.expiry_month").value(12))
        .andExpect(jsonPath("$.expiry_year").value(YearMonth.now().getYear() + 1))
        .andExpect(jsonPath("$.currency").value("GBP"))
        .andExpect(jsonPath("$.amount").value(1050))
        .andExpect(jsonPath("$.cardNumber").doesNotExist())
        .andExpect(jsonPath("$.cvv").doesNotExist())
        .andExpect(jsonPath("$.bankAuthorizationCode").doesNotExist())
        .andExpect(jsonPath("$.cardNumberLastFour").doesNotExist())
        .andExpect(jsonPath("$.expiryMonth").doesNotExist())
        .andExpect(jsonPath("$.expiryYear").doesNotExist())
        .andReturn();

    String id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");

    assertThat(paymentsRepository.get(UUID.fromString(id)).orElseThrow().getBankAuthorizationCode())
        .isEqualTo("authorization-code");

    mvc.perform(MockMvcRequestBuilders.get("/payment/" + id))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id))
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.card_number_last_four").value("3451"))
        .andExpect(jsonPath("$.bankAuthorizationCode").doesNotExist());
  }

  @Test
  void duplicateRequestWithSameIdempotencyKeyReturnsStoredPaymentWithoutCallingBankAgain()
      throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    MvcResult first = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123451")))
        .andExpect(status().isCreated())
        .andReturn();

    MvcResult second = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123451")))
        .andExpect(status().isOk())
        .andReturn();

    String firstId = JsonPath.read(first.getResponse().getContentAsString(), "$.id");
    String secondId = JsonPath.read(second.getResponse().getContentAsString(), "$.id");
    assertThat(secondId).isEqualTo(firstId);
    verify(bankClient, times(1)).processPayment(any());
  }

  @Test
  void duplicateRequestWithSameIdempotencyKeyButDifferentPayloadReturnsConflict()
      throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123451")))
        .andExpect(status().isCreated());

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(String.format("""
                {
                  "card_number": "1234567890123451",
                  "expiry_month": 12,
                  "expiry_year": %d,
                  "currency": "GBP",
                  "amount": 999,
                  "cvv": "123",
                  "idempotency_key": "test-idempotency-key"
                }
                """, YearMonth.now().getYear() + 1)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"))
        .andExpect(jsonPath("$.message")
            .value("Idempotency key has already been used with a different request"))
        .andExpect(jsonPath("$.errors[0]")
            .value("idempotency_key has already been used with a different request payload"));

    verify(bankClient, times(1)).processPayment(any());
  }

  @Test
  void missingIdempotencyKeyIsRejectedWithoutCallingTheBank() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "card_number": "1234567890123451",
                  "expiry_month": 12,
                  "expiry_year": 2030,
                  "currency": "GBP",
                  "amount": 1050,
                  "cvv": "123"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[0]").value("idempotency_key is required"));

    verify(bankClient, never()).processPayment(any());
  }

  @Test
  void leadingZeroLastFourIsReturnedAsString() throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "authorization-code"));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890120123")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.card_number_last_four").value("0123"));
  }

  @Test
  void declinedPaymentIsCreatedWithDeclinedStatus() throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(false, ""));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123452")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Declined"));
  }

  @Test
  void invalidPaymentIsRejectedWithoutCallingTheBank() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.message").value("Payment request is invalid"))
        .andExpect(jsonPath("$.errors[0]")
            .value("card_number must be between 14 and 19 characters long"));

    verify(bankClient, never()).processPayment(any());
  }

  @Test
  void missingFieldsAreRejected() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors").isArray());

    verify(bankClient, never()).processPayment(any());
  }

  @Test
  void nonIntegerAmountIsRejected() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "card_number": "1234567890123451",
                  "expiry_month": 12,
                  "expiry_year": 2030,
                  "currency": "GBP",
                  "amount": 10.50,
                  "cvv": "123"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));

    verify(bankClient, never()).processPayment(any());
  }

  @Test
  void bankFailureReturnsBadGateway() throws Exception {
    when(bankClient.processPayment(any()))
        .thenThrow(new BankCommunicationException("Bank unavailable"));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123451")))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.status").doesNotExist())
        .andExpect(jsonPath("$.code").value("BANK_COMMUNICATION_ERROR"))
        .andExpect(jsonPath("$.message")
            .value("Unable to process payment with the acquiring bank"))
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors").isEmpty());
  }

  @Test
  void cardEndingWithOddNumberReturnsAuthorized() throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(true, "auth-code-odd"));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123451")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.card_number_last_four").value("3451"));
  }

  @Test
  void cardEndingWithEvenNumberReturnsDeclined() throws Exception {
    when(bankClient.processPayment(any()))
        .thenReturn(new BankPaymentResponse(false, ""));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123452")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Declined"))
        .andExpect(jsonPath("$.card_number_last_four").value("3452"));
  }

  @Test
  void cardEndingWithZeroReturnsBadGatewayWhenBankFails() throws Exception {
    when(bankClient.processPayment(any()))
        .thenThrow(new BankCommunicationException("Bank unavailable"));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validPaymentJson("1234567890123450")))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("BANK_COMMUNICATION_ERROR"))
        .andExpect(jsonPath("$.message")
            .value("Unable to process payment with the acquiring bank"));
  }

  private String validPaymentJson(String cardNumber) {
    return String.format("""
        {
          "card_number": "%s",
          "expiry_month": 12,
          "expiry_year": %d,
          "currency": "GBP",
          "amount": 1050,
          "cvv": "123",
          "idempotency_key": "test-idempotency-key"
        }
        """, cardNumber, YearMonth.now().getYear() + 1);
  }
}
