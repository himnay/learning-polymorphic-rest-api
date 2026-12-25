# <span style="color:hsl(289,80%,58%)">Learning Polymorphic REST APIs</span>

<img src="image/spring-logo.png" alt="Spring" width="80"/>

One endpoint that accepts several kinds of payment, each with its own fields and rules. This project shows how to build that with Jackson, Bean Validation and OpenAPI, so that a wrong request always gets a clear answer.

<a id="table-of-contents"></a>
## <span style="color:hsl(67,80%,50%)"><a name="h-00-table-of-contents"><img src="images/icons/heading/README/00-table-of-contents.svg" height="36" align="middle" alt="Table of contents"></a></span>

1. 💡 [The problem](#1-the-problem)
2. 🧭 [The idea: let the request say what it is](#2-the-idea)
3. 🏗️ [How is it built?](#3-how-is-it-built)
4. ⚠️ [What happens to a wrong request?](#4-wrong-requests)
5. 🌐 [How does the client learn the rules?](#5-openapi)
6. 🔐 [Why never put class names in the JSON?](#6-security)
7. ➕ [How do you add a payment type?](#7-adding-a-type)
8. 🧪 [Running and testing](#8-running-and-testing)
9. 📚 [Further reading](#9-further-reading)

<a id="1-the-problem"></a>
## <span style="color:hsl(204,80%,58%)">1. 💡 <a name="h-01-the-problem"><img src="images/icons/heading/README/01-the-problem.svg" height="36" align="middle" alt="The problem"></a></span>

A shop accepts cards, UPI (instant bank transfer in India) and net banking. A card payment needs a card number and a CVV. A UPI payment needs an address like `user@upi`. Net banking needs a bank code.

How should `POST /payments` accept all three? The obvious answers each have a drawback:

| Design | Drawback |
|---|---|
| One class with all fields, each optional | Nothing says which fields belong together. You check that by hand, with a growing chain of `if`s |
| One endpoint per type (`/payments/card`, `/payments/upi`) | Every new type means a new endpoint, on the server and in every client |
| `Map<String, Object>` | Anything is accepted, and nothing is documented |

<a id="2-the-idea"></a>
## <span style="color:hsl(342,80%,58%)">2. 🧭 <a name="h-02-the-idea-let-the-request-say-what-it-is"><img src="images/icons/heading/README/02-the-idea-let-the-request-say-what-it-is.svg" height="36" align="middle" alt="The idea: let the request say what it is"></a></span>

Keep one endpoint and one class per payment type. A field in the JSON, the **discriminator**, says which class is meant. Here it is called `type`:

```json
{ "type": "CARD", "amount": 499.00, "cardNumber": "4111111111111111", "cvv": "123" }
{ "type": "UPI",  "amount": 250.50, "vpa": "user@upi" }
```

The server reads `type` first, creates the matching object, and then checks only the rules of that class:

```mermaid
flowchart LR
    B[JSON] --> J{type?}
    J -->|CARD| C[CardPaymentRequest]
    J -->|UPI| U[UpiPaymentRequest]
    J -->|NET_BANKING| N[NetBankingPaymentRequest]
    J -->|missing or unknown| E[400]
    C & U & N --> V{valid?}
    V -->|no| E
    V -->|yes| S[PaymentService]
```

After that, the code never has to ask which fields are filled. A `CardPaymentRequest` always has a valid card number.

<a id="3-how-is-it-built"></a>
## <span style="color:hsl(119,80%,58%)">3. 🏗️ <a name="h-03-how-is-it-built"><img src="images/icons/heading/README/03-how-is-it-built.svg" height="36" align="middle" alt="How is it built?"></a></span>

**Choosing the class.** Two Jackson annotations on the common interface are enough:

```java
@JsonTypeInfo(use = Id.NAME, include = As.EXISTING_PROPERTY, property = "type", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = CardPaymentRequest.class,       name = "CARD"),
        @JsonSubTypes.Type(value = UpiPaymentRequest.class,        name = "UPI"),
        @JsonSubTypes.Type(value = NetBankingPaymentRequest.class, name = "NET_BANKING")
})
public sealed interface PaymentRequest
        permits CardPaymentRequest, UpiPaymentRequest, NetBankingPaymentRequest {
    String type();
    BigDecimal amount();
}
```

`@JsonTypeInfo` says that the `type` field decides. `@JsonSubTypes` lists the allowed values and their classes; nothing else is accepted. By default Jackson keeps the discriminator to itself. `EXISTING_PROPERTY` and `visible = true` make it an ordinary field of the object, so the response can repeat it.

**Checking the fields.** Each type is a record with its own rules:

```java
public record CardPaymentRequest(
        @Pattern(regexp = "^CARD$", message = "must be CARD") String type,
        @NotNull @Positive BigDecimal amount,
        @NotBlank @Pattern(regexp = "^\\d{16}$", …) String cardNumber,
        @NotBlank @Pattern(regexp = "^\\d{3}$", …) String cvv) implements PaymentRequest { … }
```

The controller only needs `@Valid` in front of the parameter. Validation runs after Jackson has chosen the class, so a UPI payment is never asked for a CVV.

The rule on `type` looks unnecessary, but JSON allows a field to appear twice. With `"type": "CARD", "type": "UPI"` Jackson creates a card payment whose `type` says `UPI`. The rule rejects it.

**Processing the payment.** `PaymentService` finds out the type with a `switch` and passes the request to the handler for it:

```java
var response = switch (request) {
    case CardPaymentRequest card -> handlerFor(card).handle(card);
    case UpiPaymentRequest upi -> handlerFor(upi).handle(upi);
    case NetBankingPaymentRequest netBanking -> handlerFor(netBanking).handle(netBanking);
};
```

There is no `default`, and that is deliberate. The interface is `sealed`, so the compiler knows all its types. Add a fourth, and this code no longer compiles until you handle it.

The handlers only pretend to pay: they return a status, and the service keeps the result in memory. The response is the same simple record for every type (`id`, `type`, `amount`, `status`).

<a id="4-wrong-requests"></a>
## <span style="color:hsl(34,80%,58%)">4. ⚠️ <a name="h-04-what-happens-to-a-wrong-request"><img src="images/icons/heading/README/04-what-happens-to-a-wrong-request.svg" height="36" align="middle" alt="What happens to a wrong request?"></a></span>

Every error comes back in the same format, `application/problem+json` (RFC 9457), and says what to change:

```json
{ "status": 400, "title": "Bad Request", "instance": "/api/v1/payments",
  "detail": "Unknown payment type 'CRYPTO'. Allowed types: CARD, UPI, NET_BANKING" }
```

| Request | Status | `detail` |
|---|---|---|
| `type` is unknown, or written `card` | 400 | `Unknown payment type 'card'. Allowed types: …` |
| `type` is missing or `null` | 400 | `Missing payment 'type'. Allowed types: …` |
| a card payment with UPI fields | 400 | `cardNumber: must not be blank, cvv: must not be blank` |
| not JSON, or text where a number belongs | 400 | `Malformed request body` |
| an id that doesn't exist | 404 | `Payment not found with id: …` |
| wrong HTTP method or content type | 405, 415 | Spring's own message |

`PaymentControllerAdvice` creates the first five. The last row comes from Spring Boot, and `spring.mvc.problemdetails.enabled` gives it the same format. The advice reads the allowed types from `@JsonSubTypes`, so the message can't become outdated.

**Error handling must not put card data into the log.** Jackson's and Spring's messages quote the value that was wrong, and a mistyped card number is still most of a card number. So the advice logs only the field names and rules, `toString()` of a card payment hides both values, and `log-resolved-exception` is off. The handlers don't log the UPI address or the bank code either, because a client can put any text there. (With Spring's web logging set to `DEBUG`, rejected values do appear, so don't use that in production.)

Two things are accepted that you might not expect. Fields that don't belong to the type are ignored, so a misspelled *optional* field would go unnoticed. And `amount` only has to be positive: `0.001` is accepted.

<a id="5-openapi"></a>
## <span style="color:hsl(257,80%,58%)">5. 🌐 <a name="h-05-how-does-the-client-learn-the-rules"><img src="images/icons/heading/README/05-how-does-the-client-learn-the-rules.svg" height="36" align="middle" alt="How does the client learn the rules?"></a></span>

springdoc generates an OpenAPI description from the code. In it, the request body is `oneOf` the three types, and the discriminator says which value belongs to which. Shortened from `/v3/api-docs.yaml`:

```yaml
requestBody:
  content:
    application/json:
      schema:
        oneOf:
          - $ref: "#/components/schemas/CardPaymentRequest"
          - $ref: "#/components/schemas/NetBankingPaymentRequest"
          - $ref: "#/components/schemas/UpiPaymentRequest"
---
PaymentRequest:
  discriminator:
    propertyName: type
    mapping:
      CARD: "#/components/schemas/CardPaymentRequest"
      UPI: "#/components/schemas/UpiPaymentRequest"
      NET_BANKING: "#/components/schemas/NetBankingPaymentRequest"
```

A description helps only if it is true. In three places the generated one needed help:

- **The mapping.** springdoc doesn't take the names from `@JsonSubTypes`. Without a mapping, OpenAPI assumes that the values are the schema names, so a generated client would send `"type": "CardPaymentRequest"` and get a 400. `@Schema(discriminatorMapping = …)` on the interface adds the right names.
- **The patterns.** In Java, `\d{16}` must match the whole value. In OpenAPI it may match *anywhere*, so a client would consider 20 digits valid. With `^` and `$` both agree.
- **The errors.** Without `@ApiResponse` on the controller, the 400 and 404 answers were missing.

An integration test checks all three.

<a id="6-security"></a>
## <span style="color:hsl(172,80%,58%)">6. 🔐 <a name="h-06-why-never-put-class-names-in-the-json"><img src="images/icons/heading/README/06-why-never-put-class-names-in-the-json.svg" height="36" align="middle" alt="Why never put class names in the JSON?"></a></span>

Jackson can also use the class name itself as discriminator, with `Id.CLASS`:

```json
{ "@class": "com.example.CardPaymentRequest", "amount": 499.00 }
```

That is less to write, but now **the sender decides which class your server creates**. Attackers have used this for years: they name a class from some library whose constructor or setters do something harmful, up to running their own code. Many of Jackson's security holes were of this kind.

With `Id.NAME` and a fixed list, `type` is only a word to look up. A class name in it is just an unknown type and gets a 400; there is a test for that.

"Default typing" is the same danger for all classes at once. Jackson 3, which Spring Boot 4 uses, only offers it with a `PolymorphicTypeValidator`, a filter for the allowed classes. If you really need it, make that filter as narrow as you can.

<a id="7-adding-a-type"></a>
## <span style="color:hsl(309,80%,58%)">7. ➕ <a name="h-07-how-do-you-add-a-payment-type"><img src="images/icons/heading/README/07-how-do-you-add-a-payment-type.svg" height="36" align="middle" alt="How do you add a payment type?"></a></span>

Suppose you want to add `WALLET`:

1. Create the record `WalletPaymentRequest` with its rules, and add it to `permits`.
2. Add a `WalletPaymentHandler` as `@Component`.
3. Add the `case` in `PaymentService`. The compiler reminds you.
4. Add the name to `@JsonSubTypes` and to the `@Schema` mapping.

The compiler can't check steps 2 and 4. `everyPermittedSubtype_hasAWireNameAndExactlyOneHandler` and the OpenAPI test do that.

<a id="8-running-and-testing"></a>
## <span style="color:hsl(87,80%,58%)">8. 🧪 <a name="h-08-running-and-testing"><img src="images/icons/heading/README/08-running-and-testing.svg" height="36" align="middle" alt="Running and testing"></a></span>

```bash
mvn verify                             # all tests; no Docker needed
mvn spring-boot:run -pl payment-api    # the API on port 8080
```

Try it out:

```bash
# 201, status AUTHORIZED
curl -s localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"CARD","amount":499.00,"cardNumber":"4111111111111111","cvv":"123"}'

# 201, status COLLECT_REQUESTED
curl -s localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"UPI","amount":250.50,"vpa":"user@upi"}'

# 201, status REDIRECT_INITIATED
curl -s localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"NET_BANKING","amount":1200.00,"bankCode":"BANK01"}'

# 400, lists the allowed types
curl -s localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"CRYPTO","amount":42.00}'

# an earlier payment, with the id from above
curl -s localhost:8080/api/v1/payments/<id>
```

Swagger UI is at <http://localhost:8080/swagger-ui.html>, the raw description at `/v3/api-docs`.

The code is in `payment-api/src/main/java/com/org/learning/payment/`:

| Package | Contents |
|---|---|
| `web` | the controller, and the advice that answers errors |
| `web/dto` | the requests and the response |
| `service` | the `switch` and the in-memory store |
| `handler` | one handler per payment type |

The tests are in two folders: `unit` tests the web layer with a mocked service, `intg` the whole application.

**Versions (as of 2026):** Java 27, Spring Boot 4.1.2 through `super-pom` 1.2.2, Jackson 3.1.

<a id="logs-in-splunk"></a>
### <span style="color:hsl(100,80%,45%)">Logs in Splunk</span>

The application writes its log to the console as text, and as JSON to `logs/payment-api.log`. Splunk can collect this file and make it searchable. The code doesn't know about Splunk.

Splunk starts only when you accept its [General Terms](https://www.splunk.com/en_us/legal/splunk-general-terms.html). If you do, copy `.env.example` to `.env` and remove the `#` before the two settings. Then:

```bash
docker compose up -d splunk        # the first start takes a minute or two
docker compose rm -sfv splunk      # stop it and delete what it has collected
```

Open http://localhost:8000 (`admin` / `observability`), choose "Search & Reporting" and search for `index=services`. `index=services level=ERROR` shows only the errors.

Splunk reads the folder `logs` of this repo. Start the application in the main folder of the repo, or set `LOG_DIR`. All `learning-*` projects use port 8000 for Splunk, so run it for one project at a time. [learning-observability](https://github.com/himnay/learning-observability#9-logs-in-splunk) explains how it works, and how it is done in production.

<a id="9-further-reading"></a>
## <span style="color:hsl(224,80%,58%)">9. 📚 <a name="h-09-further-reading"><img src="images/icons/heading/README/09-further-reading.svg" height="36" align="middle" alt="Further reading"></a></span>

- [Jackson: polymorphic deserialization](https://github.com/FasterXML/jackson-docs/wiki/JacksonPolymorphicDeserialization)
- [OpenAPI 3: `oneOf` and discriminator](https://swagger.io/docs/specification/v3_0/data-models/inheritance-and-polymorphism/)
- [Baeldung: inheritance with Jackson](https://www.baeldung.com/jackson-inheritance)
- [The history of Jackson's default typing security holes](https://cowtowncoder.medium.com/on-jackson-cves-dont-panic-here-is-what-you-need-to-know-54cd0d6e8062)
