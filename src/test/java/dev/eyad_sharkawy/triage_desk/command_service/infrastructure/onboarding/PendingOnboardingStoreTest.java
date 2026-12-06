package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.JacksonConfig;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class PendingOnboardingStoreTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();
    private OnboardingProperties properties;
    private PendingOnboardingStore store;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        properties =
                new OnboardingProperties(
                        Duration.ofMinutes(25),
                        Duration.ofSeconds(30),
                        "http://localhost:4200/onboarding/verify",
                        "triage-desk.command.notifications",
                        "/triage-desk");
        store = new PendingOnboardingStore(redisTemplate, objectMapper, properties);
    }

    @Test
    void shouldSaveAndFindPendingOnboardingPayload() throws Exception {
        PendingTenantOnboarding payload =
                new PendingTenantOnboarding(
                        "Acme Corp",
                        "tenant_acme_corp_123456",
                        "owner@acme.com",
                        "Jane",
                        "Doe",
                        "secretPass123",
                        Instant.parse("2026-12-02T12:00:00Z"));
        String expectedJson = objectMapper.writeValueAsString(payload);

        store.savePending("tok-123", payload);

        verify(valueOperations)
                .set("onboarding:pending:tok-123", expectedJson, Duration.ofMinutes(25));

        when(valueOperations.get("onboarding:pending:tok-123")).thenReturn(expectedJson);
        Optional<PendingTenantOnboarding> found = store.findPending("tok-123");

        assertThat(found).contains(payload);
    }

    @Test
    void shouldReturnEmptyWhenPendingTokenMissing() {
        when(valueOperations.get("onboarding:pending:missing")).thenReturn(null);

        assertThat(store.findPending("missing")).isEmpty();
    }

    @Test
    void shouldDeletePendingAndManageVerificationLock() {
        when(valueOperations.setIfAbsent(
                        "onboarding:lock:tok-123", "LOCKED", Duration.ofSeconds(30)))
                .thenReturn(true)
                .thenReturn(false);

        assertThat(store.acquireVerificationLock("tok-123")).isTrue();
        assertThat(store.acquireVerificationLock("tok-123")).isFalse();

        store.deletePending("tok-123");
        store.releaseVerificationLock("tok-123");

        verify(redisTemplate).delete("onboarding:pending:tok-123");
        verify(redisTemplate).delete("onboarding:lock:tok-123");
    }
}
