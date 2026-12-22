package com.valor.communication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valor.auth.AssetIdentityAccess;
import com.valor.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class WhatsAppBookingController {
    private final WhatsAppBookingService bookings;
    private final WhatsAppBookingGateway gateway;
    private final AssetIdentityAccess identities;
    private final ObjectMapper json;
    private final String verifyToken;
    private final String appSecret;

    WhatsAppBookingController(WhatsAppBookingService bookings, WhatsAppBookingGateway gateway,
            AssetIdentityAccess identities, ObjectMapper json,
            @Value("${whatsapp.webhook-verify-token:}") String verifyToken,
            @Value("${whatsapp.app-secret:}") String appSecret) {
        this.bookings = bookings;
        this.gateway = gateway;
        this.identities = identities;
        this.json = json;
        this.verifyToken = verifyToken;
        this.appSecret = appSecret;
    }

    record InvitationInput(@NotBlank @Pattern(regexp = "[+0-9()\\s-]{7,24}") String phone,
                           boolean optInConfirmed) {}
    record InvitationReceipt(String providerMessageId) {}

    @PostMapping("/admin/whatsapp-booking/invitations")
    ApiResponse<InvitationReceipt> invite(@Valid @RequestBody InvitationInput input) {
        identities.requireAdmin();
        if (verifyToken.isBlank() || appSecret.isBlank())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "WhatsApp webhook is not configured");
        String id = bookings.invite(input.phone(), input.optInConfirmed());
        return ApiResponse.success("WhatsApp booking invitation sent", new InvitationReceipt(id), 200);
    }

    @GetMapping(value = "/webhooks/whatsapp", produces = MediaType.TEXT_PLAIN_VALUE)
    String verify(@RequestParam(name = "hub.mode", required = false) String mode,
                  @RequestParam(name = "hub.verify_token", required = false) String token,
                  @RequestParam(name = "hub.challenge", required = false) String challenge) {
        if (!gateway.enabled() || verifyToken.isBlank() || appSecret.isBlank())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "WhatsApp webhook is not configured");
        if (!"subscribe".equals(mode) || token == null || challenge == null
                || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                        verifyToken.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return challenge;
    }

    @PostMapping("/webhooks/whatsapp")
    void receive(@RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
                 @RequestBody byte[] payload) {
        if (!gateway.enabled() || appSecret.isBlank())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "WhatsApp webhook is not configured");
        if (!validSignature(payload, signature, appSecret)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        JsonNode root;
        try { root = json.readTree(payload); }
        catch (Exception invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid WhatsApp payload"); }
        if (!"whatsapp_business_account".equals(root.path("object").asText())) return;
        for (JsonNode entry : root.path("entry")) for (JsonNode change : entry.path("changes")) {
            if (!"messages".equals(change.path("field").asText())) continue;
            JsonNode value = change.path("value");
            if (!gateway.phoneNumberId().equals(value.path("metadata").path("phone_number_id").asText())) continue;
            for (JsonNode message : value.path("messages")) {
                if (!"text".equals(message.path("type").asText())) continue;
                bookings.receive(message.path("id").asText(null), message.path("from").asText(null),
                        message.path("text").path("body").asText(null));
            }
        }
    }

    static boolean validSignature(byte[] payload, String signature, String secret) {
        if (signature == null || !signature.matches("sha256=[0-9a-fA-F]{64}") || secret == null || secret.isBlank()) return false;
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] actual = hmac.doFinal(payload);
            byte[] expected = java.util.HexFormat.of().parseHex(signature.substring(7));
            return MessageDigest.isEqual(actual, expected);
        } catch (Exception error) { return false; }
    }
}
