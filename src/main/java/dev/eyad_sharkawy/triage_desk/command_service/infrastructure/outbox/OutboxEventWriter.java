package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.event.OutboxEventReadyEvent;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.OutboxEventEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.OutboxEventStatus;
import dev.eyad_sharkawy.triage_desk.command_service.repository.OutboxEventRepository;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@NullMarked
@RequiredArgsConstructor
public class OutboxEventWriter {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    public UUID write(
            UUID tenantId, String aggregateType, UUID aggregateId, String eventType, Object event) {
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize " + eventType + " payload", e);
        }

        OutboxEventEntity outboxEvent =
                OutboxEventEntity.builder()
                        .tenantId(tenantId)
                        .aggregateType(aggregateType)
                        .aggregateId(aggregateId)
                        .eventType(eventType)
                        .payload(payloadJson)
                        .status(OutboxEventStatus.PENDING)
                        .retryCount(0)
                        .build();

        outboxEvent = outboxEventRepository.save(outboxEvent);
        UUID outboxEventId =
                Objects.requireNonNull(
                        outboxEvent.getId(), "Saved outbox event ID must not be null");
        eventPublisher.publishEvent(new OutboxEventReadyEvent(outboxEventId));
        return outboxEventId;
    }
}
