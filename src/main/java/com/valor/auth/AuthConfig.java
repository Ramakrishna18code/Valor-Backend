package com.valor.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.valor.response.ApiResponse;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.http.HttpMethod;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
class AuthConfig {
    @Bean
    FilterRegistrationBean<JwtFilter> jwtFilterRegistration(JwtFilter jwtFilter) {
        FilterRegistrationBean<JwtFilter> registration = new FilterRegistrationBean<>(jwtFilter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UrlBasedCorsConfigurationSource corsConfigurationSource(@Value("${app.cors.allowed-origins}") String configuredOrigins) {
        List<String> origins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim).filter(origin -> !origin.isEmpty()).distinct().toList();
        if (origins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("CORS requires explicit origins");
        }
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Content-Type", "Authorization", "Accept", "X-Application-Token", "X-Valor-First-Admin-Secret", RequestCorrelationFilter.HEADER));
        // The API uses bearer headers, not cross-origin cookies.
        cors.setAllowCredentials(false);
        cors.setExposedHeaders(List.of(RequestCorrelationFilter.HEADER));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    @Bean
    SecurityFilterChain filter(HttpSecurity http, JwtFilter jwt, ObjectMapper json,
            UrlBasedCorsConfigurationSource corsConfigurationSource) throws Exception {
        return http.cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> {
                            response.setStatus(401);
                            response.setContentType("application/json");
                            json.writeValue(response.getOutputStream(), ApiResponse.error("Authentication required", 401));
                        })
                        .accessDeniedHandler((request, response, exception) -> {
                            response.setStatus(403);
                            response.setContentType("application/json");
                            json.writeValue(response.getOutputStream(), ApiResponse.error("You do not have permission to access this information.", 403));
                        }))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers("/ws/**").permitAll()
                        .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**",
                                "/api/v1/health", "/api/v1/health/", "/error").permitAll()
                        .requestMatchers("/api/v1/webhooks/razorpay", "/api/v1/webhooks/whatsapp").permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/register",
                                "/api/v1/auth/register/email/start",
                                "/api/v1/auth/register/email/resend",
                                "/api/v1/auth/register/email/verify",
                                "/api/v1/auth/first-admin",
                                "/api/v1/auth/login/customer",
                                "/api/v1/auth/login/admin",
                                "/api/v1/auth/login/technician",
                                "/api/v1/auth/otp/send",
                                "/api/v1/auth/otp/resend",
                                "/api/v1/auth/otp/verify",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/set-password",
                                "/api/v1/public/website-enquiries").permitAll()
                        .requestMatchers("/api/v1/technician-applications", "/api/v1/technician-applications/**").permitAll()
                        .requestMatchers("/api/v1/admin/technician-applications", "/api/v1/admin/technician-applications/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/customers/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/v1/wallet", "/api/v1/wallet/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/v1/customer/pricing-catalogue").hasRole("CUSTOMER")
                        .requestMatchers("/api/v1/admin/dashboard/summary").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/admin/technicians").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/settings").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/service-reminders", "/api/v1/admin/service-reminders/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/service-estimates", "/api/v1/admin/service-estimates/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/pricing-catalogue").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/admin/permissions", "/api/v1/admin/roles", "/api/v1/admin/roles/**").hasAuthority("PERM_ROLE_READ")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/v1/admin/roles/*/permissions").hasAuthority("PERM_ROLE_WRITE")
                        .requestMatchers("/api/v1/admin/audit-logs", "/api/v1/admin/audit-logs/**").hasAuthority("PERM_AUDIT_READ")
                        .requestMatchers("/api/v1/admin/communications", "/api/v1/admin/communications/**", "/api/v1/admin/whatsapp-booking/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/website-enquiries", "/api/v1/admin/website-enquiries/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/part-categories", "/api/v1/admin/part-categories/**", "/api/v1/admin/parts", "/api/v1/admin/parts/**", "/api/v1/admin/part-requests", "/api/v1/admin/part-requests/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/customers", "/api/v1/admin/customers/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/checklist-templates", "/api/v1/admin/checklist-templates/**",
                                "/api/v1/admin/technicians/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/checklists", "/api/v1/admin/checklists/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/service-visits/**", "/api/v1/admin/visit-change-requests/**").hasAnyRole("ADMIN","SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/transactions", "/api/v1/admin/transactions/**", "/api/v1/admin/transactions.csv",
                                "/api/v1/admin/reconciliation/invoices", "/api/v1/admin/reports/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/installations/**", "/api/v1/admin/config/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/protection/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/payments/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/company-cash/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/finance-workflow/**").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/reassignment-requests", "/api/v1/admin/reassignment-requests/**", "/api/v1/admin/service-requests/*/assignment-history", "/api/v1/admin/service-requests/*/pending-reassignment").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/amc-contracts/*/entitlements", "/api/v1/admin/service-requests/*/coverage-decisions", "/api/v1/admin/service-requests/*/assess-coverage", "/api/v1/admin/service-requests/*/coverage-plan").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/quotations/**", "/api/v1/admin/service-requests/*/quotation-drafts").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/v1/admin/service-requests/*/priority").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/v1/admin/service-requests/*/lift").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/admin/service-bills").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/admin/**").hasRole("SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/v1/payments/*/status", "/api/v1/invoices/*/status",
                                "/api/v1/support-tickets/*/status", "/api/v1/amc-renewal-requests/*/quote", "/api/v1/amc-renewal-requests/*/status")
                                .hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/invoices").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/payments/cash/otp/verify")
                                .hasAnyRole("TECHNICIAN", "ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/payments", "/api/v1/payments/**", "/api/v1/invoices", "/api/v1/invoices/**",
                                "/api/v1/amc-renewal-requests", "/api/v1/amc-renewal-requests/**")
                                .hasAnyRole("CUSTOMER", "ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/support-tickets", "/api/v1/support-tickets/**")
                                .hasAnyRole("CUSTOMER", "ADMIN", "SUPER_ADMIN", "TECHNICIAN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/notifications")
                                .hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/technician/**").hasRole("TECHNICIAN")
                        .requestMatchers("/api/v1/parts", "/api/v1/parts/**")
                                .hasAnyRole("CUSTOMER", "TECHNICIAN", "ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/service-requests")
                                .hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/service-requests")
                                .hasAnyRole("CUSTOMER", "ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/service-requests/*/assignments/*/accept").hasRole("TECHNICIAN")
                        .requestMatchers("/api/v1/service-requests/*/assignments").hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .requestMatchers("/api/v1/service-requests/*/status").hasAnyRole("ADMIN", "SUPER_ADMIN", "TECHNICIAN", "CUSTOMER")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/v1/amc-contracts")
                                .hasAnyRole("ADMIN", "SUPER_ADMIN", "CUSTOMER")
                        .requestMatchers("/api/v1/buildings", "/api/v1/buildings/**",
                                "/api/v1/lifts", "/api/v1/lifts/**", "/api/v1/amc-contracts", "/api/v1/amc-contracts/**")
                                .hasAnyRole("ADMIN", "SUPER_ADMIN")
                        .anyRequest().authenticated())
                .addFilterBefore(jwt, UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
