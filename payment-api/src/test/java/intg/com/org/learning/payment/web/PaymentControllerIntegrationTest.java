package com.org.learning.payment.web;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.org.learning.payment.handler.PaymentHandler;
import com.org.learning.payment.web.dto.CardPaymentRequest;
import com.org.learning.payment.web.dto.NetBankingPaymentRequest;
import com.org.learning.payment.web.dto.PaymentRequest;
import com.org.learning.payment.web.dto.PaymentResponse;
import com.org.learning.payment.web.dto.UpiPaymentRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.ResolvableType;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@ExtendWith(OutputCaptureExtension.class)
class PaymentControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private List<PaymentHandler<?>> handlers;

    @Test
    void cardPayment_fullFlow_createThenFetch() throws Exception {
        var request = new CardPaymentRequest("CARD", new BigDecimal("499.00"),
                "4111111111111111", "123");

        var body = mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("CARD"))
                .andExpect(jsonPath("$.status").value("AUTHORIZED"))
                .andReturn().getResponse().getContentAsString();

        var created = objectMapper.readValue(body, PaymentResponse.class);
        assertThat(created.id()).isNotNull();
        assertThat(created.amount()).isEqualByComparingTo("499.00");

        mockMvc.perform(get("/api/v1/payments/{id}", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(created.id().toString()))
                .andExpect(jsonPath("$.type").value("CARD"))
                .andExpect(jsonPath("$.status").value("AUTHORIZED"));
    }

    @Test
    void upiPayment_fullFlow_createThenFetch() throws Exception {
        var request = new UpiPaymentRequest("UPI", new BigDecimal("250.50"), "user@upi");

        var body = mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("UPI"))
                .andExpect(jsonPath("$.status").value("COLLECT_REQUESTED"))
                .andReturn().getResponse().getContentAsString();

        var created = objectMapper.readValue(body, PaymentResponse.class);

        mockMvc.perform(get("/api/v1/payments/{id}", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("UPI"));
    }

    @Test
    void netBankingPayment_fullFlow_createThenFetch() throws Exception {
        var request = new NetBankingPaymentRequest("NET_BANKING", new BigDecimal("1200.00"), "HDFC");

        var body = mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("NET_BANKING"))
                .andExpect(jsonPath("$.status").value("REDIRECT_INITIATED"))
                .andReturn().getResponse().getContentAsString();

        var created = objectMapper.readValue(body, PaymentResponse.class);

        mockMvc.perform(get("/api/v1/payments/{id}", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("NET_BANKING"));
    }

    @Test
    void unknownDiscriminator_returns400ListingAllowedTypes() throws Exception {
        var body = """
                { "type": "CRYPTO", "amount": 42.00 }
                """;

        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("CRYPTO")))
                .andExpect(jsonPath("$.detail", containsString("CARD, UPI, NET_BANKING")));
    }

    @Test
    void missingDiscriminator_returns400SayingTypeIsMissing() throws Exception {
        var body = """
                { "amount": 42.00, "vpa": "user@bank" }
                """;

        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Missing payment 'type'")));
    }

    @Test
    void classNameAsType_isJustAnUnknownType() throws Exception {
        var body = """
                { "type": "%s", "amount": 10.00, "cardNumber": "4111111111111111", "cvv": "123" }
                """.formatted(CardPaymentRequest.class.getName());

        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("Unknown payment type")));
    }

    @Test
    void typeSentTwice_isRejected_becauseTheTypeFieldNoLongerFitsTheSubtype() throws Exception {
        // Jackson picks the subtype by the first value, but the field keeps the last one
        var body = """
                { "type": "CARD", "type": "UPI", "amount": 10.00, "cardNumber": "4111111111111111", "cvv": "123" }
                """;

        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("type: must be CARD"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"@", "user@", " @ ", "a@b@c", "user name@upi"})
    void malformedVpa_returns400(String vpa) throws Exception {
        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new UpiPaymentRequest("UPI", new BigDecimal("10.00"), vpa))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("vpa")));
    }

    /** Fields that accept any text: a card number or a line break in them must not reach the log. */
    @ParameterizedTest
    @ValueSource(strings = {
            """
            { "type": "4111111111111111\\nfake log line", "amount": 10.00 }
            """,
            """
            { "type": "NET_BANKING", "amount": 10.00, "bankCode": "4111111111111111\\nfake log line" }
            """,
            """
            { "type": "UPI", "amount": 10.00, "vpa": "4111111111111111@upi" }
            """})
    void freeTextFromTheClient_isNotLogged(String body, CapturedOutput output) throws Exception {
        mockMvc.perform(post("/api/v1/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));

        assertThat(output).doesNotContain("4111", "fake log line")
                .containsAnyOf("Payment 'type' is unknown", "net-banking redirect", "UPI collect request");
    }

    @Test
    void valuesOfAMalformedBody_areNotLogged(CapturedOutput output) throws Exception {
        // the card number ended up in the wrong field
        var body = """
                { "type": "CARD", "amount": "4111 1111 1111 1111", "cvv": "123" }
                """;

        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Malformed request body"));

        assertThat(output).doesNotContain("4111 1111");
    }

    @Test
    void errorsRaisedBySpringItself_haveTheSameShape() throws Exception {
        mockMvc.perform(get("/api/v1/payments/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(get("/api/v1/payments"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void wrongSubtypeFields_cardWithoutCvv_returns400() throws Exception {
        // UPI-shaped fields under a CARD discriminator — card constraints must reject it
        var body = """
                { "type": "CARD", "amount": 10.00, "vpa": "user@upi" }
                """;

        mockMvc.perform(post("/api/v1/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("cardNumber")))
                .andExpect(jsonPath("$.detail", containsString("cvv")));
    }

    @Test
    void getPayment_unknownId_returns404() throws Exception {
        var id = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/payments/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail", containsString(id.toString())));
    }

    @Test
    void openApiContract_mapsEveryWireTypeToItsSubtypeSchema() throws Exception {
        var docs = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.PaymentRequest.discriminator.propertyName").value("type"));
        // one mapping entry per @JsonSubTypes name, so the contract and the deserializer agree
        for (JsonSubTypes.Type subtype : PaymentRequest.class.getAnnotation(JsonSubTypes.class).value()) {
            docs.andExpect(jsonPath("$.components.schemas.PaymentRequest.discriminator.mapping['%s']"
                    .formatted(subtype.name()))
                    .value("#/components/schemas/" + subtype.value().getSimpleName()));
        }
    }

    /** OpenAPI patterns match anywhere in the text unless they are anchored; the server compares the whole text. */
    @Test
    void openApiContract_acceptsOnlyWhatTheServerAccepts() throws Exception {
        var schemas = objectMapper.readTree(mockMvc.perform(get("/v3/api-docs"))
                .andReturn().getResponse().getContentAsString()).at("/components/schemas");

        assertThat(pattern(schemas, "CardPaymentRequest", "cardNumber").matcher("41111111111111119999").find()).isFalse();
        assertThat(pattern(schemas, "CardPaymentRequest", "cvv").matcher("1234").find()).isFalse();
        for (JsonSubTypes.Type subtype : PaymentRequest.class.getAnnotation(JsonSubTypes.class).value()) {
            var type = pattern(schemas, subtype.value().getSimpleName(), "type");
            assertThat(type.matcher(subtype.name()).find()).isTrue();
            assertThat(type.matcher("X" + subtype.name()).find()).isFalse();
        }
    }

    private static Pattern pattern(JsonNode schemas, String schema, String property) {
        return Pattern.compile(schemas.at("/%s/allOf/1/properties/%s/pattern".formatted(schema, property)).asString());
    }

    @Test
    void openApiContract_describesTheErrors() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(jsonPath("$.paths['/api/v1/payments'].post.responses['201'].content['application/json']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/payments'].post.responses['400'].content['application/problem+json']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/payments/{id}'].get.responses['200'].content['application/json']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/payments/{id}'].get.responses['400'].content['application/problem+json']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/payments/{id}'].get.responses['404'].content['application/problem+json']").exists());
    }

    /** The compiler checks the switch in PaymentService, but neither of these two lists. */
    @Test
    void everyPermittedSubtype_hasAWireNameAndExactlyOneHandler() {
        Object[] subtypes = PaymentRequest.class.getPermittedSubclasses();

        assertThat(PaymentRequest.class.getAnnotation(JsonSubTypes.class).value())
                .<Object>extracting(JsonSubTypes.Type::value)
                .containsExactlyInAnyOrder(subtypes);
        assertThat(handlers)
                .<Object>extracting(handler -> ResolvableType.forClass(PaymentHandler.class, handler.getClass()).resolveGeneric())
                .containsExactlyInAnyOrder(subtypes);
    }

    @Test
    void cardData_isNotPartOfToString() {
        assertThat(new CardPaymentRequest("CARD", BigDecimal.TEN, "4111111111111111", "987").toString())
                .doesNotContain("4111", "987");
    }

    @Test
    void actuatorInfo_includesTheInfoAppProperties() throws Exception {
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.app.name").value("payment-api"));
    }
}
