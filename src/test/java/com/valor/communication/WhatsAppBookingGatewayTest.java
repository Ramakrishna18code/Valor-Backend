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

class WhatsAppBookingGatewayTest {
    private static final String TOKEN = "test-access-token";
    private static final String PHONE = "919999888877";

    @Test
    void sendsApprovedInvitationTemplateToTestRecipient() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://graph.facebook.com/v25.0/123456789012345/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(jsonPath("$.messaging_product").value("whatsapp"))
                .andExpect(jsonPath("$.to").value(PHONE))
                .andExpect(jsonPath("$.type").value("template"))
                .andExpect(jsonPath("$.template.name").value("valor_booking_invite"))
                .andExpect(jsonPath("$.template.language.code").value("en_US"))
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.invite\"}]}", MediaType.APPLICATION_JSON));

        WhatsAppBookingGateway gateway = new WhatsAppBookingGateway(builder.baseUrl("https://graph.facebook.com").build(),
                new ObjectMapper(), properties(), "valor_booking_invite", "en_US");
        assertEquals("wamid.invite", gateway.sendInvitation(PHONE));
        server.verify();
    }

    @Test
    void sendsChatReplyAsText() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://graph.facebook.com/v25.0/123456789012345/messages"))
                .andExpect(jsonPath("$.to").value(PHONE))
                .andExpect(jsonPath("$.type").value("text"))
                .andExpect(jsonPath("$.text.body").value("Reply BOOK to start"))
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"wamid.reply\"}]}", MediaType.APPLICATION_JSON));

        WhatsAppBookingGateway gateway = new WhatsAppBookingGateway(builder.baseUrl("https://graph.facebook.com").build(),
                new ObjectMapper(), properties(), "valor_booking_invite", "en_US");
        assertEquals("wamid.reply", gateway.sendText(PHONE, "Reply BOOK to start"));
        server.verify();
    }

    @Test
    void refusesUnconfiguredTemplateBeforeCallingMeta() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        WhatsAppBookingGateway gateway = new WhatsAppBookingGateway(builder.baseUrl("https://graph.facebook.com").build(),
                new ObjectMapper(), properties(), "", "en_US");
        assertThrows(IllegalStateException.class, () -> gateway.sendInvitation(PHONE));
        server.verify();
    }

    private static WhatsAppProperties properties() {
        return new WhatsAppProperties("meta", TOKEN, "", "", "", true,
                "123456789012345", "v25.0", "");
    }
}
