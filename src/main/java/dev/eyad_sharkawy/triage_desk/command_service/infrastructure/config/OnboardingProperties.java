package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config;

import java.time.Duration;
import org.jspecify.annotations.NullMarked;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration properties for strict verify-before-create tenant onboarding. */
@NullMarked
@ConfigurationProperties(prefix = "app.onboarding")
public record OnboardingProperties(
        Duration verificationTtl,
        Duration verificationLockTtl,
        String verificationBaseUrl,
        String notificationTopic,
        String workspacePathPrefix) {

    public OnboardingProperties {
        verificationTtl =
                (verificationTtl != null
                                && !verificationTtl.isNegative()
                                && !verificationTtl.isZero())
                        ? verificationTtl
                        : Duration.ofMinutes(30);
        verificationLockTtl =
                (verificationLockTtl != null
                                && !verificationLockTtl.isNegative()
                                && !verificationLockTtl.isZero())
                        ? verificationLockTtl
                        : Duration.ofSeconds(30);
        verificationBaseUrl =
                (verificationBaseUrl != null && !verificationBaseUrl.isBlank())
                        ? verificationBaseUrl
                        : "http://localhost:4200/onboarding/verify";
        notificationTopic =
                (notificationTopic != null && !notificationTopic.isBlank())
                        ? notificationTopic
                        : "triage-desk.command.notifications";
        workspacePathPrefix =
                (workspacePathPrefix != null && !workspacePathPrefix.isBlank())
                        ? workspacePathPrefix
                        : "/triage-desk";
    }
}
