package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.outbox;

import dev.eyad_sharkawy.triage_desk.command_service.application.event.OutboxEventReadyEvent;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.OutboxEventEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.OutboxEventStatus;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OutboxProperties;
import dev.eyad_sharkawy.triage_desk.command_service.repository.OutboxEventRepository;
import dev.eyad_sharkawy.triage_desk.common.context.TenantContext;
import dev.eyad_sharkawy.triage_desk.common.events.KafkaEventHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jspecify.annotations.NullMarked;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@NullMarked
@RequiredArgsConstructor
public class OutboxEventPublisher {

    private static final String SERVICE_NAME = "triage-command-service";

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxProperties outboxProperties;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onOutboxEventReady(OutboxEventReadyEvent event) {
        log.debug("Handling immediate outbox dispatch for event {}", event.outboxEventId());
        outboxEventRepository
                .findById(event.outboxEventId())
                .ifPresent(
                        outboxEvent -> {
                            if (outboxEvent.getStatus() == OutboxEventStatus.PENDING) {
                                publishSingleEvent(outboxEvent);
                            }
                        });
    }

    @Scheduled(fixedDelayString = "${app.outbox.polling-delay-ms:30000}")
    @Transactional
    public void publishPendingEvents() {
        List<OutboxEventEntity> pendingEvents =
                outboxEventRepository.findPendingEventsForProcessing(outboxProperties.batchSize());

        if (pendingEvents.isEmpty()) {
            return;
        }

        log.info("Processing {} pending outbox event(s)", pendingEvents.size());

        for (OutboxEventEntity event : pendingEvents) {
            publishSingleEvent(event);
        }
    }

    private void publishSingleEvent(OutboxEventEntity event) {
        UUID tenantId = event.getTenantId();
        TenantContext.setTenantId(tenantId);

        String partitionKey = event.getAggregateId().toString();

        ProducerRecord<String, String> producerRecord =
                new ProducerRecord<>(outboxProperties.topic(), partitionKey, event.getPayload());

        producerRecord
                .headers()
                .add(
                        KafkaEventHeaders.SOURCE_SERVICE,
                        SERVICE_NAME.getBytes(StandardCharsets.UTF_8));
        producerRecord
                .headers()
                .add(
                        KafkaEventHeaders.TENANT_ID,
                        tenantId.toString().getBytes(StandardCharsets.UTF_8));
        producerRecord
                .headers()
                .add(
                        KafkaEventHeaders.EVENT_TYPE,
                        event.getEventType().getBytes(StandardCharsets.UTF_8));

        try {
            kafkaTemplate.send(producerRecord).get(5, TimeUnit.SECONDS);

            event.setStatus(OutboxEventStatus.PUBLISHED);
            event.setProcessedAt(Instant.now());
            event.setErrorMessage(null);
            log.info(
                    "Outbox event {} (type: {}, aggregate: {}) published successfully to Kafka"
                            + " topic '{}'",
                    event.getId(),
                    event.getEventType(),
                    event.getAggregateId(),
                    outboxProperties.topic());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            handleEventExceptions(event, ex);
        } catch (ExecutionException | TimeoutException ex) {
            handleEventExceptions(event, ex);
        } finally {
            TenantContext.clear();
        }
    }

    private void handleEventExceptions(OutboxEventEntity event, Exception ex) {
        int newRetryCount = event.getRetryCount() + 1;
        event.setRetryCount(newRetryCount);
        event.setErrorMessage(ex.getMessage());
        if (newRetryCount >= outboxProperties.maxRetries()) {
            event.setStatus(OutboxEventStatus.FAILED);
            log.error(
                    "Outbox event {} marked FAILED after {} retries: {}",
                    event.getId(),
                    newRetryCount,
                    ex.getMessage());
        } else {
            log.warn(
                    "Failed to publish outbox event {} (retry {}/{}): {}",
                    event.getId(),
                    newRetryCount,
                    outboxProperties.maxRetries(),
                    ex.getMessage());
        }
    }
}
