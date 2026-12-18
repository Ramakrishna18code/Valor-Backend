package com.valor.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the explicitly configured local admin usable without changing other accounts. */
@Component
@Profile("dev & !prod")
@Order(20)
class DevAdminBootstrap implements ApplicationRunner {
    private final UserRepo users;
    private final PasswordEncoder encoder;
    private final boolean enabled;
    private final String configuredEmail;
    private final String configuredPassword;
    private final String configuredSuperAdminEmail;

    DevAdminBootstrap(UserRepo users, PasswordEncoder encoder,
            @Value("${dev.bootstrap.enabled:false}") boolean enabled,
            @Value("${dev.bootstrap.admin-email:}") String configuredEmail,
            @Value("${dev.bootstrap.admin-password:}") String configuredPassword,
            @Value("${dev.bootstrap.super-admin-email:}") String configuredSuperAdminEmail) {
        this.users = users;
        this.encoder = encoder;
        this.enabled = enabled;
        this.configuredEmail = configuredEmail;
        this.configuredPassword = configuredPassword;
        this.configuredSuperAdminEmail = configuredSuperAdminEmail;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        if ((configuredEmail == null || configuredEmail.isBlank())
                && (configuredPassword == null || configuredPassword.isBlank())) return;

        String email = configuredEmail == null ? "" : configuredEmail.trim().toLowerCase(Locale.ROOT);
        if (!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new IllegalStateException("Development admin bootstrap requires a valid admin email.");
        }
        if (configuredPassword == null || configuredPassword.isBlank()
                || configuredPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Development admin bootstrap requires a password of at most 72 UTF-8 bytes.");
        }

        User admin = users.findByEmail(email).orElseGet(() -> {
            User created = new User();
            created.setEmail(email);
            created.setRole(Role.ADMIN);
            return created;
        });
        boolean changed = admin.getId() == null;
        if (admin.getRole() == Role.SUPER_ADMIN && !email.equalsIgnoreCase(configuredSuperAdminEmail.trim())) {
            admin.setRole(Role.ADMIN);
            changed = true;
        } else if (admin.getRole() != Role.ADMIN) {
            throw new IllegalStateException("Development admin email belongs to a different role.");
        }
        if (admin.getPasswordHash() == null || !encoder.matches(configuredPassword, admin.getPasswordHash())) {
            admin.setPasswordHash(encoder.encode(configuredPassword));
            changed = true;
        }
        if (!admin.isActive() || admin.isLocked() || admin.getFailedLoginAttempts() != 0 || admin.getLockedUntil() != null) {
            admin.setActive(true);
            admin.setLocked(false);
            admin.setFailedLoginAttempts(0);
            admin.setLockedUntil(null);
            changed = true;
        }
        if (changed) users.saveAndFlush(admin);
    }
}
