package com.valor.auth;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:amc-coverage-security;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AmcCoverageSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepo users;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder encoder;

    private String token(Role role) {
        var user = new User();
        user.setEmail(UUID.randomUUID() + "@coverage.test");
        user.setPasswordHash(encoder.encode("LocalTestPassword123"));
        user.setRole(role);
        return "Bearer " + jwt.issue(users.saveAndFlush(user));
    }

    @Test void adminCanOpenPlanAndRunCoverageCheck() throws Exception {
        String admin = token(Role.ADMIN);
        mvc.perform(get("/api/v1/admin/service-requests/999999999/coverage-plan").header("Authorization", admin))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/admin/service-requests/999999999/assess-coverage").header("Authorization", admin))
                .andExpect(status().isNotFound());
    }

    @Test void technicianCannotEditPlanOrRunAdminCoverageCheck() throws Exception {
        String technician = token(Role.TECHNICIAN);
        mvc.perform(get("/api/v1/admin/service-requests/999999999/coverage-plan").header("Authorization", technician))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/service-requests/999999999/assess-coverage").header("Authorization", technician))
                .andExpect(status().isForbidden());
    }
}
