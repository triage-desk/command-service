package dev.eyad_sharkawy.triage_desk.command_service.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.AssignTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.CreateTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.ResolveTicketRequest;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.TicketResponse;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.UpdateTicketStatusRequest;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TenantEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.TicketEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.UserEntity;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TenantRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.TicketRepository;
import dev.eyad_sharkawy.triage_desk.command_service.repository.UserRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketPriority;
import dev.eyad_sharkawy.triage_desk.common.domain.TicketStatus;
import dev.eyad_sharkawy.triage_desk.common.domain.UserRole;
import dev.eyad_sharkawy.triage_desk.common.events.EventTypes;
import dev.eyad_sharkawy.triage_desk.common.events.KafkaEventHeaders;
import dev.eyad_sharkawy.triage_desk.common.events.TicketAssignedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketCreatedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketResolvedEvent;
import dev.eyad_sharkawy.triage_desk.common.events.TicketStatusUpdatedEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;

class TicketCommandAndOutboxKafkaIT extends AbstractCommandIntegrationTest {

    @LocalServerPort private int port;

    @Value("${app.outbox.topic}")
    private String ticketsTopic;

    @Autowired private TenantRepository tenantRepository;
    @Autowired private TicketRepository ticketRepository;
    @Autowired private UserRepository userRepository;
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
                            .until(() -> pollForTicket(consumer, ticket.id()), Objects::nonNull);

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

    @Test
    @DisplayName("Should enforce staff authorization and PATCH idempotency on ticket mutations")
    void shouldEnforceStaffAuthorizationAndIdempotencyOnTicketMutations() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        LifecycleFixture fixture = setupLifecycleFixture(suffix);

        // Customer is forbidden by @PreAuthorize -> 403 Forbidden
        ResponseEntity<String> customerAssign =
                fixture.restClient()
                        .patch()
                        .uri(
                                "/api/v1/{slug}/tickets/{id}/assign",
                                fixture.tenantSlug(),
                                fixture.ticketId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.customerToken())
                        .header("Idempotency-Key", "idem-cust-assign-" + suffix)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new AssignTicketRequest(fixture.agentId()))
                        .retrieve()
                        .toEntity(String.class);
        assertThat(customerAssign.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Stale JWT with staff role in token but CUSTOMER_USER in DB -> 403 Forbidden
        ResponseEntity<String> staleJwtAssign =
                fixture.restClient()
                        .patch()
                        .uri(
                                "/api/v1/{slug}/tickets/{id}/assign",
                                fixture.tenantSlug(),
                                fixture.ticketId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.staleCustomerToken())
                        .header("Idempotency-Key", "idem-stale-assign-" + suffix)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new AssignTicketRequest(fixture.agentId()))
                        .retrieve()
                        .toEntity(String.class);
        assertThat(staleJwtAssign.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Staff assigns ticket -> 200 OK; duplicate Idempotency-Key -> 409 Conflict
        String assignKey = "idem-assign-" + suffix;
        ResponseEntity<TicketResponse> assigned =
                fixture.restClient()
                        .patch()
                        .uri(
                                "/api/v1/{slug}/tickets/{id}/assign",
                                fixture.tenantSlug(),
                                fixture.ticketId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                        .header("Idempotency-Key", assignKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new AssignTicketRequest(fixture.agentId()))
                        .retrieve()
                        .toEntity(TicketResponse.class);
        assertThat(assigned.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> duplicatePatch =
                fixture.restClient()
                        .patch()
                        .uri(
                                "/api/v1/{slug}/tickets/{id}/assign",
                                fixture.tenantSlug(),
                                fixture.ticketId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                        .header("Idempotency-Key", assignKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new AssignTicketRequest(fixture.agentId()))
                        .retrieve()
                        .toEntity(String.class);
        assertThat(duplicatePatch.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Staff attempting RESOLVED via /status -> 400 Bad Request
        ResponseEntity<String> statusResolveRejected =
                fixture.restClient()
                        .patch()
                        .uri(
                                "/api/v1/{slug}/tickets/{id}/status",
                                fixture.tenantSlug(),
                                fixture.ticketId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                        .header("Idempotency-Key", "idem-status-res-" + suffix)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new UpdateTicketStatusRequest(TicketStatus.RESOLVED))
                        .retrieve()
                        .toEntity(String.class);
        assertThat(statusResolveRejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("Should execute ticket lifecycle transitions and publish outbox events to Kafka")
    void shouldExecuteTicketLifecycleTransitionsAndPublishOutboxEventsToKafka() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        LifecycleFixture fixture = setupLifecycleFixture(suffix);

        try (Consumer<String, String> consumer = createKafkaConsumer("life-" + suffix)) {
            consumer.subscribe(Collections.singletonList(ticketsTopic));

            // 1. Staff assigns ticket -> 200 OK & TicketAssignedEvent published
            ResponseEntity<TicketResponse> assigned =
                    fixture.restClient()
                            .patch()
                            .uri(
                                    "/api/v1/{slug}/tickets/{id}/assign",
                                    fixture.tenantSlug(),
                                    fixture.ticketId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                            .header("Idempotency-Key", "idem-assign-" + suffix)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new AssignTicketRequest(fixture.agentId()))
                            .retrieve()
                            .toEntity(TicketResponse.class);
            assertThat(assigned.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(Objects.requireNonNull(assigned.getBody()).status())
                    .isEqualTo(TicketStatus.ASSIGNED);
            assertThat(assigned.getBody().assignedTo()).isEqualTo(fixture.agentId());

            ConsumerRecord<String, String> assignedRecord =
                    await().atMost(Duration.ofSeconds(15))
                            .until(
                                    () ->
                                            pollForTicketEvent(
                                                    consumer,
                                                    fixture.ticketId(),
                                                    EventTypes.TICKET_ASSIGNED),
                                    Objects::nonNull);
            TicketAssignedEvent assignedEvent =
                    objectMapper.readValue(assignedRecord.value(), TicketAssignedEvent.class);
            assertThat(assignedEvent.agentId()).isEqualTo(fixture.agentId());

            // 2. Staff transitions status ASSIGNED -> IN_PROGRESS
            ResponseEntity<TicketResponse> inProgress =
                    fixture.restClient()
                            .patch()
                            .uri(
                                    "/api/v1/{slug}/tickets/{id}/status",
                                    fixture.tenantSlug(),
                                    fixture.ticketId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                            .header("Idempotency-Key", "idem-status-ip-" + suffix)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new UpdateTicketStatusRequest(TicketStatus.IN_PROGRESS))
                            .retrieve()
                            .toEntity(TicketResponse.class);
            assertThat(inProgress.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(Objects.requireNonNull(inProgress.getBody()).status())
                    .isEqualTo(TicketStatus.IN_PROGRESS);

            ConsumerRecord<String, String> statusRecord =
                    await().atMost(Duration.ofSeconds(15))
                            .until(
                                    () ->
                                            pollForTicketEvent(
                                                    consumer,
                                                    fixture.ticketId(),
                                                    EventTypes.TICKET_STATUS_UPDATED),
                                    Objects::nonNull);
            TicketStatusUpdatedEvent statusEvent =
                    objectMapper.readValue(statusRecord.value(), TicketStatusUpdatedEvent.class);
            assertThat(statusEvent.previousStatus()).isEqualTo(TicketStatus.ASSIGNED);
            assertThat(statusEvent.newStatus()).isEqualTo(TicketStatus.IN_PROGRESS);

            // 3. Staff resolves ticket via /resolve -> 200 OK & TicketResolvedEvent published
            ResponseEntity<TicketResponse> resolved =
                    fixture.restClient()
                            .patch()
                            .uri(
                                    "/api/v1/{slug}/tickets/{id}/resolve",
                                    fixture.tenantSlug(),
                                    fixture.ticketId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                            .header("Idempotency-Key", "idem-resolve-" + suffix)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new ResolveTicketRequest("Patched export timeout"))
                            .retrieve()
                            .toEntity(TicketResponse.class);
            assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(Objects.requireNonNull(resolved.getBody()).status())
                    .isEqualTo(TicketStatus.RESOLVED);
            assertThat(resolved.getBody().resolutionSummary()).isEqualTo("Patched export timeout");

            ConsumerRecord<String, String> resolvedRecord =
                    await().atMost(Duration.ofSeconds(15))
                            .until(
                                    () ->
                                            pollForTicketEvent(
                                                    consumer,
                                                    fixture.ticketId(),
                                                    EventTypes.TICKET_RESOLVED),
                                    Objects::nonNull);
            TicketResolvedEvent resolvedEvent =
                    objectMapper.readValue(resolvedRecord.value(), TicketResolvedEvent.class);
            assertThat(resolvedEvent.resolutionSummary()).isEqualTo("Patched export timeout");

            // 4. Staff reopens RESOLVED -> IN_PROGRESS and clears resolution fields in DB
            ResponseEntity<TicketResponse> reopened =
                    fixture.restClient()
                            .patch()
                            .uri(
                                    "/api/v1/{slug}/tickets/{id}/status",
                                    fixture.tenantSlug(),
                                    fixture.ticketId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                            .header("Idempotency-Key", "idem-reopen-" + suffix)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new UpdateTicketStatusRequest(TicketStatus.IN_PROGRESS))
                            .retrieve()
                            .toEntity(TicketResponse.class);
            assertThat(reopened.getStatusCode()).isEqualTo(HttpStatus.OK);

            TenantContext.setTenantId(fixture.tenantId());
            try {
                rlsTransactionHelper.execute(
                        () -> {
                            TicketEntity persisted =
                                    ticketRepository.findById(fixture.ticketId()).orElseThrow();
                            assertThat(persisted.getStatus()).isEqualTo(TicketStatus.IN_PROGRESS);
                            assertThat(persisted.getResolvedBy()).isNull();
                            assertThat(persisted.getResolvedAt()).isNull();
                            assertThat(persisted.getResolutionSummary()).isNull();
                        });
            } finally {
                TenantContext.clear();
            }

            // 5. Staff closes ticket -> CLOSED; further /resolve -> 409 Conflict
            ResponseEntity<TicketResponse> closed =
                    fixture.restClient()
                            .patch()
                            .uri(
                                    "/api/v1/{slug}/tickets/{id}/status",
                                    fixture.tenantSlug(),
                                    fixture.ticketId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                            .header("Idempotency-Key", "idem-close-" + suffix)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new UpdateTicketStatusRequest(TicketStatus.CLOSED))
                            .retrieve()
                            .toEntity(TicketResponse.class);
            assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.OK);

            ResponseEntity<String> resolveClosed =
                    fixture.restClient()
                            .patch()
                            .uri(
                                    "/api/v1/{slug}/tickets/{id}/resolve",
                                    fixture.tenantSlug(),
                                    fixture.ticketId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fixture.agentToken())
                            .header("Idempotency-Key", "idem-resolve-closed-" + suffix)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(new ResolveTicketRequest("Should fail"))
                            .retrieve()
                            .toEntity(String.class);
            assertThat(resolveClosed.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        }
    }

    private LifecycleFixture setupLifecycleFixture(String suffix) {
        String tenantSlug = "tenant_life_" + suffix;
        TenantEntity tenant =
                tenantRepository.saveAndFlush(
                        TenantEntity.builder()
                                .name("Lifecycle Tenant " + suffix)
                                .slug(tenantSlug)
                                .build());
        UUID tenantId = Objects.requireNonNull(tenant.getId());

        AtomicReference<UUID> agentIdRef = new AtomicReference<>();
        TenantContext.setTenantId(tenantId);
        try {
            rlsTransactionHelper.execute(
                    () ->
                            agentIdRef.set(
                                    Objects.requireNonNull(
                                            userRepository
                                                    .saveAndFlush(
                                                            UserEntity.builder()
                                                                    .tenantId(tenantId)
                                                                    .keycloakId(
                                                                            "kc-agent-" + suffix)
                                                                    .email(
                                                                            "agent-"
                                                                                    + suffix
                                                                                    + "@acme.com")
                                                                    .firstName("Alex")
                                                                    .lastName("Agent")
                                                                    .role(UserRole.SUPPORT_AGENT)
                                                                    .build())
                                                    .getId())));
        } finally {
            TenantContext.clear();
        }
        UUID agentId = agentIdRef.get();

        String customerToken = "customer-token-" + suffix;
        String staleCustomerToken = "stale-customer-token-" + suffix;
        String agentToken = "agent-token-" + suffix;
        stubJwt(
                customerToken,
                "kc-cust-" + suffix,
                "cust-" + suffix + "@acme.com",
                tenantId,
                "CUSTOMER_USER");
        stubJwt(
                staleCustomerToken,
                "kc-cust-" + suffix,
                "cust-" + suffix + "@acme.com",
                tenantId,
                "SUPPORT_AGENT");
        stubJwt(
                agentToken,
                "kc-agent-" + suffix,
                "agent-" + suffix + "@acme.com",
                tenantId,
                "SUPPORT_AGENT");

        RestClient restClient =
                RestClient.builder()
                        .requestFactory(new JdkClientHttpRequestFactory())
                        .baseUrl("http://localhost:" + port)
                        .defaultStatusHandler(status -> true, (req, res) -> {})
                        .build();

        ResponseEntity<TicketResponse> created =
                restClient
                        .post()
                        .uri("/api/v1/{slug}/tickets", tenantSlug)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .header("Idempotency-Key", "idem-create-" + suffix)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(
                                new CreateTicketRequest(
                                        "API 500 error",
                                        "Fails on invoice export",
                                        TicketPriority.HIGH,
                                        null))
                        .retrieve()
                        .toEntity(TicketResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID ticketId = Objects.requireNonNull(Objects.requireNonNull(created.getBody()).id());

        return new LifecycleFixture(
                tenantId,
                tenantSlug,
                agentId,
                ticketId,
                customerToken,
                staleCustomerToken,
                agentToken,
                restClient);
    }

    private void stubJwt(String token, String subject, String email, UUID tenantId, String role) {
        when(jwtDecoder.decode(token))
                .thenReturn(
                        Jwt.withTokenValue(token)
                                .header("alg", "none")
                                .subject(subject)
                                .claim("email", email)
                                .claim("tenant_id", tenantId.toString())
                                .claim("realm_access", Map.of("roles", List.of(role)))
                                .issuedAt(Instant.now())
                                .expiresAt(Instant.now().plusSeconds(300))
                                .build());
    }

    private record LifecycleFixture(
            UUID tenantId,
            String tenantSlug,
            UUID agentId,
            UUID ticketId,
            String customerToken,
            String staleCustomerToken,
            String agentToken,
            RestClient restClient) {}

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

    private ConsumerRecord<String, String> pollForTicketEvent(
            Consumer<String, String> consumer, UUID ticketId, String expectedEventType) {
        ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(300));
        for (ConsumerRecord<String, String> consumerRecord : records) {
            if (ticketId.toString().equals(consumerRecord.key())
                    && expectedEventType.equals(
                            headerValue(consumerRecord, KafkaEventHeaders.EVENT_TYPE))) {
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
