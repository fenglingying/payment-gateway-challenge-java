package com.checkout.payment.gateway.client;

import com.checkout.payment.gateway.exception.BankCommunicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

@Component
public class BankClient {

  private static final Logger LOG = LoggerFactory.getLogger(BankClient.class);

  private final RestTemplate restTemplate;
  private final String bankUrl;

  public BankClient(RestTemplate restTemplate, @Value("${bank.url}") String bankUrl) {
    this.restTemplate = restTemplate;
    this.bankUrl = bankUrl;
  }

  public BankPaymentResponse processPayment(BankPaymentRequest request) {
    try {
      ResponseEntity<BankPaymentResponse> response =
          restTemplate.postForEntity(bankUrl, request, BankPaymentResponse.class);
      BankPaymentResponse body = response.getBody();

      if (body == null || body.authorized() == null) {
        throw new BankCommunicationException("Acquiring bank returned an invalid response");
      }

      LOG.debug("Acquiring bank responded with HTTP {}", response.getStatusCode().value());
      return body;
    } catch (RestClientException ex) {
      LOG.error("Unable to communicate with the acquiring bank", ex);
      throw new BankCommunicationException(
          "Unable to process payment with the acquiring bank", ex);
    }
  }
}
