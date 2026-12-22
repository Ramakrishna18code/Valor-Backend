package com.valor.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valor.workflow.*;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:phase1_commerce;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "app.asset-documents.local-root=target/test-asset-documents",
        "razorpay.key-id=rzp_test_key", "razorpay.key-secret=rzp_test_secret",
        "razorpay.webhook-secret=test_webhook_secret", "razorpay.offline-test-mode=true",
        "valor.refunds.same-admin-threshold=5000.00"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase1CommerceTest {
    @DynamicPropertySource static void isolatedMysql(DynamicPropertyRegistry properties) {
        String url = System.getenv("FINANCE_TEST_JDBC_URL");
        if (url == null || url.isBlank()) return;
        if (!url.matches("jdbc:mysql://localhost:3306/valor_world_finance_[A-Za-z0-9_]+(?:\\?.*)?"))
            throw new IllegalStateException("Finance tests require an isolated local finance database");
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> System.getenv("FINANCE_TEST_DB_USERNAME"));
        properties.add("spring.datasource.password", () -> System.getenv("FINANCE_TEST_DB_PASSWORD"));
        properties.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        properties.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepo users;
    @Autowired CustomerRepo customers;
    @Autowired TechRepo technicians;
    @Autowired JwtService jwt;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate db;

    record Fixture(User admin, User customer, User technician, Long customerId, Long technicianId,
            long buildingId, long liftId, long amcId, long requestId) {}

    private User user(Role role) {
        User user = new User(); user.setEmail(UUID.randomUUID() + "@example.test"); user.setRole(role);
        return users.saveAndFlush(user);
    }
    private CustomerProfile customer() {
        CustomerProfile p = new CustomerProfile(); p.setUser(user(Role.CUSTOMER)); p.setFullName("Commerce customer");
        return customers.saveAndFlush(p);
    }
    private TechnicianProfile technician() {
        TechnicianProfile profile = new TechnicianProfile(); profile.user = user(Role.TECHNICIAN);
        return technicians.saveAndFlush(profile);
    }
    private JsonNode call(MockHttpServletRequestBuilder request, User actor, Object body, int expected) throws Exception {
        if (actor != null) request.header("Authorization", "Bearer " + jwt.issue(actor));
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        String text = mvc.perform(request).andExpect(status().is(expected)).andExpect(jsonPath("$.status").value(expected))
                .andReturn().getResponse().getContentAsString();
        for (String secret : List.of("passwordHash", "tokenHash", "storageKey", "stackTrace", "com.valor", "org.hibernate")) {
            assertFalse(text.contains(secret), secret);
        }
        return json.readTree(text).get("data");
    }
    private String signed(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test_webhook_secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] bytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append("%02x".formatted(b));
        return out.toString();
    }
    private JsonNode webhook(String payload, int expected) throws Exception {
        String text = mvc.perform(post("/api/v1/webhooks/razorpay").contentType("application/json").content(payload)
                .header("X-Razorpay-Signature", signed(payload))).andExpect(status().is(expected))
                .andExpect(jsonPath("$.status").value(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(text).get("data");
    }
    @Test void adminRolesPermissionsAndAuditAreDatabaseBacked() throws Exception {
        User superAdmin = user(Role.SUPER_ADMIN);
        User admin = user(Role.ADMIN);
        User customer = user(Role.CUSTOMER);

        JsonNode roles = call(get("/api/v1/admin/roles"), superAdmin, null, 200);
        assertTrue(roles.toString().contains("ADMIN"));
        JsonNode permissions = call(get("/api/v1/admin/permissions"), superAdmin, null, 200);
        assertTrue(permissions.toString().contains("AUDIT_READ"));
        call(get("/api/v1/admin/audit-logs"), admin, null, 403);
        call(get("/api/v1/admin/roles"), customer, null, 403);

        JsonNode adminRole = call(put("/api/v1/admin/roles/ADMIN/permissions"), superAdmin,
                Map.of("permissions", List.of("ROLE_READ", "AUDIT_READ")), 200);
        assertTrue(adminRole.get("permissions").toString().contains("AUDIT_READ"));

        JsonNode created = call(post("/api/v1/admin/users"), superAdmin,
                Map.of("email", UUID.randomUUID() + "@example.test", "password", "Secret123", "role", "ADMIN"), 200);
        assertTrue(created.has("userId"));

        JsonNode audit = call(get("/api/v1/admin/audit-logs?action=STAFF_CREATE&page=0&size=10"), admin, null, 200);
        assertTrue(audit.get("items").size() >= 1);
        assertEquals("STAFF_CREATE", audit.at("/items/0/action").asText());
        assertEquals("USER", audit.at("/items/0/entityType").asText());
        assertFalse(audit.toString().toLowerCase(Locale.ROOT).contains("secret123"));
    }
    private Fixture fixture() throws Exception {
        User admin = user(Role.ADMIN);
        CustomerProfile owner = customer();
        TechnicianProfile tech = technician();
        long building = call(post("/api/v1/buildings"), admin,
                Map.of("customerProfileId", owner.getId(), "buildingName", "Phase 1 Tower",
                        "latitude", new java.math.BigDecimal("17.3850"), "longitude", new java.math.BigDecimal("78.4867")), 200).get("id").asLong();
        long lift = call(post("/api/v1/lifts"), admin, Map.of("buildingId", building, "name", "Phase 1 Lift",
                "floorCount", 5, "doorType", "MANUAL"), 200).get("id").asLong();
        long amc = call(post("/api/v1/amc-contracts"), admin, Map.of("liftId", lift, "amcNumber", UUID.randomUUID().toString(),
                "plan", "Standard", "startDate", "2030-01-01", "endDate", "2030-12-31"), 200).get("id").asLong();
        long request = call(post("/api/v1/service-requests"), owner.getUser(), Map.of("liftId", lift, "title", "Need service",
                "description", "Phase 1 issue", "serviceType", "BREAKDOWN"), 200).at("/request/id").asLong();
        call(post("/api/v1/service-requests/" + request + "/assignments"), admin, Map.of("technicianProfileId", tech.getId()), 200);
        return new Fixture(admin, owner.getUser(), tech.getUser(), owner.getId(), tech.getId(), building, lift, amc, request);
    }
    private void startTracking(Fixture f) throws Exception {
        long assignment = call(post("/api/v1/service-requests/" + f.requestId() + "/assignments"), f.admin(),
                Map.of("technicianProfileId", f.technicianId()), 200).at("/activeAssignment/id").asLong();
        call(post("/api/v1/service-requests/" + f.requestId() + "/assignments/" + assignment + "/accept"), f.technician(), null, 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "ON_THE_WAY"), 200);
    }

    private void verifyStartCode(Fixture f) throws Exception {
        String code = call(get("/api/v1/customers/me/lifts/" + f.liftId() + "/service-code"), f.customer(), null, 200).get("code").asText();
        JsonNode result = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "START", "code", code), 200);
        assertEquals("VERIFIED", result.get("status").asText());
        assertFalse(result.has("code"));
    }

    private void verifyCompleteCode(Fixture f) throws Exception {
        String code = call(get("/api/v1/customers/me/lifts/" + f.liftId() + "/service-code"), f.customer(), null, 200).get("code").asText();
        JsonNode result = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "COMPLETE", "code", code), 200);
        assertEquals("VERIFIED", result.get("status").asText());
        assertFalse(result.has("code"));
    }

    private void verifyCompletionOtp(Fixture f) throws Exception {
        String base = "/api/v1/technician/me/jobs/" + f.requestId() + "/completion-otp";
        JsonNode issued = call(post(base + "/request"), f.technician(), null, 200);
        assertFalse(issued.hasNonNull("code"));
        JsonNode customerCode = call(get("/api/v1/service-requests/" + f.requestId() + "/completion-otp"), f.customer(), null, 200);
        assertEquals(issued.get("id").asLong(), customerCode.get("id").asLong());
        String code = customerCode.get("code").asText();
        assertTrue(code.matches("[1-9][0-9]{5}"));
        JsonNode verified = call(post(base + "/verify"), f.technician(),
                Map.of("otpId", issued.get("id").asLong(), "otp", code), 200);
        assertEquals("VERIFIED", verified.get("status").asText());
        assertFalse(verified.hasNonNull("code"));
    }

    private void approveRepairQuotation(Fixture f) throws Exception {
        db.update("INSERT INTO service_inspections(service_request_id,technician_profile_id,reported_problem,observed_problem,root_cause,severity,safety_status,recommended_repair,required_labour,estimated_duration_minutes,spare_parts_required,status) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                f.requestId(), f.technicianId(), "Test issue", "Observed fault", "Worn part", "MEDIUM", "SAFE", "Repair lift", "One technician", 60, false, "SUBMITTED");
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "QUOTATION_REQUESTED"), 200);
        db.update("INSERT INTO service_quotations(quotation_number,customer_id,service_request_id,created_by_user_id,description,subtotal,tax_amount,total_amount,currency,status,release_status) VALUES(?,?,?,?,?,0,0,0,'INR','ACCEPTED','RELEASED')",
                "TEST-QT-" + UUID.randomUUID().toString().replace("-", ""), f.customerId(), f.requestId(), f.admin().getId(), "Covered test work");
    }

    @Test void technicianCanVerifyStartCodeWithoutReceivingTheCodeBack() throws Exception {
        Fixture f = fixture();
        startTracking(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REACHED_SITE"), 200);
        String code = call(get("/api/v1/customers/me/lifts/" + f.liftId() + "/service-code"), f.customer(), null, 200).get("code").asText();

        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "DIAGNOSIS"), 409);
        JsonNode verified = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "START", "code", code), 200);
        assertEquals("VERIFIED", verified.get("status").asText());
        assertFalse(verified.has("code"));
        JsonNode repeated = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "START", "code", "not-returned"), 200);
        assertEquals("VERIFIED", repeated.get("status").asText());
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "DIAGNOSIS"), 200);
    }

    @Test void technicianCanVerifyCompleteCodeOnlyDuringTesting() throws Exception {
        Fixture f = fixture();
        startTracking(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REACHED_SITE"), 200);
        verifyStartCode(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "DIAGNOSIS"), 200);
        approveRepairQuotation(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REPAIR_IN_PROGRESS"), 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "TESTING"), 200);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/report"), f.technician(),
                Map.of("diagnosis", "Diagnosed", "workPerformed", "Repaired", "testingResult", "Passed"), 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "COMPLETED"), 409);
        String code = call(get("/api/v1/customers/me/lifts/" + f.liftId() + "/service-code"), f.customer(), null, 200).get("code").asText();
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "COMPLETE", "code", "000000"), 400);
        JsonNode verified = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "COMPLETE", "code", code), 200);
        assertEquals("VERIFIED", verified.get("status").asText());
        assertFalse(verified.has("code"));
        JsonNode repeated = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "COMPLETE", "code", "not-returned"), 200);
        assertEquals("VERIFIED", repeated.get("status").asText());
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "COMPLETED"), 409);
        verifyCompletionOtp(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "COMPLETED"), 200);
    }

    @Test void wrongCashOtpAttemptsPersistAndLockWithoutPayingInvoice() throws Exception {
        Fixture f = fixture();
        long invoiceId = call(post("/api/v1/invoices"), f.admin(), Map.of("customerProfileId", f.customerId(), "serviceRequestId", f.requestId(), "description", "Cash attempt regression", "subtotal", 1000), 200).get("id").asLong();
        JsonNode otp = call(post("/api/v1/payments/cash/otp/request"), f.customer(), Map.of("invoiceId", invoiceId), 200);
        long paymentId = otp.get("paymentId").asLong();
        String code = otp.get("code").asText();
        Map<String, Object> verification = Map.of("paymentId", paymentId, "otpId", otp.get("id").asLong(), "otp", code);
        call(post("/api/v1/payments/cash/otp/verify"), f.customer(), verification, 403);
        call(post("/api/v1/payments/cash/otp/verify"), technician().getUser(), verification, 403);
        call(get("/api/v1/payments/" + paymentId + "/cash-otp"), f.technician(), null, 403);
        assertTrue(call(get("/api/v1/technician/me/jobs/" + f.requestId() + "/payment"), f.technician(), null, 200).get("cashOtp").get("code").isNull());
        int attempts = otp.get("attemptsRemaining").asInt();
        for (int remaining = attempts - 1; remaining >= 0; remaining--) {
            call(post("/api/v1/payments/cash/otp/verify"), f.technician(), Map.of("paymentId", paymentId, "otpId", otp.get("id").asLong(), "otp", "000000"), 400);
            assertEquals(remaining, call(get("/api/v1/payments/" + paymentId + "/cash-otp"), f.customer(), null, 200).get("attemptsRemaining").asInt());
        }
        assertEquals("LOCKED", call(get("/api/v1/payments/" + paymentId + "/cash-otp"), f.customer(), null, 200).get("status").asText());
        call(post("/api/v1/payments/cash/otp/verify"), f.technician(), Map.of("paymentId", paymentId, "otpId", otp.get("id").asLong(), "otp", code), 400);
        assertEquals("PROCESSING", call(get("/api/v1/payments/" + paymentId), f.customer(), null, 200).get("status").asText());
        assertNotEquals("PAID", call(get("/api/v1/invoices/" + invoiceId), f.customer(), null, 200).get("status").asText());
    }

    @Test void completedTechnicianCollectsCashThenAdminSeparatelyVerifiesCompanyHandover() throws Exception {
        Fixture f=fixture();startTracking(f);
        call(post("/api/v1/service-requests/"+f.requestId()+"/status"),f.technician(),Map.of("toStatus","REACHED_SITE"),200);verifyStartCode(f);
        for(String next:List.of("DIAGNOSIS","REPAIR_IN_PROGRESS","TESTING")) {
            if (next.equals("REPAIR_IN_PROGRESS")) approveRepairQuotation(f);
            call(post("/api/v1/service-requests/"+f.requestId()+"/status"),f.technician(),Map.of("toStatus",next),200);
        }
        call(post("/api/v1/technician/me/jobs/"+f.requestId()+"/report"),f.technician(),Map.of("diagnosis","Fault","workPerformed","Repair","testingResult","Passed"),200);verifyCompleteCode(f);verifyCompletionOtp(f);
        call(post("/api/v1/service-requests/"+f.requestId()+"/status"),f.technician(),Map.of("toStatus","COMPLETED"),200);
        long invoice=call(post("/api/v1/invoices"),f.admin(),Map.of("customerProfileId",f.customerId(),"serviceRequestId",f.requestId(),"description","Completed repair","subtotal",1000),200).get("id").asLong();
        var otp=call(post("/api/v1/payments/cash/otp/request"),f.customer(),Map.of("invoiceId",invoice),200);
        call(post("/api/v1/payments/cash/otp/verify"),f.technician(),Map.of("paymentId",otp.get("paymentId").asLong(),"otpId",otp.get("id").asLong(),"otp",otp.get("code").asText()),200);
        int invoiced=call(get("/api/v1/invoices/"+invoice),f.customer(),null,200).get("totalAmount").asInt();
        var cash=call(get("/api/v1/technician/me/company-cash/summary"),f.technician(),null,200);assertEquals(invoiced,cash.get("outstanding").asInt());
        var remittance=call(post("/api/v1/technician/me/company-cash/remittances"),f.technician(),Map.of("idempotencyKey","handover-"+UUID.randomUUID(),"amount",400,"method","OFFICE_HANDOVER","handoverReference","OFFICE-"+UUID.randomUUID()),201);
        assertEquals("PENDING_VERIFICATION",remittance.get("status").asText());assertEquals(invoiced,call(get("/api/v1/technician/me/company-cash/summary"),f.technician(),null,200).get("outstanding").asInt());
        call(post("/api/v1/admin/company-cash/remittances/"+remittance.get("id").asLong()+"/review"),f.technician(),Map.of("approve",true,"reason","Cannot approve own claim"),403);
        call(post("/api/v1/admin/company-cash/remittances/"+remittance.get("id").asLong()+"/review"),f.admin(),Map.of("approve",true,"reason","Office verified the handover"),200);
        assertEquals(invoiced-400,call(get("/api/v1/technician/me/company-cash/summary"),f.technician(),null,200).get("outstanding").asInt());
    }

    @Test void installationWithoutRegisteredLiftSupportsLocationAndSupportTickets() throws Exception {
        User admin = user(Role.ADMIN);
        CustomerProfile owner = customer();
        TechnicianProfile tech = technician();
        long requestId = call(post("/api/v1/service-requests"), owner.getUser(), Map.of("title", "New installation", "description", "No registered lift", "serviceType", "INSTALLATION"), 200).at("/request/id").asLong();
        call(post("/api/v1/service-requests/" + requestId + "/assignments"), admin, Map.of("technicianProfileId", tech.getId()), 200);
        for (String status : List.of("ACCEPTED", "ON_THE_WAY")) call(post("/api/v1/service-requests/" + requestId + "/status"), tech.getUser(), Map.of("toStatus", status), 200);
        call(post("/api/v1/technician/me/jobs/" + requestId + "/location"), tech.getUser(), Map.of("latitude", 28.6, "longitude", 77.2), 200);
        JsonNode location = call(get("/api/v1/customers/me/service-requests/" + requestId + "/technician-location"), owner.getUser(), null, 200);
        assertEquals("SITE_LOCATION_UNAVAILABLE", location.at("/route/status").asText());
        call(get("/api/v1/customers/me/service-requests/" + requestId + "/technician-location"), customer().getUser(), null, 403);
        call(post("/api/v1/support-tickets"), owner.getUser(), Map.of("subject", "Installation help", "description", "QA support", "serviceRequestId", requestId), 200);
        call(post("/api/v1/invoices"), admin, Map.of("customerProfileId", owner.getId(), "serviceRequestId", requestId, "description", "Unsupported pricing", "subtotal", 1000), 400);
    }

    @Test void paymentsAndInvoicesAreCanonicalScopedAndLifecycleControlled() throws Exception {
        Fixture f = fixture();
        User other = customer().getUser();
        long invoice = call(post("/api/v1/invoices"), f.admin(), Map.of("customerProfileId", f.customerId(),
                "serviceRequestId", f.requestId(), "description", "Service charge", "subtotal", 1000, "taxAmount", 180, "currency", "INR"), 200).get("id").asLong();
        call(post("/api/v1/payments"), f.customer(), Map.of("invoiceId", invoice, "amount", 10,
                "currency", "INR", "purpose", "INVOICE"), 400);
        assertEquals(999, call(get("/api/v1/invoices/" + invoice), f.customer(), null, 200).get("totalAmount").asInt());
        JsonNode payment = call(post("/api/v1/payments"), f.customer(), Map.of("invoiceId", invoice, "amount", 999,
                "currency", "INR", "purpose", "INVOICE"), 200);
        assertEquals("PENDING", payment.get("status").asText());
        call(put("/api/v1/payments/" + payment.get("id").asLong() + "/status"), f.admin(),
                Map.of("status", "SUCCEEDED", "providerReference", "LOCAL-TEST"), 200);
        call(get("/api/v1/payments/" + payment.get("id").asLong()), f.customer(), null, 200);
        call(get("/api/v1/payments/" + payment.get("id").asLong()), other, null, 403);
        call(get("/api/v1/invoices/" + invoice), f.customer(), null, 200);
        call(put("/api/v1/invoices/" + invoice + "/status"), other, Map.of("status", "PAID"), 403);
    }

    @Test void razorpayCheckoutWebhookAndRefundLifecycleAreIdempotentAndTrusted() throws Exception {
        Fixture f = fixture();
        User other = customer().getUser();
        long invoice = call(post("/api/v1/invoices"), f.admin(), Map.of("customerProfileId", f.customerId(),
                "serviceRequestId", f.requestId(), "description", "Gateway invoice", "subtotal", 1000, "taxAmount", 180, "currency", "INR"), 200).get("id").asLong();
        call(post("/api/v1/payments/razorpay/checkout"), other, Map.of("invoiceId", invoice), 403);
        JsonNode checkout = call(post("/api/v1/payments/razorpay/checkout"), f.customer(), Map.of("invoiceId", invoice), 200);
        assertEquals(999, checkout.get("amount").asInt());
        assertEquals("INR", checkout.get("currency").asText());
        long paymentId = checkout.get("paymentId").asLong();
        String orderId = checkout.get("razorpayOrderId").asText();
        JsonNode reusedCheckout = call(post("/api/v1/payments/razorpay/checkout"), f.customer(), Map.of("invoiceId", invoice), 200);
        assertEquals(paymentId, reusedCheckout.get("paymentId").asLong());

        String captured = """
                {"id":"evt_capture_1","event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_test_1","order_id":"%s","status":"captured"}}}}
                """.formatted(orderId);
        mvc.perform(post("/api/v1/webhooks/razorpay").contentType("application/json").content(captured)
                .header("X-Razorpay-Signature", "bad")).andExpect(status().isBadRequest());
        webhook(captured, 200);
        webhook(captured, 200);
        JsonNode paid = call(get("/api/v1/payments/" + paymentId), f.customer(), null, 200);
        assertEquals("SUCCEEDED", paid.get("status").asText());
        assertEquals("pay_test_1", paid.get("razorpayPaymentId").asText());
        assertEquals("PAID", call(get("/api/v1/invoices/" + invoice), f.customer(), null, 200).get("status").asText());
        call(post("/api/v1/payments/razorpay/checkout"), f.customer(), Map.of("invoiceId", invoice), 409);

        String unknown = """
                {"id":"evt_unknown_1","event":"payment.we_dont_handle","payload":{"payment":{"entity":{"id":"pay_test_1","order_id":"%s","status":"mystery"}}}}
                """.formatted(orderId);
        webhook(unknown, 200);

        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.customer(), Map.of("amount", 100), 403);
        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), Map.of("amount", 2000), 409);
        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), Map.of("amount", 500, "reason", "partial"), 200);
        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), Map.of("amount", 100, "reason", "duplicate"), 409);
        String refundId = call(get("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), null, 200).get(0).get("razorpayRefundId").asText();
        String refundWebhook = """
                {"id":"evt_refund_1","event":"refund.processed","payload":{"refund":{"entity":{"id":"%s","status":"processed"}}}}
                """.formatted(refundId);
        webhook(refundWebhook, 200);
        assertEquals("PARTIALLY_REFUNDED", call(get("/api/v1/payments/" + paymentId), f.admin(), null, 200).get("status").asText());
        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), Map.of("amount", 499, "reason", "rest"), 200);
        String finalRefundId = call(get("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), null, 200).get(1).get("razorpayRefundId").asText();
        String finalRefundWebhook = """
                {"id":"evt_refund_2","event":"refund.processed","payload":{"refund":{"entity":{"id":"%s","status":"processed"}}}}
                """.formatted(finalRefundId);
        webhook(finalRefundWebhook, 200);
        assertEquals("REFUNDED", call(get("/api/v1/payments/" + paymentId), f.admin(), null, 200).get("status").asText());
    }

    @Test void adminTransactionsReusePaymentsRefundsAndExportSafely() throws Exception {
        Fixture f = fixture();
        long invoice = call(post("/api/v1/invoices"), f.admin(), Map.of("customerProfileId", f.customerId(),
                "serviceRequestId", f.requestId(), "description", "Transaction invoice", "subtotal", 1000, "taxAmount", 180, "currency", "INR"), 200).get("id").asLong();
        JsonNode checkout = call(post("/api/v1/payments/razorpay/checkout"), f.customer(), Map.of("invoiceId", invoice), 200);
        long paymentId = checkout.get("paymentId").asLong();
        webhook("""
                {"id":"evt_tx_capture","event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_tx_1","order_id":"%s","status":"captured"}}}}
                """.formatted(checkout.get("razorpayOrderId").asText()), 200);
        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), Map.of("amount", 100, "reason", "report refund"), 200);
        String refundId = call(get("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), null, 200).get(0).get("razorpayRefundId").asText();
        webhook("""
                {"id":"evt_tx_refund","event":"refund.processed","payload":{"refund":{"entity":{"id":"%s","status":"processed"}}}}
                """.formatted(refundId), 200);

        JsonNode page = call(get("/api/v1/admin/transactions?type=PAYMENT&status=PARTIALLY_REFUNDED&page=0&size=10&q=pay_tx_1"), f.admin(), null, 200);
        assertEquals(1, page.get("items").size());
        assertEquals("PAYMENT-" + paymentId, page.at("/items/0/id").asText());
        JsonNode refundPage = call(get("/api/v1/admin/transactions?type=REFUND&q=" + refundId), f.admin(), null, 200);
        assertEquals("REFUND", refundPage.at("/items/0/type").asText());
        call(get("/api/v1/admin/transactions/PAYMENT-" + paymentId), f.admin(), null, 200);
        call(get("/api/v1/admin/transactions?type=BOGUS"), f.admin(), null, 400);
        call(get("/api/v1/admin/transactions?dateFrom=2030-02-01&dateTo=2030-01-01"), f.admin(), null, 400);
        call(get("/api/v1/admin/transactions"), f.customer(), null, 403);
        call(get("/api/v1/admin/transactions"), f.technician(), null, 403);
        mvc.perform(get("/api/v1/admin/transactions.csv").header("Authorization", "Bearer " + jwt.issue(f.admin())))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "text/csv"));
    }

    @Test void adminReportsAggregateExistingDataAndExportCsv() throws Exception {
        Fixture f = fixture();
        long invoice = call(post("/api/v1/invoices"), f.admin(), Map.of("customerProfileId", f.customerId(),
                "serviceRequestId", f.requestId(), "description", "Report invoice", "subtotal", 800, "taxAmount", 160, "currency", "INR"), 200).get("id").asLong();
        long payment = call(post("/api/v1/payments"), f.customer(), Map.of("invoiceId", invoice, "amount", 999,
                "currency", "INR", "purpose", "INVOICE"), 200).get("id").asLong();
        call(put("/api/v1/payments/" + payment + "/status"), f.admin(), Map.of("status", "SUCCEEDED"), 200);
        call(put("/api/v1/invoices/" + invoice + "/status"), f.admin(), Map.of("status", "PAID"), 200);

        for (String report : List.of("revenue", "payments", "invoices", "services", "customers", "technicians")) {
            JsonNode data = call(get("/api/v1/admin/reports/" + report), f.admin(), null, 200);
            assertTrue(data.get("summary").isObject(), report);
        }
        assertTrue(call(get("/api/v1/admin/reports/revenue"), f.admin(), null, 200).at("/summary/netAmount").asDouble() >= 999);
        call(get("/api/v1/admin/reports/payments?status=INVALID"), f.admin(), null, 400);
        call(get("/api/v1/admin/reports/revenue?dateFrom=2030-02-01&dateTo=2030-01-01"), f.admin(), null, 400);
        call(get("/api/v1/admin/reports/revenue"), f.customer(), null, 403);
        mvc.perform(get("/api/v1/admin/reports/revenue.csv").header("Authorization", "Bearer " + jwt.issue(f.admin())))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "text/csv"));
    }

    @Test void technicianLatestLocationFollowsAssignmentOwnershipAndLifecycle() throws Exception {
        Fixture f = fixture(), other = fixture();
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/location"), f.technician(),
                Map.of("latitude", 12.9716, "longitude", 77.5946, "timestamp", "2026-09-16T10:00:00"), 409);
        startTracking(f);
        assertTrue(call(get("/api/v1/customers/me/service-requests/" + f.requestId() + "/technician-location"), f.customer(), null, 200).isNull());
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/location"), other.technician(),
                Map.of("latitude", 12.9716, "longitude", 77.5946, "timestamp", "2026-09-16T10:00:00"), 403);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/location"), f.technician(),
                Map.of("latitude", 91, "longitude", 77.5946, "timestamp", "2026-09-16T10:00:00"), 400);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/location"), f.technician(),
                Map.of("latitude", 12.9716, "longitude", 181, "timestamp", "2026-09-16T10:00:00"), 400);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/location"), f.technician(),
                Map.of("latitude", 12.9716, "longitude", 77.5946, "timestamp", "2026-09-16T10:00:00"), 200);
        JsonNode seen = call(get("/api/v1/customers/me/service-requests/" + f.requestId() + "/technician-location"), f.customer(), null, 200);
        assertEquals("2026-09-16T10:00:00", seen.get("timestamp").asText());
        call(get("/api/v1/customers/me/service-requests/" + f.requestId() + "/technician-location"), other.customer(), null, 403);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REACHED_SITE"), 200);
        String locationCode = call(get("/api/v1/customers/me/lifts/" + f.liftId() + "/service-code"), f.customer(), null, 200).get("code").asText();
        JsonNode locationVerification = call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/service-code/verify"), f.technician(),
                Map.of("action", "START", "code", locationCode), 200);
        assertFalse(locationVerification.has("code"));
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "DIAGNOSIS"), 200);
        approveRepairQuotation(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REPAIR_IN_PROGRESS"), 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "TESTING"), 200);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/report"), f.technician(),
                Map.of("diagnosis", "Diagnosed", "workPerformed", "Repaired", "testingResult", "Passed"), 200);
        verifyCompleteCode(f);
        verifyCompletionOtp(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "COMPLETED"), 200);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/location"), f.technician(),
                Map.of("latitude", 12.9716, "longitude", 77.5946), 403);
        call(get("/api/v1/customers/me/service-requests/" + f.requestId() + "/technician-location"), f.customer(), null, 200);
    }

    @Test void supportTicketsCanBeCreatedByCustomersAndTechniciansButManagedByAdmin() throws Exception {
        Fixture f = fixture();
        long ticket = call(post("/api/v1/support-tickets"), f.customer(), Map.of("serviceRequestId", f.requestId(),
                "category", "SERVICE_REQUEST", "priority", "HIGH", "subject", "Need help", "description", "Please review"), 200).get("id").asLong();
        call(get("/api/v1/support-tickets/" + ticket), f.customer(), null, 200);
        call(put("/api/v1/support-tickets/" + ticket + "/status"), f.customer(), Map.of("status", "RESOLVED"), 403);
        JsonNode updated = call(put("/api/v1/support-tickets/" + ticket + "/status"), f.admin(),
                Map.of("status", "IN_PROGRESS", "adminNotes", "Assigned"), 200);
        assertEquals("IN_PROGRESS", updated.get("status").asText());
        long technicianTicket = call(post("/api/v1/support-tickets"), f.technician(), Map.of("serviceRequestId", f.requestId(),
                "subject", "Technician issue", "description", "Tool issue"), 200).get("id").asLong();
        JsonNode adminTickets = call(get("/api/v1/support-tickets?serviceRequestId=" + f.requestId()), f.admin(), null, 200).get("items");
        assertTrue(adminTickets.findValuesAsText("id").contains(String.valueOf(ticket)));
        assertTrue(adminTickets.findValuesAsText("id").contains(String.valueOf(technicianTicket)));
        for (JsonNode item : adminTickets) assertEquals(f.requestId(), item.get("serviceRequestId").asLong());
        JsonNode customerTickets = call(get("/api/v1/support-tickets?serviceRequestId=" + f.requestId()), f.customer(), null, 200).get("items");
        assertTrue(customerTickets.findValuesAsText("id").contains(String.valueOf(ticket)));
        assertFalse(customerTickets.findValuesAsText("id").contains(String.valueOf(technicianTicket)));
    }

    @Test void customerAmcRenewalRequiresQuoteAndSuccessfulPaymentBeforeApplyingRenewal() throws Exception {
        Fixture f = fixture();
        long renewal = call(post("/api/v1/customers/me/amc-contracts/" + f.amcId() + "/renewal-requests"), f.customer(),
                Map.of("requestedStartDate", "2031-01-01", "requestedEndDate", "2031-12-31", "customerNotes", "Renew please"), 200).get("id").asLong();
        call(post("/api/v1/customers/me/amc-contracts/" + f.amcId() + "/renewal-requests"), f.customer(),
                Map.of("requestedStartDate", "2031-01-01", "requestedEndDate", "2031-12-31"), 409);
        long invoice = call(post("/api/v1/invoices"), f.admin(), Map.of("customerProfileId", f.customerId(), "amcContractId", f.amcId(),
                "description", "AMC renewal", "subtotal", 5000, "taxAmount", 900), 200).get("id").asLong();
        JsonNode checkout = call(post("/api/v1/payments/razorpay/checkout"), f.customer(), Map.of("invoiceId", invoice), 200);
        long payment = checkout.get("paymentId").asLong();
        call(put("/api/v1/amc-renewal-requests/" + renewal + "/quote"), f.admin(), Map.of("quotedAmount", 14999,
                "currency", "INR", "invoiceId", invoice, "paymentId", payment), 200);
        call(put("/api/v1/amc-renewal-requests/" + renewal + "/status"), f.admin(), Map.of("status", "RENEWED", "paymentId", payment), 409);
        webhook("""
                {"id":"evt_amc_capture","event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_amc_1","order_id":"%s","status":"captured"}}}}
                """.formatted(checkout.get("razorpayOrderId").asText()), 200);
        assertEquals("PAID", call(get("/api/v1/invoices/" + invoice), f.customer(), null, 200).get("status").asText());
        JsonNode applied = call(put("/api/v1/amc-renewal-requests/" + renewal + "/status"), f.admin(),
                Map.of("status", "RENEWED", "paymentId", payment, "invoiceId", invoice), 200);
        assertEquals("RENEWED", applied.get("status").asText());
        JsonNode repeated = call(put("/api/v1/amc-renewal-requests/" + renewal + "/status"), f.admin(),
                Map.of("status", "RENEWED", "paymentId", payment, "invoiceId", invoice), 200);
        assertEquals("RENEWED", repeated.get("status").asText());
        assertEquals(1, em.createQuery("select a.renewalCount from AmcContract a where a.id=:id", Integer.class)
                .setParameter("id", f.amcId()).getSingleResult());
        assertEquals(LocalDate.parse("2031-12-31"), em.createQuery("select a.endDate from AmcContract a where a.id=:id", LocalDate.class)
                .setParameter("id", f.amcId()).getSingleResult());
    }

    @Test void buildingAndLiftDocumentsUseSafeOwnershipAndStorageMetadata() throws Exception {
        Fixture f = fixture(), other = fixture();
        MockMultipartFile pdf = new MockMultipartFile("file", "manual.pdf", "application/pdf", "%PDF test".getBytes());
        long doc = json.readTree(mvc.perform(multipart("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents").file(pdf)
                .header("Authorization", "Bearer " + jwt.issue(f.customer())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.storageKey").doesNotExist())
                .andReturn().getResponse().getContentAsString()).at("/data/id").asLong();
        mvc.perform(get("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents")
                .header("Authorization", "Bearer " + jwt.issue(f.customer())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(doc));
        mvc.perform(get("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents/" + doc)
                .header("Authorization", "Bearer " + jwt.issue(f.customer())))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"));
        call(get("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents"), other.customer(), null, 404);
        MockMultipartFile exe = new MockMultipartFile("file", "bad.exe", "application/x-msdownload", new byte[]{0x4D, 0x5A, 0});
        mvc.perform(multipart("/api/v1/customers/me/lifts/" + f.liftId() + "/documents").file(exe)
                .header("Authorization", "Bearer " + jwt.issue(f.customer()))).andExpect(status().isBadRequest());
        call(delete("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents/" + doc), f.customer(), null, 200);
        mvc.perform(get("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents")
                .header("Authorization", "Bearer " + jwt.issue(f.customer())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        call(get("/api/v1/customers/me/buildings/" + f.buildingId() + "/documents/" + doc), f.customer(), null, 404);
        call(get("/api/v1/customers/me/buildings/999999/documents"), f.customer(), null, 404);
    }

    @Test void adminVisitChangeRequestListPagesAndDecisionsRemainCompatible() throws Exception {
        Fixture f = fixture();
        long assignment = call(post("/api/v1/service-requests/" + f.requestId() + "/assignments"), f.admin(),
                Map.of("technicianProfileId", f.technicianId()), 200).at("/activeAssignment/id").asLong();
        call(post("/api/v1/service-requests/" + f.requestId() + "/assignments/" + assignment + "/accept"), f.technician(), null, 200);
        long visit = call(post("/api/v1/admin/service-visits"), f.admin(), Map.of("serviceRequestId", f.requestId(),
                "technicianProfileId", f.technicianId(), "scheduledDate", "2030-02-01", "startTime", "10:00:00",
                "endTime", "11:00:00", "notes", "Initial"), 200).get("id").asLong();
        long pending = call(post("/api/v1/technician/me/visits/" + visit + "/reschedule-requests"), f.technician(),
                Map.of("reason", "Need a later slot", "requestedDate", "2030-02-02", "requestedStartTime", "12:00:00",
                        "requestedEndTime", "13:00:00"), 200).get("id").asLong();
        JsonNode page = call(get("/api/v1/admin/visit-change-requests?status=PENDING&page=0&size=1"), f.admin(), null, 200);
        assertEquals(1, page.get("items").size());
        assertTrue(page.get("totalElements").asLong() >= 1);
        call(get("/api/v1/admin/visit-change-requests?status=PENDING&page=99&size=1"), f.admin(), null, 200);
        call(get("/api/v1/admin/visit-change-requests?status=APPROVED&page=0&size=20"), f.admin(), null, 200);
        call(get("/api/v1/admin/visit-change-requests?status=PENDING&page=0&size=20"), f.customer(), null, 403);
        call(get("/api/v1/admin/visit-change-requests?status=PENDING&page=-1&size=20"), f.admin(), null, 400);
        call(post("/api/v1/admin/visit-change-requests/" + pending + "/approve"), f.admin(), Map.of("reviewNotes", "Approved"), 200);

        Fixture rejectFixture = fixture();
        long rejectAssignment = call(post("/api/v1/service-requests/" + rejectFixture.requestId() + "/assignments"), rejectFixture.admin(),
                Map.of("technicianProfileId", rejectFixture.technicianId()), 200).at("/activeAssignment/id").asLong();
        call(post("/api/v1/service-requests/" + rejectFixture.requestId() + "/assignments/" + rejectAssignment + "/accept"), rejectFixture.technician(), null, 200);
        long rejectVisit = call(post("/api/v1/admin/service-visits"), rejectFixture.admin(), Map.of("serviceRequestId", rejectFixture.requestId(),
                "technicianProfileId", rejectFixture.technicianId(), "scheduledDate", "2030-03-01", "startTime", "10:00:00",
                "endTime", "11:00:00"), 200).get("id").asLong();
        long rejected = call(post("/api/v1/technician/me/visits/" + rejectVisit + "/reschedule-requests"), rejectFixture.technician(),
                Map.of("reason", "Need a later slot", "requestedDate", "2030-03-02", "requestedStartTime", "12:00:00",
                        "requestedEndTime", "13:00:00"), 200).get("id").asLong();
        assertEquals("REJECTED", call(post("/api/v1/admin/visit-change-requests/" + rejected + "/reject"),
                rejectFixture.admin(), Map.of("reason", "No capacity"), 200).get("status").asText());
    }

    @Test void feedbackReadFollowsCustomerOnlyContract() throws Exception {
        Fixture f = fixture(), other = fixture();
        call(post("/api/v1/service-requests/" + f.requestId() + "/assignments"), f.admin(), Map.of("technicianProfileId", f.technicianId()), 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/assignments/" + call(get("/api/v1/service-requests/" + f.requestId()), f.admin(), null, 200).at("/activeAssignment/id").asLong() + "/accept"), f.technician(), null, 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "ON_THE_WAY"), 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REACHED_SITE"), 200);
        verifyStartCode(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "DIAGNOSIS"), 200);
        approveRepairQuotation(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "REPAIR_IN_PROGRESS"), 200);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "TESTING"), 200);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/report"), f.technician(),
                Map.of("diagnosis", "Diagnosed", "workPerformed", "Repaired", "testingResult", "Passed"), 200);
        verifyCompleteCode(f);
        verifyCompletionOtp(f);
        call(post("/api/v1/service-requests/" + f.requestId() + "/status"), f.technician(), Map.of("toStatus", "COMPLETED"), 200);
        JsonNode feedback = call(put("/api/v1/service-requests/" + f.requestId() + "/feedback"), f.customer(),
                Map.of("rating", 5, "comment", "Good work"), 200);
        assertEquals(5, feedback.get("rating").asInt());
        assertEquals("Good work", call(get("/api/v1/service-requests/" + f.requestId() + "/feedback"), f.customer(), null, 200).get("comment").asText());
        call(get("/api/v1/service-requests/" + f.requestId() + "/feedback"), other.customer(), null, 403);
        call(get("/api/v1/service-requests/" + f.requestId() + "/feedback"), f.admin(), null, 403);
        mvc.perform(get("/api/v1/service-requests/" + f.requestId() + "/feedback")).andExpect(status().isUnauthorized());
    }

    @Test void serviceReportPdfDownloadsForAuthorizedAssignedActors() throws Exception {
        Fixture f = fixture();
        call(post("/api/v1/service-requests/" + f.requestId() + "/assignments"), f.admin(), Map.of("technicianProfileId", f.technicianId()), 200);
        call(post("/api/v1/technician/me/jobs/" + f.requestId() + "/report"), f.technician(),
                Map.of("diagnosis", "Diagnosed", "workPerformed", "Repaired", "testingResult", "Passed"), 200);
        mvc.perform(get("/api/v1/service-requests/" + f.requestId() + "/report.pdf")
                .header("Authorization", "Bearer " + jwt.issue(f.technician())))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"));
        mvc.perform(get("/api/v1/service-requests/" + f.requestId() + "/report.pdf")
                .header("Authorization", "Bearer " + jwt.issue(customer().getUser())))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminInvoiceReconciliationUsesConfirmedPaymentAndRefundTotals() throws Exception {
        Fixture f = fixture();
        long invoiceId = call(post("/api/v1/invoices"), f.admin(), Map.of(
                "customerProfileId", f.customerId(), "description", "Reconciliation invoice",
                "subtotal", 1000, "taxAmount", 0, "currency", "INR"), 200).get("id").asLong();
        JsonNode checkout = call(post("/api/v1/payments/razorpay/checkout"), f.customer(),
                Map.of("invoiceId", invoiceId), 200);
        long paymentId = checkout.get("paymentId").asLong();
        webhook("""
                {"id":"evt_reconcile_capture","event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_reconcile","order_id":"%s","status":"captured"}}}}
                """.formatted(checkout.get("razorpayOrderId").asText()), 200);
        call(post("/api/v1/payments/" + paymentId + "/refunds"), f.admin(),
                Map.of("amount", 250, "reason", "Reconciliation test"), 200);
        String refundId = call(get("/api/v1/payments/" + paymentId + "/refunds"), f.admin(), null, 200)
                .get(0).get("razorpayRefundId").asText();
        webhook("""
                {"id":"evt_reconcile_refund","event":"refund.processed","payload":{"refund":{"entity":{"id":"%s","status":"processed"}}}}
                """.formatted(refundId), 200);

        call(get("/api/v1/admin/reconciliation/invoices"), f.customer(), null, 403);
        JsonNode result = call(get("/api/v1/admin/reconciliation/invoices?page=0&size=10&q=pay_reconcile"),
                f.admin(), null, 200);
        assertEquals(1, result.get("totalElements").asInt());
        JsonNode row = result.at("/items/0");
        assertEquals(invoiceId, row.get("invoiceId").asLong());
        assertEquals(1000, row.get("successfulPayments").asInt());
        assertEquals(250, row.get("confirmedRefunds").asInt());
        assertEquals(250, row.get("outstandingBalance").asInt());
        assertEquals("pay_reconcile", row.at("/payments/0/razorpayPaymentId").asText());
        assertEquals("SUCCEEDED", row.at("/refunds/0/status").asText());
        mvc.perform(get("/api/v1/invoices/" + invoiceId + "/document.pdf")
                .header("Authorization", "Bearer " + jwt.issue(f.customer())))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"));
        mvc.perform(get("/api/v1/invoices/" + invoiceId + "/document.pdf")
                .header("Authorization", "Bearer " + jwt.issue(customer().getUser())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/payments/" + paymentId + "/receipt.pdf")
                .header("Authorization", "Bearer " + jwt.issue(f.customer())))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"));
    }

    @Test
    void refundApprovalAndRejectionCannotBothWinConcurrently() throws Exception {
        Fixture f = fixture();
        long invoiceId = call(post("/api/v1/invoices"), f.admin(), Map.of(
                "customerProfileId", f.customerId(), "description", "Concurrent refund invoice",
                "subtotal", 1000, "taxAmount", 0, "currency", "INR"), 200).get("id").asLong();
        JsonNode checkout = call(post("/api/v1/payments/razorpay/checkout"), f.customer(),
                Map.of("invoiceId", invoiceId), 200);
        long paymentId = checkout.get("paymentId").asLong();
        webhook("""
                {"id":"evt_concurrent_refund_capture","event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_concurrent","order_id":"%s","status":"captured"}}}}
                """.formatted(checkout.get("razorpayOrderId").asText()), 200);
        long refundId = call(post("/api/v1/payments/" + paymentId + "/refund-requests"), f.customer(),
                Map.of("amount", 100, "reason", "Concurrent decision test"), 200).get("id").asLong();

        User secondAdmin = user(Role.ADMIN);
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Integer> approve = () -> concurrentDecision(
                post("/api/v1/admin/payments/refunds/" + refundId + "/approve"), f.admin(),
                Map.of("refundId", refundId, "reason", "Approve"));
        java.util.concurrent.Callable<Integer> reject = () -> concurrentDecision(
                post("/api/v1/admin/payments/refunds/" + refundId + "/reject"), secondAdmin,
                Map.of("refundId", refundId, "reason", "Reject"));
        java.util.concurrent.Future<Integer> approval = executor.submit(() -> {
            ready.countDown();
            start.await();
            return approve.call();
        });
        java.util.concurrent.Future<Integer> rejection = executor.submit(() -> {
            ready.countDown();
            start.await();
            return reject.call();
        });
        int approvalStatus;
        int rejectionStatus;
        try {
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            approvalStatus = approval.get(15, java.util.concurrent.TimeUnit.SECONDS);
            rejectionStatus = rejection.get(15, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        assertTrue((approvalStatus == 200 && rejectionStatus == 409)
                || (approvalStatus == 409 && rejectionStatus == 200),
                "Exactly one concurrent refund decision must succeed; approval=" + approvalStatus
                        + ", rejection=" + rejectionStatus);
    }

    private int concurrentDecision(MockHttpServletRequestBuilder request, User actor, Object body) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + jwt.issue(actor))
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andReturn().getResponse().getStatus();
    }
}
