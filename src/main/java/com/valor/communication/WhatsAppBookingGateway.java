package com.valor.communication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Sends booking replies inside a customer initiated conversation and approved invitations. */
@Component
class WhatsAppBookingGateway {
    private final RestClient rest;
    private final ObjectMapper json;
    private final WhatsAppProperties properties;
    private final String templateName;
    private final String templateLanguage;

    @Autowired
    WhatsAppBookingGateway(RestClient.Builder builder, ObjectMapper json, WhatsAppProperties properties,
            @Value("${whatsapp.booking-template-name:}") String templateName,
            @Value("${whatsapp.booking-template-language:en_US}") String templateLanguage) {
        this(builder.baseUrl("https://graph.facebook.com").build(), json, properties, templateName, templateLanguage);
    }

    WhatsAppBookingGateway(RestClient rest, ObjectMapper json, WhatsAppProperties properties,
            String templateName, String templateLanguage) {
        this.rest = rest;
        this.json = json;
        this.properties = properties;
        this.templateName = templateName;
        this.templateLanguage = templateLanguage;
    }

    boolean enabled() {
        return properties.enabled() && "meta".equalsIgnoreCase(properties.provider())
                && present(properties.apiKey()) && present(properties.phoneNumberId())
                && present(properties.graphApiVersion())
                && properties.phoneNumberId().matches("\\d+")
                && properties.graphApiVersion().matches("v\\d+\\.\\d+");
    }

    String phoneNumberId() { return properties.phoneNumberId(); }

    String sendText(String phone, String body) {
        return send(phone, Map.of("messaging_product", "whatsapp", "recipient_type", "individual",
                "to", phone, "type", "text", "text", Map.of("preview_url", false, "body", body)));
    }

    String sendInvitation(String phone) {
        if (!present(templateName) || !templateName.matches("[a-z0-9_]{1,512}")
                || !templateLanguage.matches("[A-Za-z_]{2,12}")) {
            throw new IllegalStateException("Approved WhatsApp booking template is not configured");
        }
        return send(phone, Map.of("messaging_product", "whatsapp", "recipient_type", "individual",
                "to", phone, "type", "template", "template", Map.of("name", templateName,
                        "language", Map.of("code", templateLanguage))));
    }

    private String send(String phone, Map<String, Object> payload) {
        if (!enabled()) throw new IllegalStateException("Meta WhatsApp booking is not enabled");
        try {
            String body = rest.post()
                    .uri("/{version}/{phoneId}/messages", properties.graphApiVersion(), properties.phoneNumberId())
                    .header("Authorization", "Bearer " + properties.apiKey().trim())
                    .body(payload).retrieve().body(String.class);
            JsonNode response = json.readTree(body);
            String id = response.path("messages").path(0).path("id").asText("");
            if (id.isBlank()) throw new IllegalStateException("Meta did not return a message ID");
            return id;
        } catch (RestClientException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            // Provider response bodies and credentials must never enter application logs or API responses.
            throw new IllegalStateException("Meta WhatsApp message could not be sent");
        }
    }

    private static boolean present(String value) { return value != null && !value.isBlank(); }
}
