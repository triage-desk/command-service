package dev.eyad_sharkawy.triage_desk.command_service.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.CreateTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TicketResponse;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TicketEntity;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TicketRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.events.EventTypes;
import dev.eyad_sharkawy.triage_desk.common.events.KafkaEventHeaders;
import dev.eyad_sharkawy.triage_desk.common.events.TicketCreatedEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;

class TicketCommandAndOutboxKafkaIT extends AbstractCommandIntegrationTest {

    @LocalServerPort private int port;

    @Value("${app.outbox.topic}")
    private String ticketsTopic;

    @Autowired private TenantRepository tenantRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private RlsTransactionHelper rlsTransactionHelper;
    @Autowired private ObjectMapper objectMapper;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName(
            "Should persist ticket, enforce idempotency and tenant guard, and publish outbox event"
                    + " to Kafka")
    void shouldCreateTicketAndPublishOutboxEventToKafka() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String tenantASlug = "tenant_cmd_a_" + suffix;
        String tenantBSlug = "tenant_cmd_b_" + suffix;

        TenantEntity tenantA =
                tenantRepository.saveAndFlush(
                        TenantEntity.builder()
                                .name("Command Tenant A " + suffix)
                                .slug(tenantASlug)
                                .build());
        tenantRepository.saveAndFlush(
                TenantEntity.builder()
                        .name("Command Tenant B " + suffix)
                        .slug(tenantBSlug)
                        .build());

        UUID tenantAId = tenantA.getId();
        String token = "token-" + suffix;
        Jwt jwt =
                Jwt.withTokenValue(token)
                        .header("alg", "none")
                        .subject("kc-sub-" + suffix)
                        .claim("email", "customer-" + suffix + "@example.com")
                        .claim("given_name", "Jane")
                        .claim("family_name", "Doe")
                        .claim("tenant_id", tenantAId.toString())
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .build();
        when(jwtDecoder.decode(token)).thenReturn(jwt);

        RestClient restClient =
                RestClient.builder()
                        .baseUrl("http://localhost:" + port)
                        .defaultStatusHandler(status -> true, (req, res) -> {})
                        .build();

        CreateTicketRequest requestBody =
                new CreateTicketRequest(
                        "Cannot access billing portal",
                        "Receiving 403 when opening invoices",
                        TicketPriority.URGENT,
                        null);
        String idempotencyKey = "idem-" + UUID.randomUUID();

        try (Consumer<String, String> consumer = createKafkaConsumer(suffix)) {
            consumer.subscribe(Collections.singletonList(ticketsTopic));

            // 1. Happy path: 201 Created
            ResponseEntity<TicketResponse> createResponse =
                    restClient
                            .post()
                            .uri("/api/v1/{slug}/tickets", tenantASlug)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .header("Idempotency-Key", idempotencyKey)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(requestBody)
                            .retrieve()
                            .toEntity(TicketResponse.class);

            assertThat(createResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            TicketResponse ticket = createResponse.getBody();
            assertThat(ticket).isNotNull();
            assertThat(ticket.id()).isNotNull();
            assertThat(ticket.tenantId()).isEqualTo(tenantAId);

            // Verify persisted in PostgreSQL under Tenant A RLS
            TenantContext.setTenantId(tenantAId);
            rlsTransactionHelper.execute(
                    () -> {
                        TicketEntity persisted =
                                ticketRepository.findById(ticket.id()).orElseThrow();
                        assertThat(persisted.getSubject())
                                .isEqualTo("Cannot access billing portal");
                    });
            TenantContext.clear();

            // Verify Kafka outbox event delivered with expected key and headers
            ConsumerRecord<String, String> matchedRecord =
                    await().atMost(Duration.ofSeconds(15))
                            .until(
                                    () -> pollForTicket(consumer, ticket.id()),
                                    consumerRecord -> consumerRecord != null);

            assertThat(matchedRecord.key()).isEqualTo(ticket.id().toString());
            assertThat(headerValue(matchedRecord, KafkaEventHeaders.TENANT_ID))
                    .isEqualTo(tenantAId.toString());
            assertThat(headerValue(matchedRecord, KafkaEventHeaders.EVENT_TYPE))
                    .isEqualTo(EventTypes.TICKET_CREATED);
            assertThat(headerValue(matchedRecord, KafkaEventHeaders.SOURCE_SERVICE))
                    .isEqualTo("triage-command-service");

            TicketCreatedEvent publishedEvent =
                    objectMapper.readValue(matchedRecord.value(), TicketCreatedEvent.class);
            assertThat(publishedEvent.ticketId()).isEqualTo(ticket.id());
            assertThat(publishedEvent.tenantId()).isEqualTo(tenantAId);
        }

        // 2. Duplicate Idempotency-Key -> 409 Conflict
        ResponseEntity<String> duplicateResponse =
                restClient
                        .post()
                        .uri("/api/v1/{slug}/tickets", tenantASlug)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(requestBody)
                        .retrieve()
                        .toEntity(String.class);
        assertThat(duplicateResponse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 3. Missing Idempotency-Key -> 400 Bad Request
        ResponseEntity<String> missingKeyResponse =
                restClient
                        .post()
                        .uri("/api/v1/{slug}/tickets", tenantASlug)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(requestBody)
                        .retrieve()
                        .toEntity(String.class);
        assertThat(missingKeyResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 4. Cross-tenant JWT hitting Tenant B -> 403 Forbidden
        ResponseEntity<String> crossTenantResponse =
                restClient
                        .post()
                        .uri("/api/v1/{slug}/tickets", tenantBSlug)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "idem-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(requestBody)
                        .retrieve()
                        .toEntity(String.class);
        assertThat(crossTenantResponse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private Consumer<String, String> createKafkaConsumer(String suffix) {
        Map<String, Object> props =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        KAFKA.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "command-it-consumer-" + suffix,
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest",
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                        StringDeserializer.class);
        return new DefaultKafkaConsumerFactory<String, String>(props).createConsumer();
    }

    private ConsumerRecord<String, String> pollForTicket(
            Consumer<String, String> consumer, UUID ticketId) {
        ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(300));
        for (ConsumerRecord<String, String> consumerRecord : records) {
            if (ticketId.toString().equals(consumerRecord.key())) {
                return consumerRecord;
            }
        }
        return null;
    }

    private String headerValue(ConsumerRecord<String, String> consumerRecord, String headerName) {
        var header = consumerRecord.headers().lastHeader(headerName);
        return header != null ? new String(header.value(), StandardCharsets.UTF_8) : null;
    }
}
