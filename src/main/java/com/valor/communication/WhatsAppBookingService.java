package com.valor.communication;

import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class WhatsAppBookingService {
    private static final String SERVICES = "1 Maintenance, 2 Repair, 3 Modernization, 4 Safety, 5 Installation, 6 Spare Parts";
    private final JdbcTemplate db;
    private final WhatsAppBookingGateway gateway;

    WhatsAppBookingService(JdbcTemplate db, WhatsAppBookingGateway gateway) {
        this.db = db;
        this.gateway = gateway;
    }

    record Session(String step, String name, String building, String serviceType, String details,
                   LocalDateTime updatedAt) {}

    @Transactional
    public String invite(String rawPhone, boolean optInConfirmed) {
        if (!optInConfirmed) throw new IllegalArgumentException("Customer WhatsApp opt-in must be confirmed");
        String phone = phone(rawPhone);
        if (db.queryForObject("SELECT COUNT(*) FROM whatsapp_booking_invitations WHERE phone=? AND created_at>?",
                Long.class, phone, LocalDateTime.now().minusHours(24)) > 0)
            throw new IllegalArgumentException("An invitation was already sent in the last 24 hours");
        String id = gateway.sendInvitation(phone);
        db.update("INSERT INTO whatsapp_booking_invitations(phone,provider_message_id) VALUES(?,?)", phone, id);
        return id;
    }

    @Transactional
    public void receive(String messageId, String rawPhone, String text) {
        if (messageId == null || messageId.isBlank() || messageId.length() > 255) return;
        String phone = phone(rawPhone);
        if (text == null || text.isBlank()) return;
        if (db.queryForObject("SELECT COUNT(*) FROM whatsapp_inbound_messages WHERE message_id=?", Long.class, messageId) > 0) return;
        try {
            db.update("INSERT INTO whatsapp_inbound_messages(message_id) VALUES(?)", messageId);
        } catch (DuplicateKeyException duplicate) {
            return;
        }

        String answer = text.trim();
        Session session = db.query("SELECT step,customer_name,building,service_type,details,updated_at "
                        + "FROM whatsapp_booking_sessions WHERE phone=? FOR UPDATE",
                (rs, row) -> new Session(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getTimestamp(6).toLocalDateTime()), phone)
                .stream().findFirst().orElse(null);
        boolean expired = session != null && session.updatedAt().isBefore(LocalDateTime.now().minusHours(48));
        if (expired) {
            db.update("DELETE FROM whatsapp_booking_sessions WHERE phone=?", phone);
            session = null;
        }
        if (answer.equalsIgnoreCase("CANCEL")) {
            db.update("DELETE FROM whatsapp_booking_sessions WHERE phone=?", phone);
            gateway.sendText(phone, "Your booking conversation was cancelled. Reply BOOK to start again.");
            return;
        }
        if (session == null && !answer.equalsIgnoreCase("BOOK")) {
            if (expired) gateway.sendText(phone, "Your booking conversation expired. Reply BOOK to start again.");
            return;
        }
        if (answer.equalsIgnoreCase("BOOK")) {
            save(phone, "NAME", null, null, null, null, session != null);
            gateway.sendText(phone, "Welcome to Valor Lift Service. What is your full name? Reply CANCEL at any time. For an urgent lift incident, call +91 77998 83994 now.");
            return;
        }

        switch (session.step()) {
            case "NAME" -> {
                if (!valid(answer, 120)) { gateway.sendText(phone, "Please send your name (up to 120 characters)."); return; }
                save(phone, "BUILDING", answer, null, null, null, true);
                gateway.sendText(phone, "What is the building name and address? (Up to 160 characters.)");
            }
            case "BUILDING" -> {
                if (!valid(answer, 160)) { gateway.sendText(phone, "Please send the building name and address (up to 160 characters)."); return; }
                save(phone, "SERVICE", session.name(), answer, null, null, true);
                gateway.sendText(phone, "Which service do you need? Reply with a number: " + SERVICES + ".");
            }
            case "SERVICE" -> {
                String type = serviceType(answer);
                if (type == null) { gateway.sendText(phone, "Please choose a service number: " + SERVICES + "."); return; }
                save(phone, "DETAILS", session.name(), session.building(), type, null, true);
                gateway.sendText(phone, "Briefly describe the lift issue or service needed (up to 1800 characters).");
            }
            case "DETAILS" -> {
                if (!valid(answer, 1800)) { gateway.sendText(phone, "Please describe the issue in up to 1800 characters."); return; }
                save(phone, "CONFIRM", session.name(), session.building(), session.serviceType(), answer, true);
                gateway.sendText(phone, summary(session.name(), session.building(), session.serviceType(), answer));
            }
            case "CONFIRM" -> {
                if (!answer.equalsIgnoreCase("YES")) {
                    if (answer.equalsIgnoreCase("NO")) {
                        save(phone, "NAME", null, null, null, null, true);
                        gateway.sendText(phone, "Let's start again. What is your full name?");
                    } else gateway.sendText(phone, "Reply YES to submit, NO to start over, or CANCEL to stop.");
                    return;
                }
                String reference = UUID.randomUUID().toString();
                db.update("INSERT INTO website_enquiries(reference_code,source,name,phone,building,service_type,message) VALUES(?,?,?,?,?,?,?)",
                        reference, "SERVICE", session.name(), "+" + phone, session.building(), session.serviceType(),
                        "[WhatsApp booking] " + session.details());
                db.update("DELETE FROM whatsapp_booking_sessions WHERE phone=?", phone);
                gateway.sendText(phone, "Your Valor service enquiry was received. This is not a confirmed booking. Reference: " + reference
                        + ". Our team will contact you to arrange the visit. For an urgent lift incident, call +91 77998 83994.");
            }
            default -> throw new IllegalStateException("Invalid WhatsApp booking step");
        }
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void deleteOldWebhookIds() {
        db.update("DELETE FROM whatsapp_inbound_messages WHERE received_at<?", LocalDateTime.now().minusDays(30));
    }

    private void save(String phone, String step, String name, String building, String serviceType,
                      String details, boolean exists) {
        if (exists) db.update("UPDATE whatsapp_booking_sessions SET step=?,customer_name=?,building=?,service_type=?,details=?,updated_at=CURRENT_TIMESTAMP(6) WHERE phone=?",
                step, name, building, serviceType, details, phone);
        else db.update("INSERT INTO whatsapp_booking_sessions(phone,step,customer_name,building,service_type,details) VALUES(?,?,?,?,?,?)",
                phone, step, name, building, serviceType, details);
    }

    private static String summary(String name, String building, String type, String details) {
        return "Please confirm your service enquiry:\nName: " + name + "\nBuilding: " + building
                + "\nService: " + type + "\nIssue: " + details
                + "\nReply YES to submit, NO to start over, or CANCEL to stop.";
    }

    private static boolean valid(String value, int max) {
        return !value.isBlank() && value.length() <= max && value.codePoints().noneMatch(c -> Character.isISOControl(c) && c != '\n');
    }

    private static String serviceType(String value) {
        return switch (value.toLowerCase()) {
            case "1", "maintenance" -> "Maintenance";
            case "2", "repair" -> "Repair";
            case "3", "modernization" -> "Modernization";
            case "4", "safety" -> "Safety";
            case "5", "installation" -> "Installation";
            case "6", "spare parts" -> "Spare Parts";
            default -> null;
        };
    }

    private static String phone(String value) {
        if (value == null) throw new IllegalArgumentException("Valid international WhatsApp phone number is required");
        String digits = value.replaceAll("\\D", "");
        if (digits.length() < 7 || digits.length() > 15) throw new IllegalArgumentException("Valid international WhatsApp phone number is required");
        return digits;
    }
}
