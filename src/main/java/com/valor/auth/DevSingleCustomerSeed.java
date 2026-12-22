package com.valor.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Opt-in local development seed for a blank customer account. */
@Component
@Profile("dev & !prod")
class DevSingleCustomerSeed implements ApplicationRunner {
    private final UserRepo users;
    private final CustomerRepo customers;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    DevSingleCustomerSeed(UserRepo users, CustomerRepo customers, PasswordEncoder encoder,
            @Value("${valor.dev.seed.customer.email:}") String email,
            @Value("${valor.dev.seed.customer.password:}") String password) {
        this.users = users;
        this.customers = customers;
        this.encoder = encoder;
        this.email = email.trim().toLowerCase();
        this.password = password;
    }

    @Override
    @Transactional
    public void run(org.springframework.boot.ApplicationArguments args) {
        if (email.isBlank() || password.isBlank()) return;
        User existing = users.findByEmail(email).orElse(null);
        if (existing != null) {
            if (existing.getRole() != Role.CUSTOMER) {
                throw new IllegalStateException("Development seed email belongs to a non-customer account: " + email);
            }
            existing.setPasswordHash(encoder.encode(password));
            existing.setActive(true);
            existing.setLocked(false);
            existing.setFailedLoginAttempts(0);
            existing.setLockedUntil(null);
            users.saveAndFlush(existing);
            return;
        }

        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(encoder.encode(password));
        user.setRole(Role.CUSTOMER);
        user.setActive(true);
        user.setLocked(false);
        users.saveAndFlush(user);

        CustomerProfile profile = new CustomerProfile();
        profile.setUser(user);
        profile.setFullName("New Customer");
        profile.setHasLift(false);
        customers.saveAndFlush(profile);
    }
}
