# Payment Gateway — Design Notes

## Overview

A Spring Boot REST API that validates card payment requests, forwards valid requests to a
simulated acquiring bank, stores the outcome in memory, and exposes the payment for later
retrieval.

```
Merchant -> Payment Gateway -> Bank Simulator (Mountebank)
                  |
             In-memory store
```

## API

### Process a payment

`POST /payment`

```json
{
  "card_number": "1234567890123451",
  "expiry_month": 12,
  "expiry_year": 2030,
  "currency": "GBP",
  "amount": 1050,
  "cvv": "123",
  "idempotency_key": "merchant-order-123"
}
```

`idempotency_key` is required and uniquely identifies the payment attempt. If a payment with
the same key has already been processed, the gateway returns the stored payment immediately
(`200 OK`, same `id`) without calling the acquiring bank again. A new payment returns
`201 Created`. Concurrent retries with the same key are serialised so the bank is called at most
once.

Successful response: `201 Created`

```json
{
  "id": "ca15a082-67ff-4cb5-b6c7-155a79e431d8",
  "status": "Authorized",
  "card_number_last_four": "3451",
  "expiry_month": 12,
  "expiry_year": 2030,
  "currency": "GBP",
  "amount": 1050
}
```

Response fields use the same snake_case convention as the request. `status` is `Authorized` or
`Declined`, based on the acquiring bank's response.

Invalid requests return `400 Bad Request` and never reach the bank:

```json
{
  "status": "Rejected",
  "code": "VALIDATION_ERROR",
  "message": "Payment request is invalid",
  "errors": ["card_number must be between 14 and 19 characters long"]
}
```

All handled error responses share the same shape: `code`, `message`, and `errors`; validation
errors also include `status`. `errors` is always an array and is empty when there are no
field-level details. `404` and `502` omit `status` because they are not payment outcomes; `code`
distinguishes them.

| HTTP | `status` | `code` |
|---|---|---|
| 400 | `Rejected` | `VALIDATION_ERROR`, `MALFORMED_REQUEST`, `INVALID_PAYMENT_ID` |
| 404 | omitted | `PAYMENT_NOT_FOUND` |
| 502 | omitted | `BANK_COMMUNICATION_ERROR` |

If the bank cannot be reached, or returns an unexpected server error, the gateway returns
`502 Bad Gateway` with code `BANK_COMMUNICATION_ERROR`. No payment record is stored in that case,
because the gateway has no confirmed outcome to persist.

### Retrieve a payment

`GET /payment/{id}`

Returns `200 OK` with the same public fields as the create response via `GetPaymentResponse`. An
unknown id returns `404 Not Found` with code `PAYMENT_NOT_FOUND` and message `Payment not found`;
`status` is omitted because this is not a payment outcome.

## Validation rules

| Field | Rule |
|---|---|
| `card_number` | Required, 14–19 characters, digits only |
| `expiry_month` | Required, 1–12 |
| `expiry_year` | Required; month/year combination must be after the current month |
| `currency` | Required, exactly 3 characters, one of the configured ISO codes (default `GBP`, `USD`, `EUR`; max 3) |
| `amount` | Required, non-negative integer in minor currency units |
| `cvv` | Required, 3–4 characters, digits only |
| `idempotency_key` | Required, non-blank, at most 255 characters |

All validation errors are collected and returned together so a merchant can fix the request in
one round trip.

## Design considerations

- **Only non-sensitive payment metadata is stored.** The full card number and CVV are never
  persisted or logged; only the last four digits are kept as a string so leading zeros survive.
  The bank request necessarily contains the full card number because that is the acquiring bank
  contract, but it is not written to storage or logs.
- **API DTO and stored data are separate.** `PostPaymentResponse` and `GetPaymentResponse` are the
  HTTP representations for the create and retrieve endpoints, while `PaymentData` is the in-memory
  storage model that also holds `bankAuthorizationCode` and `idempotencyKey`. The service maps
  between them, so internal fields never leak into JSON.
- **Authorization code is persisted, not exposed.** The acquiring bank's `authorization_code` is
  stored as `bankAuthorizationCode` for reconciliation, but it is deliberately excluded from the
  public API response.
- **Clear separation of concerns.** The controller handles HTTP, the validator owns request
  rules, the service orchestrates validation/bank/persistence, and `BankClient` isolates the
  acquiring-bank protocol.
- **One status enum.** `PaymentStatus` holds `Authorized`, `Declined`, and `Rejected`. Validation
  failures reuse `Rejected`; `404` and `502` omit `status` and rely on `code`, because they are
  not payment outcomes. `Authorized` and `Declined` are bank outcomes and are stored.
- **Bank failures have an ambiguous outcome.** Timeouts, connection errors and unexpected bank
  responses produce `502` and are not stored, because the gateway never received a definitive
  authorization result. Not storing the payment does **not** make a retry inherently safe: the bank
  may already have authorized the payment and only the response was lost. The local
  `idempotency_key` index only deduplicates requests whose outcome was stored; it cannot resolve a
  request whose response was lost. Truly safe handling requires bank-side idempotency (the key is
  sent to an acquiring bank that deduplicates on it) or persisting an in-flight/unknown outcome and
  reconciling with the bank before retrying. Otherwise a retry with a new key can create a new
  payment and potentially double-charge the customer.
- **Idempotent retries.** The in-memory store is keyed by payment id and searched by
  `idempotency_key`, so a retry returns the original result without a second bank call. Per-key
  locks prevent concurrent duplicates from both reaching the bank.
- **In-memory repository.** `PaymentsRepository` stores `PaymentData` in a `ConcurrentHashMap`
  as the test double allowed by the exercise. Data is lost on restart and is not shared between
  instances.
- **Configurable bank URL.** `bank.url` defaults to `http://localhost:8080/payments` and can be
  overridden with the `BANK_URL` environment variable.
- **Configurable currencies.** `payment.currencies` defaults to `GBP,USD,EUR` and can be
  overridden with the `PAYMENT_CURRENCIES` environment variable. It accepts a comma-separated
  list of up to three valid ISO 4217 codes; invalid configuration fails fast at startup.
- **Expiry semantics.** The month/year combination must be strictly after the current month,
  matching the requirement's "must be in the future" wording.
- **Injectable clock.** `PaymentValidator` receives a `java.time.Clock`; production uses
  `Clock.systemDefaultZone()` while the validator and service unit tests use a fixed clock, so
  month-boundary behaviour is deterministic and not tied to the machine running the tests.
- **Strict numeric JSON types.** Numeric fields must be sent as JSON numbers; scalar coercion is
  disabled so a string amount is rejected.
- **Currency scope.** The assessment caps the number of supported ISO currency codes at three but
  does not mandate which ones; `payment.currencies` makes that choice configurable.

## Assumptions and non-goals

- No merchant authentication/authorisation, refunds, or partial captures.
- `idempotency_key` is an additional design beyond the assessment, not one of its required
  request fields; this API nevertheless requires it so retries are safe while the process lives.
- Idempotency is keyed only by `idempotency_key`; the stored payment is returned even if other
  fields differ. Idempotency records live in the in-memory repository and are lost on restart.
- Zero-value payments are accepted; negative amounts are rejected.
- No Luhn check; the requirements only specify length and numeric format.
- No real database, message queue, or distributed locking. The in-memory store is sufficient for
  this exercise.
- The bank simulator is the source of truth for authorization decisions. Its card-number rules
  are used only for manual testing.
- Amounts are integers in the minor currency unit; decimal amounts are rejected at the HTTP
  boundary.

## Testing

`./gradlew test` covers:

- validation rules, including boundary and multi-error cases;
- expiry handling against a fixed `Clock`, so month-boundary behaviour is reproducible;
- service orchestration, status mapping, normalisation, leading-zero suffixes, and persistence;
- bank request/response mapping, empty/invalid responses, and bank-failure handling;
- controller endpoints, including rejected requests, strict JSON types, retrieval, response
  masking, and idempotent replay.

Tests mock the bank, so they run without Docker.
