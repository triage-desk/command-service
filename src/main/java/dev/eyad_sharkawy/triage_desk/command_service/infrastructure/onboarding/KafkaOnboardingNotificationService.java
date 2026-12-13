package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.exception.OnboardingNotificationException;
import dev.eyad_sharkawy.triage_desk.command_service.application.service.OnboardingNotificationService;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import dev.eyad_sharkawy.triage_desk.common.events.EventTypes;
import dev.eyad_sharkawy.triage_desk.common.events.KafkaEventHeaders;
import dev.eyad_sharkawy.triage_desk.common.events.TenantVerificationRequestedEvent;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jspecify.annotations.NullMarked;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/**
 * Publishes tenant verification email requests to Kafka for asynchronous delivery by the
 * notification service.
 */
@Slf4j
@Service
@NullMarked
@RequiredArgsConstructor
public class KafkaOnboardingNotificationService implements OnboardingNotificationService {

    private static final String SERVICE_NAME = "triage-command-service";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final OnboardingProperties onboardingProperties;

    @Override
    public void sendVerificationEmail(TenantVerificationRequestedEvent event) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(
                    "Failed to serialize TenantVerificationRequestedEvent payload", ex);
        }

        ProducerRecord<String, String> producerRecord =
                new ProducerRecord<>(
                        onboardingProperties.notificationTopic(), event.tenantSlug(), payloadJson);

        producerRecord
                .headers()
                .add(
                        KafkaEventHeaders.SOURCE_SERVICE,
                        SERVICE_NAME.getBytes(StandardCharsets.UTF_8));
        producerRecord
                .headers()
                .add(
                        KafkaEventHeaders.EVENT_TYPE,
                        EventTypes.TENANT_VERIFICATION_REQUESTED.getBytes(StandardCharsets.UTF_8));

        try {
            kafkaTemplate.send(producerRecord).get(5, TimeUnit.SECONDS);
            log.info(
                    "Published {} event '{}' for tenant slug '{}' to topic '{}'",
                    EventTypes.TENANT_VERIFICATION_REQUESTED,
                    event.eventId(),
                    event.tenantSlug(),
                    onboardingProperties.notificationTopic());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new OnboardingNotificationException(
                    "Interrupted while publishing tenant verification event", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new OnboardingNotificationException(
                    "Failed to publish tenant verification event to Kafka", ex);
        }
    }
}
