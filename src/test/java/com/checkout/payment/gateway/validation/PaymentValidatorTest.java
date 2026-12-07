package com.checkout.payment.gateway.validation;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.checkout.payment.gateway.exception.InvalidPaymentException;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PaymentValidatorTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2030-06-15T10:15:30Z"), ZoneOffset.UTC);
  private final PaymentValidator validator = new PaymentValidator("GBP,USD,EUR", CLOCK);

  @Test
  void validPaymentPassesValidation() {
    assertThatCode(() -> validator.validate(validRequest())).doesNotThrowAnyException();
  }

  @Test
  void cardNumberIsRequired() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber(null);

    assertRejected(request, "card_number is required");
  }

  @Test
  void cardNumberMustBeBetween14And19Characters() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber("1234567890123");

    assertRejected(request, "card_number must be between 14 and 19 characters long");
  }

  @Test
  void cardNumberMustOnlyContainDigits() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber("12345678901234a");

    assertRejected(request, "card_number must only contain numeric characters");
  }

  @Test
  void expiryMonthMustBeBetween1And12() {
    PostPaymentRequest request = validRequest();
    request.setExpiryMonth(13);

    assertRejected(request, "expiry_month must be between 1 and 12");
  }

  @Test
  void expiryDateInThePastIsRejected() {
    PostPaymentRequest request = validRequest();
    YearMonth previousMonth = YearMonth.now(CLOCK).minusMonths(1);
    request.setExpiryMonth(previousMonth.getMonthValue());
    request.setExpiryYear(previousMonth.getYear());

    assertRejected(request, "expiry date must be in the future");
  }

  @Test
  void paymentExpiringInTheCurrentMonthIsRejected() {
    PostPaymentRequest request = validRequest();
    YearMonth currentMonth = YearMonth.now(CLOCK);
    request.setExpiryMonth(currentMonth.getMonthValue());
    request.setExpiryYear(currentMonth.getYear());

    assertRejected(request, "expiry date must be in the future");
  }

  @Test
  void paymentExpiringNextMonthIsAccepted() {
    PostPaymentRequest request = validRequest();
    YearMonth nextMonth = YearMonth.now(CLOCK).plusMonths(1);
    request.setExpiryMonth(nextMonth.getMonthValue());
    request.setExpiryYear(nextMonth.getYear());

    assertThatCode(() -> validator.validate(request)).doesNotThrowAnyException();
  }

  @Test
  void expiryIsEvaluatedAgainstInjectedClock() {
    PostPaymentRequest request = validRequest();
    // The fixed clock is June 2030, so May 2030 is in the past even though a real
    // system clock in 2026 would consider it valid.
    request.setExpiryMonth(5);
    request.setExpiryYear(2030);

    assertRejected(request, "expiry date must be in the future");
  }

  @Test
  void cardNumberAtLengthBoundariesIsAccepted() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber("12345678901234");
    assertThatCode(() -> validator.validate(request)).doesNotThrowAnyException();

    request.setCardNumber("1234567890123456789");
    assertThatCode(() -> validator.validate(request)).doesNotThrowAnyException();
  }

  @Test
  void fourDigitCvvIsAccepted() {
    PostPaymentRequest request = validRequest();
    request.setCvv("1234");

    assertThatCode(() -> validator.validate(request)).doesNotThrowAnyException();
  }

  @Test
  void negativeAmountIsRejected() {
    PostPaymentRequest request = validRequest();
    request.setAmount(-1);

    assertRejected(request, "amount must be greater than or equal to 0");
  }

  @Test
  void blankCardNumberIsRejectedAsRequired() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber("   ");

    assertRejected(request, "card_number is required");
  }

  @Test
  void currencyMustBeThreeCharacters() {
    PostPaymentRequest request = validRequest();
    request.setCurrency("GB");

    assertRejected(request, "currency must be 3 characters long");
  }

  @Test
  void currencyMustBeSupported() {
    PostPaymentRequest request = validRequest();
    request.setCurrency("JPY");

    assertRejected(request, "currency must be one of");
  }

  @Test
  void zeroAmountIsAccepted() {
    PostPaymentRequest request = validRequest();
    request.setAmount(0);

    assertThatCode(() -> validator.validate(request)).doesNotThrowAnyException();
  }

  @Test
  void cvvMustBeThreeOrFourCharacters() {
    PostPaymentRequest request = validRequest();
    request.setCvv("12");

    assertRejected(request, "cvv must be between 3 and 4 characters long");
  }

  @Test
  void cvvMustOnlyContainDigits() {
    PostPaymentRequest request = validRequest();
    request.setCvv("12a");

    assertRejected(request, "cvv must only contain numeric characters");
  }

  @Test
  void configuredCurrenciesAreUsed() {
    PaymentValidator configuredValidator = new PaymentValidator("AUD,CAD,CHF", CLOCK);
    PostPaymentRequest request = validRequest();
    request.setCurrency("AUD");

    assertThatCode(() -> configuredValidator.validate(request)).doesNotThrowAnyException();

    request.setCurrency("GBP");
    assertThatThrownBy(() -> configuredValidator.validate(request))
        .isInstanceOf(InvalidPaymentException.class)
        .satisfies(ex -> org.assertj.core.api.Assertions
            .assertThat(((InvalidPaymentException) ex).getErrors())
            .contains("currency must be one of AUD, CAD, CHF"));
  }

  @Test
  void moreThanThreeConfiguredCurrenciesIsRejected() {
    assertThatThrownBy(() -> new PaymentValidator("GBP,USD,EUR,JPY", CLOCK))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("at most 3");
  }

  @Test
  void nonIsoCurrencyConfigurationIsRejected() {
    assertThatThrownBy(() -> new PaymentValidator("ABC,USD,EUR", CLOCK))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ISO 4217");
  }

  @Test
  void idempotencyKeyIsRequired() {
    PostPaymentRequest request = validRequest();
    request.setIdempotencyKey(null);

    assertRejected(request, "idempotency_key is required");
  }

  @Test
  void blankIdempotencyKeyIsRejectedAsRequired() {
    PostPaymentRequest request = validRequest();
    request.setIdempotencyKey("   ");

    assertRejected(request, "idempotency_key is required");
  }

  @Test
  void idempotencyKeyMustNotExceed255Characters() {
    PostPaymentRequest request = validRequest();
    request.setIdempotencyKey("a".repeat(256));

    assertRejected(request, "idempotency_key must be at most 255 characters long");
  }

  @Test
  void multipleErrorsAreReportedTogether() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber(null);
    request.setCurrency(null);
    request.setCvv(null);

    assertThatThrownBy(() -> validator.validate(request))
        .isInstanceOf(InvalidPaymentException.class)
        .satisfies(ex -> org.assertj.core.api.Assertions
            .assertThat(((InvalidPaymentException) ex).getErrors())
            .containsExactly("card_number is required", "currency is required", "cvv is required"));
  }

  private void assertRejected(PostPaymentRequest request, String expectedError) {
    assertThatThrownBy(() -> validator.validate(request))
        .isInstanceOf(InvalidPaymentException.class)
        .satisfies(ex -> org.assertj.core.api.Assertions
            .assertThat(((InvalidPaymentException) ex).getErrors())
            .anyMatch(error -> error.startsWith(expectedError)));
  }

  private PostPaymentRequest validRequest() {
    PostPaymentRequest request = new PostPaymentRequest();
    request.setCardNumber("1234567890123456");
    request.setExpiryMonth(12);
    request.setExpiryYear(YearMonth.now(CLOCK).getYear() + 1);
    request.setCurrency("GBP");
    request.setAmount(100);
    request.setCvv("123");
    request.setIdempotencyKey("idempotency-key");
    return request;
  }
}
