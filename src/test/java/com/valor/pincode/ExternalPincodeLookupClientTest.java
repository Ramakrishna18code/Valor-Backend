package com.valor.pincode;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExternalPincodeLookupClientTest {
    @Test
    void readsProviderJsonWithJackson2AfterSpringBootUpgrade() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/pincode/500001", exchange -> {
            byte[] body = "[{\"Status\":\"Success\",\"PostOffice\":[{\"Name\":\"Hyderabad G.P.O.\",\"Pincode\":\"500001\",\"State\":\"Telangana\",\"District\":\"Hyderabad\"}]}]"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var client = new ExternalPincodeLookupClient("http://127.0.0.1:" + server.getAddress().getPort());
            var locations = client.lookup("500001");
            assertEquals(1, locations.size());
            assertEquals("Hyderabad G.P.O.", locations.getFirst().postOffice());
        } finally {
            server.stop(0);
        }
    }
}
