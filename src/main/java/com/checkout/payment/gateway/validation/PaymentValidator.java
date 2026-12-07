package com.checkout.payment.gateway.validation;

import com.checkout.payment.gateway.exception.InvalidPaymentException;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PaymentValidator {

  private static final Pattern DIGITS = Pattern.compile("\\d+");
  private static final int MAX_SUPPORTED_CURRENCIES = 3;

  private final List<String> supportedCurrencies;
  private final Clock clock;

  public PaymentValidator(
      @Value("${payment.currencies:GBP,USD,EUR}") String supportedCurrencies,
      Clock clock) {
    this.supportedCurrencies = parseSupportedCurrencies(supportedCurrencies);
    this.clock = clock;
  }

  public void validate(PostPaymentRequest request) {
    if (request == null) {
      throw new InvalidPaymentException(List.of("request body is required"));
    }

    List<String> errors = new ArrayList<>();
    validateCardNumber(request.getCardNumber(), errors);
    validateExpiryDate(request.getExpiryMonth(), request.getExpiryYear(), errors);
    validateCurrency(request.getCurrency(), errors);
    validateAmount(request.getAmount(), errors);
    validateCvv(request.getCvv(), errors);
    validateIdempotencyKey(request.getIdempotencyKey(), errors);

    if (!errors.isEmpty()) {
      throw new InvalidPaymentException(errors);
    }
  }

  private void validateCardNumber(String cardNumber, List<String> errors) {
    if (isBlank(cardNumber)) {
      errors.add("card_number is required");
    } else if (cardNumber.length() < 14 || cardNumber.length() > 19) {
      errors.add("card_number must be between 14 and 19 characters long");
    } else if (!DIGITS.matcher(cardNumber).matches()) {
      errors.add("card_number must only contain numeric characters");
    }
  }

  private void validateExpiryDate(Integer expiryMonth, Integer expiryYear, List<String> errors) {
    boolean monthIsValid = true;

    if (expiryMonth == null) {
      errors.add("expiry_month is required");
      monthIsValid = false;
    } else if (expiryMonth < 1 || expiryMonth > 12) {
      errors.add("expiry_month must be between 1 and 12");
      monthIsValid = false;
    }

    if (expiryYear == null) {
      errors.add("expiry_year is required");
    }

    if (monthIsValid && expiryYear != null) {
      try {
        YearMonth expiry = YearMonth.of(expiryYear, expiryMonth);
        if (!expiry.isAfter(YearMonth.now(clock))) {
          errors.add("expiry date must be in the future");
        }
      } catch (DateTimeException ex) {
        errors.add("expiry_year is invalid");
      }
    }
  }

  private void validateCurrency(String currency, List<String> errors) {
    if (isBlank(currency)) {
      errors.add("currency is required");
    } else if (currency.length() != 3) {
      errors.add("currency must be 3 characters long");
    } else if (!supportedCurrencies.contains(currency.toUpperCase(Locale.ROOT))) {
      errors.add("currency must be one of " + String.join(", ", supportedCurrencies));
    }
  }

  private void validateAmount(Integer amount, List<String> errors) {
    if (amount == null) {
      errors.add("amount is required");
    } else if (amount < 0) {
      errors.add("amount must be greater than or equal to 0");
    }
  }

  private void validateCvv(String cvv, List<String> errors) {
    if (isBlank(cvv)) {
      errors.add("cvv is required");
    } else if (cvv.length() < 3 || cvv.length() > 4) {
      errors.add("cvv must be between 3 and 4 characters long");
    } else if (!DIGITS.matcher(cvv).matches()) {
      errors.add("cvv must only contain numeric characters");
    }
  }

  private void validateIdempotencyKey(String idempotencyKey, List<String> errors) {
    if (isBlank(idempotencyKey)) {
      errors.add("idempotency_key is required");
    } else if (idempotencyKey.length() > 255) {
      errors.add("idempotency_key must be at most 255 characters long");
    }
  }

  private static List<String> parseSupportedCurrencies(String value) {
    if (isBlank(value)) {
      throw new IllegalArgumentException("payment.currencies must not be empty");
    }

    List<String> currencies = Arrays.stream(value.split(","))
        .map(String::trim)
        .filter(currency -> !currency.isEmpty())
        .map(currency -> currency.toUpperCase(Locale.ROOT))
        .distinct()
        .toList();

    if (currencies.isEmpty()) {
      throw new IllegalArgumentException("payment.currencies must contain at least one code");
    }

    if (currencies.size() > MAX_SUPPORTED_CURRENCIES) {
      throw new IllegalArgumentException(
          "payment.currencies must contain at most " + MAX_SUPPORTED_CURRENCIES + " codes");
    }

    for (String currency : currencies) {
      if (currency.length() != 3
          || !currency.chars().allMatch(character -> character >= 'A' && character <= 'Z')) {
        throw new IllegalArgumentException(
            "payment.currencies entries must be 3-letter ISO codes: " + currency);
      }
      try {
        Currency.getInstance(currency);
      } catch (IllegalArgumentException ex) {
        throw new IllegalArgumentException(
            "payment.currencies entries must be valid ISO 4217 codes: " + currency, ex);
      }
    }

    return currencies;
  }

  private static boolean isBlank(String value) {
    return value == null || value.trim().isEmpty();
  }
}
