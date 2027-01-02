package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.event.OutboxEventReadyEvent;
import dev.eyad_sharkawy.triage_desk.command_service.domain.entity.OutboxEventEntity;
import dev.eyad_sharkawy.triage_desk.command_service.domain.enums.OutboxEventStatus;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.JacksonConfig;
import dev.eyad_sharkawy.triage_desk.command_service.repository.OutboxEventRepository;
import dev.eyad_sharkawy.triage_desk.common.events.EventTypes;
import dev.eyad_sharkawy.triage_desk.common.events.TicketAssignedEvent;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class OutboxEventWriterTest {

    @Mock private OutboxEventRepository outboxEventRepository;
    @Mock private ApplicationEventPublisher eventPublisher;

    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();

    @Test
    void shouldPersistOutboxEventAndPublishReadyEvent() {
        OutboxEventWriter writer =
                new OutboxEventWriter(outboxEventRepository, objectMapper, eventPublisher);

        UUID tenantId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();
        UUID agentId = UUID.randomUUID();
        UUID outboxId = UUID.randomUUID();
        TicketAssignedEvent payload =
                new TicketAssignedEvent(ticketId, tenantId, agentId, Instant.now());

        when(outboxEventRepository.save(any(OutboxEventEntity.class)))
                .thenAnswer(
                        inv -> {
                            OutboxEventEntity entity = inv.getArgument(0);
                            entity.setId(outboxId);
                            return entity;
                        });

        UUID returnedId =
                writer.write(tenantId, "Ticket", ticketId, EventTypes.TICKET_ASSIGNED, payload);

        assertThat(returnedId).isEqualTo(outboxId);

        ArgumentCaptor<OutboxEventEntity> captor = ArgumentCaptor.forClass(OutboxEventEntity.class);
        verify(outboxEventRepository).save(captor.capture());
        OutboxEventEntity saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(tenantId);
        assertThat(saved.getAggregateType()).isEqualTo("Ticket");
        assertThat(saved.getAggregateId()).isEqualTo(ticketId);
        assertThat(saved.getEventType()).isEqualTo(EventTypes.TICKET_ASSIGNED);
        assertThat(saved.getStatus()).isEqualTo(OutboxEventStatus.PENDING);
        assertThat(saved.getRetryCount()).isZero();
        assertThat(saved.getPayload()).contains(ticketId.toString(), agentId.toString());

        ArgumentCaptor<OutboxEventReadyEvent> readyCaptor =
                ArgumentCaptor.forClass(OutboxEventReadyEvent.class);
        verify(eventPublisher).publishEvent(readyCaptor.capture());
        assertThat(readyCaptor.getValue().outboxEventId()).isEqualTo(outboxId);
    }

    @Test
    void shouldWrapJsonProcessingExceptionInIllegalStateException() throws Exception {
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        when(failingMapper.writeValueAsString(any()))
                .thenThrow(new JsonProcessingException("Serialization error") {});

        OutboxEventWriter writer =
                new OutboxEventWriter(outboxEventRepository, failingMapper, eventPublisher);

        UUID tenantId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();
        Object payload = new Object();

        assertThatThrownBy(
                        () ->
                                writer.write(
                                        tenantId,
                                        "Ticket",
                                        ticketId,
                                        EventTypes.TICKET_CREATED,
                                        payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EventTypes.TICKET_CREATED);
    }
}
