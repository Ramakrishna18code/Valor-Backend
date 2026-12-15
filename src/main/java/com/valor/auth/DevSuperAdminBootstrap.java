package com.valor.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Creates the explicitly configured local administrator only when it is absent. */
@Component
@Profile("dev & !prod")
class DevSuperAdminBootstrap implements ApplicationRunner {
    private final UserRepo users;
    private final PasswordEncoder passwordEncoder;
    private final boolean enabled;
    private final String configuredEmail;
    private final String configuredPassword;
    private final String adminEmail;
    private final String adminPassword;

    @Autowired
    DevSuperAdminBootstrap(
            UserRepo users,
            PasswordEncoder passwordEncoder,
            @Value("${dev.bootstrap.enabled:false}") boolean enabled,
            @Value("${dev.bootstrap.super-admin-email:}") String configuredEmail,
            @Value("${dev.bootstrap.super-admin-password:}") String configuredPassword,
            @Value("${dev.bootstrap.admin-email:}") String adminEmail,
            @Value("${dev.bootstrap.admin-password:}") String adminPassword) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.enabled = enabled;
        this.configuredEmail = configuredEmail;
        this.configuredPassword = configuredPassword; this.adminEmail=adminEmail; this.adminPassword=adminPassword;
    }
    DevSuperAdminBootstrap(UserRepo users, PasswordEncoder passwordEncoder, boolean enabled, String configuredEmail, String configuredPassword) {
        this(users, passwordEncoder, enabled, configuredEmail, configuredPassword, null, null);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) return;

        String email = configuredEmail == null ? "" : configuredEmail.trim().toLowerCase(Locale.ROOT);
        provision(email,configuredPassword,Role.SUPER_ADMIN);
        if(adminEmail!=null&&!adminEmail.isBlank()||adminPassword!=null&&!adminPassword.isBlank()) provision(adminEmail,adminPassword,Role.ADMIN);
    }
    private void provision(String rawEmail,String password,Role role){String email=rawEmail==null?"":rawEmail.trim().toLowerCase(Locale.ROOT);if(!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))throw new IllegalStateException("Development bootstrap requires a valid configured email.");if(password==null||password.isBlank()||password.getBytes(StandardCharsets.UTF_8).length>72)throw new IllegalStateException("Development bootstrap requires a configured password of at most 72 UTF-8 bytes.");var existing=users.findByEmail(email);if(existing.isPresent()){if(existing.get().getRole()!=role)throw new IllegalStateException("Development bootstrap email belongs to a different role: "+email);return;}User user=new User();user.setEmail(email);user.setPasswordHash(passwordEncoder.encode(password));user.setRole(role);user.setActive(true);users.saveAndFlush(user);}
}
