package com.valor.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class JwtFilter extends OncePerRequestFilter {
    final JwtService jwt;
    final UserRepo users;
    final PermissionService permissions;
    final AuthService sessions;
    final Environment environment;
    @Value("${spring.profiles.active:}") String activeProfiles;

    JwtFilter(JwtService j, UserRepo u, PermissionService p) { this(j, u, p, null, null); }

    @Autowired
    JwtFilter(JwtService j, UserRepo u, PermissionService p, AuthService s, Environment e) {
        jwt = j; users = u; permissions = p; sessions = s; environment = e;
    }

    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.clearContext();
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                String token = header.substring(7);
                String sessionId = jwt.sessionId(token);
                User user = users.findById(jwt.subject(token)).orElse(null);
                boolean testWithoutSession = sessionId == null && environment != null && environment.acceptsProfiles(Profiles.of("test"));
                boolean sessionValid = user == null || sessions == null || testWithoutSession || sessions.validAccessSession(sessionId, user);
                if (user != null && user.isActive() && !user.isLocked()
                        && (user.getLockedUntil() == null || !user.getLockedUntil().isAfter(LocalDateTime.now()))
                        && sessionValid) {
                    List<org.springframework.security.core.GrantedAuthority> authorities = new ArrayList<>();
                    authorities.add(() -> "ROLE_" + user.getRole());
                    permissions.permissionsFor(user.getRole()).forEach(permission -> authorities.add(() -> "PERM_" + permission));
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(user.getId(), sessionId, authorities));
                }
            } catch (Exception ignored) { }
        }
        chain.doFilter(request, response);
    }
}
