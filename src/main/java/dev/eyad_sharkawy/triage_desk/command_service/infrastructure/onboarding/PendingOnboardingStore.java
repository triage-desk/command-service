package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.onboarding;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.eyad_sharkawy.triage_desk.command_service.application.dto.PendingTenantOnboarding;
import dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config.OnboardingProperties;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis store managing short-lived pending tenant onboarding payloads and verification locks. */
@Slf4j
@Component
@NullMarked
@RequiredArgsConstructor
public class PendingOnboardingStore {

    private static final String PENDING_KEY_PREFIX = "onboarding:pending:";
    private static final String LOCK_KEY_PREFIX = "onboarding:lock:";
    private static final String LOCK_VALUE = "LOCKED";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final OnboardingProperties onboardingProperties;

    /** Stores a pending onboarding payload in Redis with the configured verification TTL. */
    public void savePending(String token, PendingTenantOnboarding payload) {
        String key = PENDING_KEY_PREFIX + token;
        try {
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.opsForValue().set(key, json, onboardingProperties.verificationTtl());
            log.debug(
                    "Stored pending onboarding for slug '{}' with TTL {}",
                    payload.tenantSlug(),
                    onboardingProperties.verificationTtl());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize pending onboarding payload", ex);
        }
    }

    /** Retrieves a pending onboarding payload by token if it exists and has not expired. */
    public Optional<PendingTenantOnboarding> findPending(String token) {
        String json = redisTemplate.opsForValue().get(PENDING_KEY_PREFIX + token);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, PendingTenantOnboarding.class));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize pending onboarding payload", ex);
        }
    }

    /** Deletes a pending onboarding payload after provisioning or rollback. */
    public void deletePending(String token) {
        redisTemplate.delete(PENDING_KEY_PREFIX + token);
    }

    /** Acquires a short-lived lock to prevent concurrent verification of the same token. */
    public boolean acquireVerificationLock(String token) {
        Boolean acquired =
                redisTemplate
                        .opsForValue()
                        .setIfAbsent(
                                LOCK_KEY_PREFIX + token,
                                LOCK_VALUE,
                                onboardingProperties.verificationLockTtl());
        return Boolean.TRUE.equals(acquired);
    }

    /** Releases the verification concurrency lock for the given token. */
    public void releaseVerificationLock(String token) {
        redisTemplate.delete(LOCK_KEY_PREFIX + token);
    }
}
