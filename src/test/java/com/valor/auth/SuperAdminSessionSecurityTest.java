package com.valor.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.persistence.EntityManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SuperAdminSessionSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired PasswordEncoder encoder;
    @Autowired EntityManager entityManager;

    @Test
    void superAdminSessionIsValidBeforeBoundaryAndActivityDoesNotAcceptClientTimestamp() throws Exception {
        Credentials c = login("SUPER_ADMIN");
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + c.access))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/activity").header("Authorization", "Bearer " + c.access)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lastActivityAt\":\"2000-01-01T00:00:00\"}"))
                .andExpect(status().isOk());
        LocalDateTime expiry = db.queryForObject("select session_expires_at from refresh_tokens where token_hash=?", LocalDateTime.class, AuthService.hash(c.refresh));
        org.junit.jupiter.api.Assertions.assertTrue(expiry.isAfter(LocalDateTime.now().plusMinutes(29)));
    }

    @Test
    void expiredSuperAdminAccessAndRefreshCannotBeRevivedByActivity() throws Exception {
        Credentials c = login("SUPER_ADMIN");
        db.update("update refresh_tokens set session_expires_at=? where token_hash=?", LocalDateTime.now().minusSeconds(1), AuthService.hash(c.refresh));
        entityManager.clear();

        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + c.access))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/activity").header("Authorization", "Bearer " + c.access)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", c.refresh))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", c.refresh))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void regularAdminDoesNotReceiveSuperAdminIdleEnforcement() throws Exception {
        Credentials c = login("ADMIN");
        db.update("update refresh_tokens set last_activity_at=? where token_hash=?", LocalDateTime.now().minusMinutes(45), AuthService.hash(c.refresh));
        entityManager.clear();
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + c.access))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", c.refresh))))
                .andExpect(status().isOk());
    }

    private Credentials login(String role) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String password = "security-test-password";
        db.update("insert into users(email,password_hash,role,is_active,is_locked,created_at,updated_at) values(?,?,?,true,false,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", email, encoder.encode(password), role);
        String body = json.writeValueAsString(Map.of("email", email, "password", password));
        String response = mvc.perform(post("/api/v1/auth/login/admin").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var data = json.readTree(response).get("data");
        return new Credentials(data.get("accessToken").asText(), data.get("refreshToken").asText());
    }

    private record Credentials(String access, String refresh) { }
}
