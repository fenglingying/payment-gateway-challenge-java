package com.checkout.payment.gateway.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.checkout.payment.gateway.exception.BankCommunicationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

class BankClientTest {

  private static final String BANK_URL = "http://localhost:8080/payments";

  private MockRestServiceServer server;
  private BankClient bankClient;

  @BeforeEach
  void setUp() {
    RestTemplate restTemplate = new RestTemplate();
    server = MockRestServiceServer.bindTo(restTemplate).build();
    bankClient = new BankClient(restTemplate, BANK_URL);
  }

  @Test
  void authorizedResponseIsMapped() {
    server.expect(requestTo(BANK_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().json("""
            {
              "card_number": "1234567890123456",
              "expiry_date": "12/2030",
              "currency": "GBP",
              "amount": 1050,
              "cvv": "123"
            }
            """))
        .andRespond(withSuccess("""
            {"authorized": true, "authorization_code": "abc"}
            """, MediaType.APPLICATION_JSON));

    BankPaymentResponse response = bankClient.processPayment(bankRequest());

    assertThat(response.authorized()).isTrue();
    assertThat(response.bankAuthorizationCode()).isEqualTo("abc");
    server.verify();
  }

  @Test
  void declinedResponseIsMapped() {
    server.expect(requestTo(BANK_URL))
        .andRespond(withSuccess("""
            {"authorized": false, "authorization_code": ""}
            """, MediaType.APPLICATION_JSON));

    BankPaymentResponse response = bankClient.processPayment(bankRequest());

    assertThat(response.authorized()).isFalse();
    server.verify();
  }

  @Test
  void bankErrorIsTranslatedToBankCommunicationException() {
    server.expect(requestTo(BANK_URL)).andRespond(withServerError());

    assertThatThrownBy(() -> bankClient.processPayment(bankRequest()))
        .isInstanceOf(BankCommunicationException.class);
  }

  @Test
  void serviceUnavailableIsTranslatedToBankCommunicationException() {
    server.expect(requestTo(BANK_URL))
        .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

    assertThatThrownBy(() -> bankClient.processPayment(bankRequest()))
        .isInstanceOf(BankCommunicationException.class);
  }

  @Test
  void emptyResponseBodyIsTranslatedToBankCommunicationException() {
    server.expect(requestTo(BANK_URL))
        .andRespond(withSuccess("", MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> bankClient.processPayment(bankRequest()))
        .isInstanceOf(BankCommunicationException.class);
  }

  @Test
  void responseWithoutAuthorizedFlagIsTranslatedToBankCommunicationException() {
    server.expect(requestTo(BANK_URL))
        .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> bankClient.processPayment(bankRequest()))
        .isInstanceOf(BankCommunicationException.class);
  }

  @Test
  void requestToStringMasksSensitiveData() {
    String text = bankRequest().toString();

    assertThat(text)
        .doesNotContain("1234567890123456")
        .doesNotContain("123")
        .contains("****")
        .contains("***");
  }

  private BankPaymentRequest bankRequest() {
    return new BankPaymentRequest("1234567890123456", "12/2030", "GBP", 1050, "123");
  }
}
