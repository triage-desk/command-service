package dev.eyad_sharkawy.triage_desk.command_service.integration;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("integration")
public class RlsTransactionHelper {

    @Transactional
    public void execute(Runnable action) {
        action.run();
    }
}
