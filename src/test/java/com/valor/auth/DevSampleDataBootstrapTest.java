package com.valor.auth;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class DevSampleDataBootstrapTest {
    @Test
    void runsTheSeedWithTheConfiguredSuperAdminAndPassword() {
        UserRepo users = mock(UserRepo.class);
        DevBootstrap seed = mock(DevBootstrap.class);
        User admin = new User();
        admin.setRole(Role.SUPER_ADMIN);
        when(users.findByEmail("superadmin@valor.local")).thenReturn(Optional.of(admin));

        new DevSampleDataBootstrap(users, seed, true, " SuperAdmin@Valor.Local ", "sample-password")
                .run(new DefaultApplicationArguments());

        verify(seed).seedSampleData(admin, "sample-password");
    }
}
