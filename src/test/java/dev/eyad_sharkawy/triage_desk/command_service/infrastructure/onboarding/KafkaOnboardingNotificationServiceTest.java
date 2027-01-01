package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingNotificationException;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.JacksonConfig;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import dev.eyad_sharkawy.triage_desk.common.events.TenantVerificationRequestedEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

class KafkaOnboardingNotificationServiceTest {

    private KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();
    private KafkaOnboardingNotificationService notificationService;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        OnboardingProperties properties =
                new OnboardingProperties(
                        Duration.ofMinutes(30),
                        Duration.ofSeconds(30),
                        "http://localhost:4200/onboarding/verify",
                        "triage-desk.command.notifications",
                        "/triage-desk");
        notificationService =
                new KafkaOnboardingNotificationService(kafkaTemplate, objectMapper, properties);
    }

    @SuppressWarnings("unchecked")
    @Test
    void shouldPublishVerificationEventToNotificationTopic() throws Exception {
        Instant now = Instant.parse("2026-12-02T12:00:00Z");
        TenantVerificationRequestedEvent event =
                new TenantVerificationRequestedEvent(
                        UUID.randomUUID(),
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "tok-123",
                        "http://localhost:4200/onboarding/verify?token=tok-123",
                        now,
                        now.plusSeconds(1800));

        CompletableFuture<SendResult<String, String>> future =
                CompletableFuture.completedFuture(mock(SendResult.class));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(future);

        notificationService.sendVerificationEmail(event);

        ArgumentCaptor<ProducerRecord<String, String>> recordCaptor =
                ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(recordCaptor.capture());

        ProducerRecord<String, String> producerRecord = recordCaptor.getValue();
        assertThat(producerRecord.topic()).isEqualTo("triage-desk.command.notifications");
        assertThat(producerRecord.key()).isEqualTo("tenant_acme_123456");
        assertThat(
                        new String(
                                producerRecord.headers().lastHeader("X-Source-Service").value(),
                                StandardCharsets.UTF_8))
                .isEqualTo("triage-command-service");
        assertThat(
                        new String(
                                producerRecord.headers().lastHeader("X-Event-Type").value(),
                                StandardCharsets.UTF_8))
                .isEqualTo("TenantVerificationRequested");

        TenantVerificationRequestedEvent serialized =
                objectMapper.readValue(
                        producerRecord.value(), TenantVerificationRequestedEvent.class);
        assertThat(serialized).isEqualTo(event);
    }

    @SuppressWarnings("unchecked")
    @Test
    void shouldThrowOnboardingNotificationExceptionWhenKafkaFails() {
        Instant now = Instant.now();
        TenantVerificationRequestedEvent event =
                new TenantVerificationRequestedEvent(
                        UUID.randomUUID(),
                        "Acme Corp",
                        "tenant_acme_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "tok-123",
                        "http://localhost:4200/onboarding/verify?token=tok-123",
                        now,
                        now.plusSeconds(1800));

        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new ExecutionException(new RuntimeException("Broker down")));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failed);

        assertThatThrownBy(() -> notificationService.sendVerificationEmail(event))
                .isInstanceOf(OnboardingNotificationException.class);
    }
}
