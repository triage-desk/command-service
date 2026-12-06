package dev.eyad_sharkawy.triage_desk.command_service.infrastructure.config;

import org.jspecify.annotations.NullMarked;
import org.keycloak.OAuth2Constants;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.KeycloakBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@NullMarked
public class KeycloakAdminConfig {

    @Bean
    public Keycloak keycloakAdminClient(
            @Value("${keycloak.auth-server-url:http://localhost:8080}") String serverUrl,
            @Value("${keycloak.realm:triage-desk}") String realm,
            @Value("${keycloak.admin.client-id:triage-admin-client}") String clientId,
            @Value("${keycloak.admin.client-secret:}") String clientSecret) {

        return KeycloakBuilder.builder()
                .serverUrl(serverUrl)
                .realm(realm)
                .grantType(OAuth2Constants.CLIENT_CREDENTIALS)
                .clientId(clientId)
                .clientSecret(clientSecret)
                .build();
    }
}
