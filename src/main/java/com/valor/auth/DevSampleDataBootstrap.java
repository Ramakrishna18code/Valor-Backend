package com.valor.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Runs the existing idempotent sample seed only when explicitly enabled in dev. */
@Component
@Profile("dev & !prod")
@Order(30)
class DevSampleDataBootstrap implements ApplicationRunner {
    private final UserRepo users;
    private final DevBootstrap seed;
    private final boolean enabled;
    private final String superAdminEmail;
    private final String password;

    DevSampleDataBootstrap(UserRepo users, DevBootstrap seed,
            @Value("${dev.seed.sample-data-enabled:false}") boolean enabled,
            @Value("${dev.bootstrap.super-admin-email:}") String superAdminEmail,
            @Value("${dev.seed.sample-password:}") String password) {
        this.users = users;
        this.seed = seed;
        this.enabled = enabled;
        this.superAdminEmail = superAdminEmail;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        if (password == null || password.isBlank() || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Development sample seed requires a password of at most 72 UTF-8 bytes.");
        }
        String email = superAdminEmail == null ? "" : superAdminEmail.trim().toLowerCase(Locale.ROOT);
        User admin = users.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("Development sample seed requires the configured super admin."));
        if (admin.getRole() != Role.SUPER_ADMIN) {
            throw new IllegalStateException("Development sample seed requires a super admin account.");
        }
        seed.seedSampleData(admin, password);
    }
}
