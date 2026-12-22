package com.valor.communication;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class MetaWhatsAppProviderTest {
    private static final String TOKEN = "demo-access-token";
    private static final String RECIPIENT = "+1 (555) 123-4567";

    @Test
    void sendsTextToConfiguredMetaTestRecipientAndStoresProviderMessageId() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://graph.facebook.com/v25.0/123456789012345/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(jsonPath("$.messaging_product").value("whatsapp"))
                .andExpect(jsonPath("$.to").value("15551234567"))
                .andExpect(jsonPath("$.type").value("text"))
                .andExpect(jsonPath("$.text.body").value("Hello demo"))
                .andRespond(withSuccess("""
                        {"messages":[{"id":"wamid.DEMO123"}]}
                        """, MediaType.APPLICATION_JSON));

        MetaWhatsAppProvider provider = new MetaWhatsAppProvider(properties(), builder, new ObjectMapper());
        ProviderResult result = provider.send(request(RECIPIENT, "Hello demo"));

        assertTrue(result.success());
        assertEquals("META_WHATSAPP", result.provider());
        assertEquals("wamid.DEMO123", result.providerMessageId());
        server.verify();
    }

    @Test
    void refusesRecipientsOutsideDemoAllowlistWithoutCallingMeta() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MetaWhatsAppProvider provider = new MetaWhatsAppProvider(properties(), builder, new ObjectMapper());

        ProviderResult result = provider.send(request("+15551230000", "Hello demo"));

        assertFalse(result.success());
        assertEquals("WhatsApp recipient is not on the demo allowlist", result.failureReason());
        server.verify();
    }

    @Test
    void doesNotExposeMetaErrorBodyOrAccessToken() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://graph.facebook.com/v25.0/123456789012345/messages"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"token=" + TOKEN + "\"}"));
        MetaWhatsAppProvider provider = new MetaWhatsAppProvider(properties(), builder, new ObjectMapper());

        ProviderResult result = provider.send(request(RECIPIENT, "Hello demo"));

        assertFalse(result.success());
        assertEquals("Meta WhatsApp request failed (HTTP 400)", result.failureReason());
        assertFalse(result.failureReason().contains(TOKEN));
        server.verify();
    }

    private static WhatsAppProperties properties() {
        return new WhatsAppProperties("meta", TOKEN, "", "", "", true,
                "123456789012345", "v25.0", RECIPIENT);
    }

    private static ProviderRequest request(String recipient, String body) {
        return new ProviderRequest(recipient, null, null, null, null, null, body,
                "1", "DEMO_EVENT", "demo-template", "demo-idempotency-key");
    }
}
