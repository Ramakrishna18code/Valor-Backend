package com.valor.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

class DevAdminBootstrapTest {
    @Test
    void repairsOnlyTheConfiguredExistingAdmin() {
        UserRepo users = mock(UserRepo.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        User admin = new User();
        admin.setEmail("admin@valor.local");
        admin.setRole(Role.ADMIN);
        admin.setPasswordHash("old-hash");
        admin.setActive(false);
        admin.setLocked(true);
        admin.setFailedLoginAttempts(3);
        when(users.findByEmail("admin@valor.local")).thenReturn(Optional.of(admin));
        when(encoder.matches("new-local-password", "old-hash")).thenReturn(false);
        when(encoder.encode("new-local-password")).thenReturn("new-hash");

        new DevAdminBootstrap(users, encoder, true, " Admin@Valor.Local ", "new-local-password", "superadmin@valor.local")
                .run(new DefaultApplicationArguments());

        verify(users).saveAndFlush(admin);
        assertEquals("new-hash", admin.getPasswordHash());
        assertTrue(admin.isActive());
        assertFalse(admin.isLocked());
        assertEquals(0, admin.getFailedLoginAttempts());
    }

    @Test
    void skipsAdminProvisioningWhenNoAdminCredentialsWereConfigured() {
        UserRepo users = mock(UserRepo.class);
        new DevAdminBootstrap(users, mock(PasswordEncoder.class), true, "", "", "superadmin@valor.local")
                .run(new DefaultApplicationArguments());
        org.mockito.Mockito.verifyNoInteractions(users);
    }

    @Test
    void convertsAnOldSuperAdminAtTheConfiguredAdminAddress() {
        UserRepo users = mock(UserRepo.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        User oldSuperAdmin = new User();
        oldSuperAdmin.setEmail("admin@valor.local");
        oldSuperAdmin.setRole(Role.SUPER_ADMIN);
        when(users.findByEmail("admin@valor.local")).thenReturn(Optional.of(oldSuperAdmin));
        when(encoder.encode("new-local-password")).thenReturn("new-hash");

        new DevAdminBootstrap(users, encoder, true, "admin@valor.local", "new-local-password", "superadmin@valor.local")
                .run(new DefaultApplicationArguments());

        verify(users).saveAndFlush(oldSuperAdmin);
        assertEquals(Role.ADMIN, oldSuperAdmin.getRole());
        assertEquals("new-hash", oldSuperAdmin.getPasswordHash());
    }
}
