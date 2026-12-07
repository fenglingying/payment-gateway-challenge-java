# Instructions for candidates

This is the Java version of the Payment Gateway challenge. If you haven't already read this [README.md](https://github.com/cko-recruitment/) on the details of this exercise, please do so now.

## Requirements
- JDK 17
- Docker

## Template structure

src/ - A skeleton SpringBoot Application

src/test/ - Some simple JUnit tests

imposters/ - contains the bank simulator configuration. Don't change this

.editorconfig - don't change this. It ensures a consistent set of rules for submissions when reformatting code

docker-compose.yml - configures the bank simulator


## Demo note: idempotency_key

`idempotency_key` is **not** one of the fields required by the assessment. It is an additional
design in this solution and is **required** by this API. Always include it when calling
`POST /payment`; the complete curl example below shows the expected request.

## API Documentation
For documentation openAPI is included, and it can be found under the following url: **http://localhost:8090/swagger-ui/index.html**

**Feel free to change the structure of the solution, use a different library etc.**

## Running the solution

Start the bank simulator:

```bash
docker compose up -d
```

Run the gateway (uses port 8090):

```bash
./gradlew bootRun
```

Process a payment:

```bash
curl -X POST http://localhost:8090/payment \
  -H "Content-Type: application/json" \
  -d '{
    "card_number": "1234567890123451",
    "expiry_month": 12,
    "expiry_year": 2030,
    "currency": "GBP",
    "amount": 1050,
    "cvv": "123",
    "idempotency_key": "merchant-order-123"
  }'
```

Retrieve it using the returned id:

```bash
curl http://localhost:8090/payment/{id}
```

Run the tests (no Docker required):

```bash
./gradlew test
```

Design decisions and assumptions are documented in [DESIGN.md](DESIGN.md).
