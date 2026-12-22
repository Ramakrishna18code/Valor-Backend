package com.valor.communication;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.valor.auth.AssetIdentityAccess;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WhatsAppBookingControllerTest {
    @Test
    void acceptsOnlySignatureOfExactWebhookBytes() throws Exception {
        byte[] payload = "{\"text\":\"Lift stopped\"}".getBytes(StandardCharsets.UTF_8);
        String signature = sign(payload);

        assertTrue(WhatsAppBookingController.validSignature(payload, signature, "app-secret"));
        assertFalse(WhatsAppBookingController.validSignature("changed".getBytes(StandardCharsets.UTF_8), signature, "app-secret"));
        assertFalse(WhatsAppBookingController.validSignature(payload, signature, "wrong-secret"));
        assertFalse(WhatsAppBookingController.validSignature(payload, null, "app-secret"));
    }

    @Test
    void routesOnlySignedTextMessagesForConfiguredBusinessNumber() throws Exception {
        WhatsAppBookingService bookings = mock(WhatsAppBookingService.class);
        WhatsAppBookingGateway gateway = mock(WhatsAppBookingGateway.class);
        when(gateway.enabled()).thenReturn(true);
        when(gateway.phoneNumberId()).thenReturn("123456789012345");
        WhatsAppBookingController controller = new WhatsAppBookingController(bookings, gateway,
                mock(AssetIdentityAccess.class), new ObjectMapper(), "verify-token", "app-secret");
        byte[] payload = ("{\"object\":\"whatsapp_business_account\",\"entry\":[{\"changes\":["
                + "{\"field\":\"messages\",\"value\":{\"metadata\":{\"phone_number_id\":\"123456789012345\"},"
                + "\"messages\":[{\"id\":\"wamid.one\",\"from\":\"919999888877\",\"type\":\"text\","
                + "\"text\":{\"body\":\"BOOK\"}},{\"id\":\"wamid.two\",\"type\":\"image\"}]}}]}]}")
                .getBytes(StandardCharsets.UTF_8);

        controller.receive(sign(payload), payload);
        verify(bookings).receive("wamid.one", "919999888877", "BOOK");
        verifyNoMoreInteractions(bookings);

        ResponseStatusException invalid = assertThrows(ResponseStatusException.class,
                () -> controller.receive("sha256=" + "0".repeat(64), payload));
        assertEquals(HttpStatus.FORBIDDEN, invalid.getStatusCode());
        verifyNoMoreInteractions(bookings);
    }

    @Test
    void echoesConfiguredWebhookVerificationChallenge() {
        WhatsAppBookingGateway gateway = mock(WhatsAppBookingGateway.class);
        when(gateway.enabled()).thenReturn(true);
        WhatsAppBookingController controller = new WhatsAppBookingController(mock(WhatsAppBookingService.class), gateway,
                mock(AssetIdentityAccess.class), new ObjectMapper(), "verify-token", "app-secret");

        assertEquals("challenge-123", controller.verify("subscribe", "verify-token", "challenge-123"));
        ResponseStatusException invalid = assertThrows(ResponseStatusException.class,
                () -> controller.verify("subscribe", "wrong-token", "challenge-123"));
        assertEquals(HttpStatus.FORBIDDEN, invalid.getStatusCode());
    }

    private static String sign(byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("app-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + java.util.HexFormat.of().formatHex(mac.doFinal(payload));
    }
}
