package com.valor.commerce;

import com.fasterxml.jackson.databind.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import jakarta.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
class RazorpayGateway implements PaymentGateway {
    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;
    private final String mode;
    private final boolean offlineTestMode;
    private final boolean enabled;
    private final boolean required;
    private final RestClient rest;
    private final ObjectMapper mapper;

    RazorpayGateway(@Value("${razorpay.key-id:}") String keyId,
            @Value("${razorpay.key-secret:}") String keySecret,
            @Value("${razorpay.webhook-secret:}") String webhookSecret,
            @Value("${razorpay.mode:}") String mode,
            @Value("${razorpay.offline-test-mode:false}") boolean offlineTestMode,
            @Value("${razorpay.enabled:true}") boolean enabled,
            @Value("${razorpay.required:false}") boolean required,
            RestClient.Builder builder, ObjectMapper mapper) {
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.webhookSecret = webhookSecret;
        this.mode = mode;
        this.offlineTestMode = offlineTestMode;
        this.enabled = enabled;
        this.required = required;
        this.rest = builder.baseUrl("https://api.razorpay.com/v1")
                .messageConverters(converters -> converters.add(0, new MappingJackson2HttpMessageConverter(mapper)))
                .build();
        this.mapper = mapper;
    }

    public String keyId() { return keyId; }
    public boolean configured() { return enabled && !keyId.isBlank() && !keySecret.isBlank(); }

    @PostConstruct
    void validateConfiguration() {
        if (offlineTestMode || !enabled) return;
        boolean hasKeyId = !keyId.isBlank();
        boolean hasKeySecret = !keySecret.isBlank();
        boolean hasMode = mode != null && !mode.isBlank();
        boolean hasWebhookSecret = !webhookSecret.isBlank();
        if (required && !(hasKeyId && hasKeySecret && hasMode && hasWebhookSecret)) {
            throw new IllegalStateException("Razorpay configuration is incomplete; configure the key pair, mode, and dashboard webhook secret");
        }
        if (!(hasKeyId || hasKeySecret || hasMode || hasWebhookSecret)) return;
        if (!hasKeyId || !hasKeySecret || !hasMode || !hasWebhookSecret) {
            throw new IllegalStateException("Razorpay configuration is incomplete; configure the key pair, mode, and dashboard webhook secret");
        }
        try {
            validateMode();
        } catch (CommerceException ex) {
            throw new IllegalStateException(ex.getMessage());
        }
    }

    public JsonNode createOrder(BigDecimal amount, String currency, String receipt) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("id", "order_test_" + receipt, "status", "created"));
        Map<String,Object> body = Map.of("amount", paise(amount), "currency", currency, "receipt", receipt, "payment_capture", 1);
        return post("/orders", body);
    }

    public JsonNode lookupOrder(String razorpayOrderId) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("id", razorpayOrderId, "status", "created"));
        return get("/orders/" + razorpayOrderId);
    }

    public JsonNode listOrders(String receipt, long from, long to, int count, int skip) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("entity", "collection", "count", 0, "items", List.of()));
        return rest.get().uri(uri -> uri.path("/orders")
                .queryParam("receipt", receipt).queryParam("from", from).queryParam("to", to)
                .queryParam("count", count).queryParam("skip", skip).build())
                .headers(h -> h.setBasicAuth(keyId, keySecret, StandardCharsets.UTF_8)).retrieve().body(JsonNode.class);
    }

    public JsonNode lookupPayment(String razorpayPaymentId) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("id", razorpayPaymentId, "status", "authorized"));
        return get("/payments/" + razorpayPaymentId);
    }

    public JsonNode createRefund(String razorpayPaymentId, BigDecimal amount, String notes) {
        return createRefund(razorpayPaymentId, amount, notes, null);
    }
    public JsonNode createRefund(String razorpayPaymentId, BigDecimal amount, String notes, String idempotencyKey) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("id", "rfnd_test_" + razorpayPaymentId + "_" + paise(amount), "status", "pending"));
        Map<String,Object> body = new HashMap<>();
        body.put("amount", paise(amount));
        if (idempotencyKey != null) body.put("receipt", idempotencyKey);
        if (notes != null && !notes.isBlank()) body.put("notes", Map.of("reason", notes));
        return postRefund("/payments/" + razorpayPaymentId + "/refund", body, idempotencyKey);
    }

    public JsonNode lookupRefund(String razorpayRefundId) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("id", razorpayRefundId, "status", "pending"));
        return get("/refunds/" + razorpayRefundId);
    }
    public JsonNode listRefunds(String razorpayPaymentId) {
        if (!enabled) throw new CommerceException(503, "Payment service is disabled in this environment");
        requireConfigured();
        if (offlineTestMode) return mapper.valueToTree(Map.of("items", List.of()));
        return get("/payments/" + razorpayPaymentId + "/refunds");
    }

    public boolean validWebhookSignature(String payload, String signature) {
        if (!enabled) return false;
        if (webhookSecret.isBlank() || signature == null || signature.isBlank()) return false;
        return constantEquals(hmac(payload, webhookSecret), signature);
    }

    public boolean validPaymentSignature(String orderId, String paymentId, String signature) {
        if (!enabled) return false;
        if (!configured() || signature == null || signature.isBlank()) return false;
        return constantEquals(hmac(orderId + "|" + paymentId, keySecret), signature);
    }

    private JsonNode post(String path, Map<String,Object> body) {
        return rest.post().uri(path).headers(h -> h.setBasicAuth(keyId, keySecret, StandardCharsets.UTF_8))
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
    }
    private JsonNode postRefund(String path, Map<String,Object> body, String idempotencyKey) {
        return rest.post().uri(path).headers(h -> { h.setBasicAuth(keyId, keySecret, StandardCharsets.UTF_8); if (idempotencyKey != null) h.set("X-Refund-Idempotency", idempotencyKey); })
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
    }
    private JsonNode get(String path) {
        return rest.get().uri(path).headers(h -> h.setBasicAuth(keyId, keySecret, StandardCharsets.UTF_8))
                .retrieve().body(JsonNode.class);
    }
    private long paise(BigDecimal rupees) { return rupees.movePointRight(2).setScale(0).longValueExact(); }
    private void requireConfigured() {
        if (!configured()) throw new CommerceException(503, "Razorpay test credentials are not configured");
        if (offlineTestMode) return;
        validateMode();
    }
    void validateMode() {
        String configuredMode = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        boolean testKey = keyId.startsWith("rzp_test_");
        boolean liveKey = keyId.startsWith("rzp_live_");
        if (!(testKey || liveKey) || !(configuredMode.equals("test") || configuredMode.equals("live"))
                || (configuredMode.equals("test") && !testKey)
                || (configuredMode.equals("live") && !liveKey)) {
            throw new CommerceException(503, "The payment service is not configured correctly. Please contact support.");
        }
    }
    private String hmac(String payload, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] bytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) out.append("%02x".formatted(b));
            return out.toString();
        } catch (Exception ex) {
            throw new CommerceException(500, "We could not verify this payment update.");
        }
    }
    private boolean constantEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
