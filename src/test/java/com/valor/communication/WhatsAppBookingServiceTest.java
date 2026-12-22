package com.valor.communication;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WhatsAppBookingServiceTest {
    private JdbcTemplate db;
    private WhatsAppBookingGateway gateway;
    private WhatsAppBookingService bookings;

    @BeforeEach
    void setUp() {
        db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:wa-booking-" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        db.execute("CREATE TABLE whatsapp_booking_sessions(phone VARCHAR(15) PRIMARY KEY, step VARCHAR(16), customer_name VARCHAR(120), building VARCHAR(160), service_type VARCHAR(80), details VARCHAR(2000), updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        db.execute("CREATE TABLE whatsapp_inbound_messages(message_id VARCHAR(255) PRIMARY KEY, received_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        db.execute("CREATE TABLE whatsapp_booking_invitations(id BIGINT AUTO_INCREMENT PRIMARY KEY, phone VARCHAR(15), provider_message_id VARCHAR(255), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        db.execute("CREATE TABLE website_enquiries(reference_code VARCHAR(36) PRIMARY KEY, source VARCHAR(16), name VARCHAR(120), phone VARCHAR(24), building VARCHAR(160), service_type VARCHAR(80), message VARCHAR(2000))");
        gateway = mock(WhatsAppBookingGateway.class);
        when(gateway.sendText(anyString(), anyString())).thenReturn("wamid.reply");
        when(gateway.sendInvitation(anyString())).thenReturn("wamid.invite");
        bookings = new WhatsAppBookingService(db, gateway);
    }

    @Test
    void conversationCreatesOneReviewableEnquiryAndIgnoresRetriedMessage() {
        send("one", "BOOK");
        send("two", "Rama Krishna");
        send("three", "Tower A, Hyderabad");
        send("four", "2");
        send("five", "Lift is noisy");
        send("six", "YES");
        send("six", "YES");

        List<String> names = db.queryForList("SELECT name FROM website_enquiries", String.class);
        assertEquals(List.of("Rama Krishna"), names);
        assertEquals("Repair", db.queryForObject("SELECT service_type FROM website_enquiries", String.class));
        assertEquals("[WhatsApp booking] Lift is noisy", db.queryForObject("SELECT message FROM website_enquiries", String.class));
        assertEquals(0L, db.queryForObject("SELECT COUNT(*) FROM whatsapp_booking_sessions", Long.class));
        verify(gateway, times(6)).sendText(eq("919999888877"), anyString());
    }

    @Test
    void invitationRequiresOptInAndLimitsRepeatSends() {
        assertThrows(IllegalArgumentException.class, () -> bookings.invite("+91 99998 88877", false));
        assertEquals("wamid.invite", bookings.invite("+91 99998 88877", true));
        assertThrows(IllegalArgumentException.class, () -> bookings.invite("+91 99998 88877", true));
        verify(gateway, times(1)).sendInvitation("919999888877");
    }

    @Test
    void unrelatedIncomingChatDoesNotStartBookingBot() {
        send("ordinary-message", "Hello, I need an invoice copy");
        assertEquals(0L, db.queryForObject("SELECT COUNT(*) FROM whatsapp_booking_sessions", Long.class));
        verify(gateway, never()).sendText(anyString(), anyString());
    }

    private void send(String id, String text) { bookings.receive(id, "+91 99998 88877", text); }
}
