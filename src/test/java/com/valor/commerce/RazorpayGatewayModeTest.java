package com.valor.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RazorpayGatewayModeTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesLiveGatewayJsonWithJackson2Converter() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.razorpay.com/v1/orders"))
                .andRespond(withSuccess("{\"id\":\"order_fixture\",\"status\":\"created\"}", MediaType.APPLICATION_JSON));
        RazorpayGateway gateway = new RazorpayGateway("rzp_test_fixture", "secret-fixture", "webhook-fixture",
                "test", false, true, false, builder, mapper);

        assertEquals("order_fixture", gateway.createOrder(new BigDecimal("10.00"), "INR", "receipt").path("id").asText());
        server.verify();
    }

    @Test
    void explicitTestModeAcceptsTestKeyWithoutCallingGateway() {
        RazorpayGateway gateway = gateway("rzp_test_fixture", "test", false);

        assertDoesNotThrow(gateway::validateMode);
    }

    @Test
    void explicitLiveModeAcceptsLiveKeyDuringConfigurationValidationOnly() {
        RazorpayGateway gateway = gateway("rzp_live_fixture", "live", false);

        assertDoesNotThrow(gateway::validateMode);
    }

    @Test
    void mismatchedModeFailsBeforeExternalRequest() {
        RestClient rest = mock(RestClient.class);
        RazorpayGateway gateway = gateway("rzp_live_fixture", "test", false, rest);

        assertThrows(CommerceException.class,
                () -> gateway.createOrder(new BigDecimal("10.00"), "INR", "receipt"));
        verifyNoInteractions(rest);
    }

    @Test
    void missingOrInvalidModeFailsBeforeExternalRequest() {
        for (String mode : new String[]{"", "sandbox", "production"}) {
            RestClient rest = mock(RestClient.class);
            RazorpayGateway gateway = gateway("rzp_test_fixture", mode, false, rest);

            assertThrows(CommerceException.class,
                    () -> gateway.createOrder(new BigDecimal("10.00"), "INR", "receipt"));
            verifyNoInteractions(rest);
        }
    }

    @Test
    void missingCredentialsRemainSafelyRejected() {
        RazorpayGateway gateway = gateway("", "test", false);

        CommerceException error = assertThrows(CommerceException.class,
                () -> gateway.createOrder(new BigDecimal("10.00"), "INR", "receipt"));
        assertEquals(503, error.status);
        assertFalse(error.getMessage().contains("rzp_"));
    }

    @Test
    void offlineModeRemainsSeparateFromExternalModeGuard() {
        RazorpayGateway gateway = gateway("rzp_test_fixture", "", true);

        assertDoesNotThrow(() -> gateway.createOrder(new BigDecimal("10.00"), "INR", "receipt"));
    }

    @Test
    void disabledDevModeRejectsWithoutUsingRestOrSimulatingSuccess() {
        RestClient rest = mock(RestClient.class);
        RestClient.Builder builder = mock(RestClient.Builder.class);
        when(builder.baseUrl(anyString())).thenReturn(builder);
        when(builder.messageConverters(any(Consumer.class))).thenReturn(builder);
        when(builder.build()).thenReturn(rest);
        RazorpayGateway gateway = new RazorpayGateway("rzp_test_fixture", "secret-fixture",
                "webhook-fixture", "test", false, false, false, builder, mapper);

        CommerceException error = assertThrows(CommerceException.class,
                () -> gateway.createOrder(new BigDecimal("10.00"), "INR", "receipt"));
        assertEquals(503, error.status);
        verifyNoInteractions(rest);
    }

    private RazorpayGateway gateway(String keyId, String mode, boolean offline) {
        return gateway(keyId, mode, offline, mock(RestClient.class));
    }

    private RazorpayGateway gateway(String keyId, String mode, boolean offline, RestClient rest) {
        RestClient.Builder builder = mock(RestClient.Builder.class);
        when(builder.baseUrl(anyString())).thenReturn(builder);
        when(builder.messageConverters(any(Consumer.class))).thenReturn(builder);
        when(builder.build()).thenReturn(rest);
        return new RazorpayGateway(keyId, "secret-fixture", "webhook-fixture", mode, offline, true, false, builder, mapper);
    }
}
