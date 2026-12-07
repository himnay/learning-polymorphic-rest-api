# <span style="color:hsl(289,80%,58%)">Learning Polymorphic REST APIs</span>

<img src="image/spring-logo.png" alt="Spring" width="80"/>

Designing REST endpoints whose payloads are **polymorphic** — one endpoint, many concrete
shapes (`CardPayment | UpiPayment | NetBankingPayment`) — done properly with Jackson subtype
handling, bean validation per subtype, and an OpenAPI contract that documents the
discriminator.

---

<a id="table-of-contents"></a>
## <span style="color:hsl(67,80%,50%)"><a name="h-00-table-of-contents"><img src="images/icons/heading/README/00-table-of-contents.svg" height="36" align="middle" alt="Table of contents"></a></span>

1. 💡 [The problem](#1-the-problem)
2. 🔹 [Jackson polymorphism toolbox](#2-jackson-polymorphism-toolbox)
3. 🏗️ [Design chosen for this repo](#3-design-chosen-for-this-repo)
4. 🌐 [OpenAPI: oneOf + discriminator](#4-openapi-oneof--discriminator)
5. ⚠️ [Validation & error shape](#5-validation--error-shape)
6. 🔐 [Security note: why never enable default typing](#6-security-note-why-never-enable-default-typing)
7. 🏗️ [Module layout](#7-module-layout)
8. 🧪 [Running & testing](#8-running--testing)
9. 📚 [Further reading](#9-further-reading)

---

<a id="1-the-problem"></a>
## <span style="color:hsl(204,80%,58%)">1. 💡 <a name="h-01-the-problem"><img src="images/icons/heading/README/01-the-problem.svg" height="36" align="middle" alt="The problem"></a></span>

A `POST /payments` endpoint must accept several payment methods with different required
fields. Three naive designs all hurt:

| Anti-pattern                                             | Pain                                             |
|----------------------------------------------------------|--------------------------------------------------|
| One mega-DTO with every field nullable                   | Validation becomes if-soup; the contract lies    |
| Endpoint per subtype (`/payments/card`, `/payments/upi`) | Client switch statements; N endpoints to version |
| [`Map<String,Object>`][Map] payloads                     | No contract at all                               |

The polymorphic answer: one endpoint, an explicit **discriminator field**, and the
framework resolves the concrete type:

```json
POST /api/v1/payments
{ "type": "CARD", "amount": 499.00, "cardNumber": "4111...", "cvv": "123" }
{ "type": "UPI",  "amount": 499.00, "vpa": "user@upi" }
```

```mermaid
flowchart LR
    REQ[JSON body with type field] --> J[Jackson @JsonTypeInfo resolution]
    J --> C[CardPaymentRequest]
    J --> U[UpiPaymentRequest]
    J --> N[NetBankingPaymentRequest]
    C & U & N --> V[Bean validation per subtype] --> H[Single @PostMapping handler<br/>sealed-interface switch]
```

<a id="2-jackson-polymorphism-toolbox"></a>
## <span style="color:hsl(342,80%,58%)">2. 🔹 <a name="h-02-jackson-polymorphism-toolbox"><img src="images/icons/heading/README/02-jackson-polymorphism-toolbox.svg" height="36" align="middle" alt="Jackson polymorphism toolbox"></a></span>

| Annotation                                                                                                  | Role                                                                                   |
|-------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------|
| [`@JsonTypeInfo(use = NAME, include = EXISTING_PROPERTY, property = "type", visible = true)`][JsonTypeInfo] | Declares the discriminator; `EXISTING_PROPERTY` keeps `type` a real, validatable field |
| [`@JsonSubTypes({@Type(value = CardPaymentRequest.class, name = "CARD"), ...})`][JsonSubTypes]              | Maps discriminator values to classes                                                   |
| [`@JsonTypeName("CARD")`][JsonTypeName]                                                                     | Alternative per-subtype naming                                                         |
| [`PolymorphicTypeValidator`][PolymorphicTypeValidator]                                                      | Allow-list guard when type names come from data                                        |

Modern Java pairing: make the parent a **sealed interface** — the compiler then guarantees
the `@JsonSubTypes` list and the business `switch` cover the same set:

```java
@JsonTypeInfo(use = Id.NAME, include = As.EXISTING_PROPERTY, property = "type", visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = CardPaymentRequest.class, name = "CARD"),
    @JsonSubTypes.Type(value = UpiPaymentRequest.class,  name = "UPI")
})
public sealed interface PaymentRequest permits CardPaymentRequest, UpiPaymentRequest {
    String type();
    BigDecimal amount();
}

public record CardPaymentRequest(String type, @NotNull @Positive BigDecimal amount,
        @NotBlank @Pattern(regexp = "\\d{16}") String cardNumber,
        @NotBlank @Pattern(regexp = "\\d{3}") String cvv)
        implements PaymentRequest {}
```

Responses go polymorphic the same way — the discriminator is serialized back, so clients
can dispatch without sniffing fields.

<a id="3-design-chosen-for-this-repo"></a>
## <span style="color:hsl(119,80%,58%)">3. 🏗️ <a name="h-03-design-chosen-for-this-repo"><img src="images/icons/heading/README/03-design-chosen-for-this-repo.svg" height="36" align="middle" alt="Design chosen for this repo"></a></span>

<ul>

- **Discriminator**: an explicit `type` string (`CARD`, `UPI`, `NET_BANKING`), `EXISTING_PROPERTY` + `visible = true`
- **Sealed interface + records** for request/response hierarchies — exhaustiveness at compile time
- **Single controller endpoint**, service-level `switch (request)` pattern matching
- **Strategy pattern** underneath: `PaymentHandler<T extends PaymentRequest>` beans, each picked by its `supports()` check, for open/closed extension
- **No class names on the wire, ever** (`use = Id.CLASS` banned — see security note)

</ul>

<a id="4-openapi-oneof--discriminator"></a>
## <span style="color:hsl(257,80%,58%)">4. 🌐 <a name="h-04-openapi-oneof-discriminator"><img src="images/icons/heading/README/04-openapi-oneof-discriminator.svg" height="36" align="middle" alt="OpenAPI: oneOf + discriminator"></a></span>

Polymorphism is contract-first representable. springdoc turns the Jackson annotations into a
`oneOf` request body over the three subtypes, and each subtype schema extends `PaymentRequest`
through `allOf`. The discriminator `mapping` comes from
[`@Schema(discriminatorMapping = ...)`][Schema] on `PaymentRequest`: without it, OpenAPI assumes
the discriminator values are the schema names (`CardPaymentRequest`, ...), so a generated client
would send a `type` the API rejects. An integration test keeps the mapping equal to the
[`@JsonSubTypes`][JsonSubTypes] names. Abridged from `/v3/api-docs.yaml`:

```yaml
paths:
  /api/v1/payments:
    post:
      requestBody:
        content:
          application/json:
            schema:
              oneOf:
                - $ref: '#/components/schemas/CardPaymentRequest'
                - $ref: '#/components/schemas/NetBankingPaymentRequest'
                - $ref: '#/components/schemas/UpiPaymentRequest'
components:
  schemas:
    PaymentRequest:
      discriminator:
        propertyName: type
        mapping:
          CARD: '#/components/schemas/CardPaymentRequest'
          UPI: '#/components/schemas/UpiPaymentRequest'
          NET_BANKING: '#/components/schemas/NetBankingPaymentRequest'
    CardPaymentRequest:
      allOf:
        - $ref: '#/components/schemas/PaymentRequest'
        - type: object
          properties: # type, amount, cardNumber, cvv, with their validation constraints
```

Generated clients (openapi-generator) then produce proper subtype hierarchies instead of
[`Object`][Object].

<a id="5-validation--error-shape"></a>
## <span style="color:hsl(34,80%,58%)">5. ⚠️ <a name="h-05-validation-error-shape"><img src="images/icons/heading/README/05-validation-error-shape.svg" height="36" align="middle" alt="Validation &amp; error shape"></a></span>

<ul>

- Subtype-specific constraints live on the subtype record — [`@Valid`][Valid] cascades after Jackson resolves the type
- Unknown or missing discriminator → Jackson [`InvalidTypeIdException`][InvalidTypeIdException] → advice maps to `400` ProblemDetail listing allowed values
- Cross-field rules (`cvv` required only for cards) stay inside the card record — no global if-soup

</ul>

<a id="6-security-note-why-never-enable-default-typing"></a>
## <span style="color:hsl(172,80%,58%)">6. 🔐 <a name="h-06-security-note-why-never-enable-default-typing"><img src="images/icons/heading/README/06-security-note-why-never-enable-default-typing.svg" height="36" align="middle" alt="Security note: why never enable default typing"></a></span>

Jackson 2's `enableDefaultTyping()` and [`@JsonTypeInfo(use = Id.CLASS)`][JsonTypeInfo] deserialize
attacker-supplied class names — the root of a long CVE family (gadget-chain RCE). Jackson 3, which
Spring Boot 4 uses, removed `enableDefaultTyping()`; its replacement, `activateDefaultTyping`, only
works with a type validator. Rules this repo follows:

<ul>

- discriminator values are **logical names**, mapped through an explicit [`@JsonSubTypes`][JsonSubTypes] allow-list
- never `Id.CLASS`/`Id.MINIMAL_CLASS` on internet-facing DTOs
- if dynamic typing is unavoidable, register a strict [`PolymorphicTypeValidator`][PolymorphicTypeValidator]

</ul>

<a id="7-module-layout"></a>
## <span style="color:hsl(309,80%,58%)">7. 🏗️ <a name="h-07-module-layout"><img src="images/icons/heading/README/07-module-layout.svg" height="36" align="middle" alt="Module layout"></a></span>

```
learning-polymorphic-rest-api/
├── pom.xml                                # super-pom 1.2.0 parent, Java 27, Spring Boot 4
└── payment-api/
    ├── pom.xml                            # web + validation + springdoc, Boot 4 webmvc test slice
    └── src
        ├── main/java/com/org/learning/payment/
        │   ├── PaymentApiApplication.java # defaults to the `local` profile
        │   ├── web/
        │   │   ├── PaymentController.java        # single POST /api/v1/payments + GET /{id}
        │   │   ├── PaymentControllerAdvice.java  # 400 ProblemDetail (validation, unknown type), 404
        │   │   └── dto/
        │   │       ├── PaymentRequest.java           # sealed interface + @JsonTypeInfo/@JsonSubTypes + @Schema mapping
        │   │       ├── CardPaymentRequest.java       # "CARD"        — cardNumber (16 digits), cvv (3 digits)
        │   │       ├── UpiPaymentRequest.java        # "UPI"         — vpa (.+@.+)
        │   │       ├── NetBankingPaymentRequest.java # "NET_BANKING" — bankCode
        │   │       └── PaymentResponse.java          # id, type (echoed discriminator), amount, status
        │   ├── handler/                   # strategy: PaymentHandler<T> + three @Component impls
        │   ├── service/PaymentService.java       # exhaustive switch dispatch + in-memory store
        │   └── exception/PaymentNotFoundException.java
        ├── main/resources/                # application.yml (local + prod sections), banner.txt
        └── test/java
            ├── unit/                      # @WebMvcTest subtype round-trips, error cases
            └── intg/                      # @SpringBootTest + MockMvc full flow
```

Roadmap (remaining): generated TypeScript client demo from the springdoc contract.

<a id="8-running--testing"></a>
## <span style="color:hsl(87,80%,58%)">8. 🧪 <a name="h-08-running-testing"><img src="images/icons/heading/README/08-running-testing.svg" height="36" align="middle" alt="Running &amp; testing"></a></span>

```bash
# run all tests (unit + integration)
mvn test -Dmaven.gitcommitid.skip=true

# start the API on :8080 (profile defaults to `local`)
mvn spring-boot:run -pl payment-api -Dmaven.gitcommitid.skip=true
```

Exercise the polymorphic endpoint:

```bash
# CARD → 201 {"id":"...","type":"CARD","amount":499.00,"status":"AUTHORIZED"}
curl -s -X POST localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"CARD","amount":499.00,"cardNumber":"4111111111111111","cvv":"123"}'

# UPI → 201 status COLLECT_REQUESTED
curl -s -X POST localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"UPI","amount":250.50,"vpa":"user@upi"}'

# NET_BANKING → 201 status REDIRECT_INITIATED
curl -s -X POST localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"NET_BANKING","amount":1200.00,"bankCode":"HDFC"}'

# unknown discriminator → 400 ProblemDetail listing allowed types
curl -s -X POST localhost:8080/api/v1/payments -H 'Content-Type: application/json' \
  -d '{"type":"CRYPTO","amount":42.00}'

# fetch by id (unknown id → 404 ProblemDetail)
curl -s localhost:8080/api/v1/payments/<id>
```

Swagger UI with the generated oneOf + discriminator contract: <http://localhost:8080/swagger-ui.html>
(raw spec at `/v3/api-docs`).

<a id="9-further-reading"></a>
## <span style="color:hsl(224,80%,58%)">9. 📚 <a name="h-09-further-reading"><img src="images/icons/heading/README/09-further-reading.svg" height="36" align="middle" alt="Further reading"></a></span>

<ul>

- [Jackson polymorphic deserialization docs](https://github.com/FasterXML/jackson-docs/wiki/JacksonPolymorphicDeserialization)
- [OpenAPI 3 — oneOf & discriminator](https://swagger.io/docs/specification/v3_0/data-models/inheritance-and-polymorphism/)
- [Baeldung — inheritance with Jackson](https://www.baeldung.com/jackson-inheritance)
- [CVE history of Jackson default typing](https://cowtowncoder.medium.com/on-jackson-cves-dont-panic-here-is-what-you-need-to-know-54cd0d6e8062)

</ul>

<!-- Library classes mentioned above, linked to their source at the versions this project builds with. -->

[InvalidTypeIdException]: https://github.com/FasterXML/jackson-databind/blob/jackson-databind-3.1.5/src/main/java/tools/jackson/databind/exc/InvalidTypeIdException.java
[JsonSubTypes]: https://github.com/FasterXML/jackson-annotations/blob/jackson-annotations-2.21/src/main/java/com/fasterxml/jackson/annotation/JsonSubTypes.java
[JsonTypeInfo]: https://github.com/FasterXML/jackson-annotations/blob/jackson-annotations-2.21/src/main/java/com/fasterxml/jackson/annotation/JsonTypeInfo.java
[JsonTypeName]: https://github.com/FasterXML/jackson-annotations/blob/jackson-annotations-2.21/src/main/java/com/fasterxml/jackson/annotation/JsonTypeName.java
[Map]: https://github.com/openjdk/jdk/blob/jdk-27-ga/src/java.base/share/classes/java/util/Map.java
[Object]: https://github.com/openjdk/jdk/blob/jdk-27-ga/src/java.base/share/classes/java/lang/Object.java
[PolymorphicTypeValidator]: https://github.com/FasterXML/jackson-databind/blob/jackson-databind-3.1.5/src/main/java/tools/jackson/databind/jsontype/PolymorphicTypeValidator.java
[Schema]: https://github.com/swagger-api/swagger-core/blob/v2.2.55/modules/swagger-annotations/src/main/java/io/swagger/v3/oas/annotations/media/Schema.java
[Valid]: https://github.com/jakartaee/validation/blob/3.1.1/src/main/java/jakarta/validation/Valid.java
