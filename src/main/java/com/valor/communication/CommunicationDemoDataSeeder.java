package com.valor.communication;

import com.valor.auth.Role;
import com.valor.auth.User;
import jakarta.persistence.EntityManager;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seeds safe, clearly local-only communication examples for UI verification.
 * It is enabled only with the existing opt-in sample-data switch and is idempotent.
 */
@Component
@Profile("dev & !prod")
class CommunicationDemoDataSeeder implements ApplicationRunner {
    private final CommunicationUserRepository users;
    private final CommunicationTemplateRepository templates;
    private final CommunicationService communication;
    private final CommunicationMessageRepository messages;
    private final CommunicationStatusEventRepository statusEvents;
    private final EntityManager entityManager;
    private final boolean enabled;

    CommunicationDemoDataSeeder(CommunicationUserRepository users,
            CommunicationTemplateRepository templates,
            CommunicationService communication,
            CommunicationMessageRepository messages,
            CommunicationStatusEventRepository statusEvents,
            EntityManager entityManager,
            @Value("${dev.seed.sample-data-enabled:false}") boolean enabled) {
        this.users = users;
        this.templates = templates;
        this.communication = communication;
        this.messages = messages;
        this.statusEvents = statusEvents;
        this.entityManager = entityManager;
        this.enabled = enabled;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        ensureTemplates();
        users.activeRoles(List.of(Role.CUSTOMER, Role.TECHNICIAN)).forEach(this::seedFor);
    }

    private void seedFor(User user) {
        String name = displayName(user);
        seed(user, "DEV_COMM_SERVICE", "Service request update", "Your service request VALOR-DEMO-" + user.getId() + " is in progress.", name,
                Map.of("name", name, "serviceId", "VALOR-DEMO-" + user.getId(), "status", "In progress"));
        seed(user, "DEV_COMM_INVOICE", "Invoice ready for review", "Your Valor invoice INV-DEMO-" + user.getId() + " is ready. Amount: INR 2,450.", name,
                Map.of("name", name, "invoiceNumber", "INV-DEMO-" + user.getId(), "amount", "2,450", "currency", "INR"));
        seed(user, "DEV_COMM_APPOINTMENT", "Your service visit is scheduled", "Your Valor service visit is scheduled for 21 December, 10:00 am–12:00 pm.", name,
                Map.of("name", name, "serviceId", "VALOR-DEMO-" + user.getId(), "date", "21 December", "startTime", "10:00 am", "endTime", "12:00 pm"));
    }

    private void seed(User user, String eventType, String subject, String body, String name, Map<String, String> variables) {
        String key = "dev-communication-v1:" + user.getId() + ":" + eventType;
        List<CommunicationDtos.MessageView> created = communication.enqueueApplication(eventType, user.getId(),
                EnumSet.of(CommunicationChannel.EMAIL, CommunicationChannel.SMS, CommunicationChannel.WHATSAPP), variables, key, true);
        // Mark local demo messages as mock-delivered without invoking any provider.
        created.forEach(message -> messages.findById(message.id()).ifPresent(row -> {
            if (row.status == CommunicationStatus.PENDING) {
                row.status = CommunicationStatus.SENT;
                row.provider = "MOCK_LOCAL_DEMO";
                row.sentAt = LocalDateTime.now();
                messages.save(row);
                CommunicationStatusEvent event = new CommunicationStatusEvent();
                event.message = row; event.previousStatus = CommunicationStatus.PENDING;
                event.newStatus = CommunicationStatus.SENT; event.provider = "MOCK_LOCAL_DEMO";
                event.attemptNumber = 0; event.safeReason = "Local demo record; no external provider contacted.";
                statusEvents.save(event);
            }
        }));
    }

    private void ensureTemplates() {
        template("DEV_COMM_SERVICE", CommunicationChannel.EMAIL, "dev-service-email", "Hi {{name}}, {{serviceId}} needs your attention", "Hi {{name}},\n\nYour service request {{serviceId}} is currently {{status}}. We will keep you updated.\n\n— Valor Service Team");
        template("DEV_COMM_SERVICE", CommunicationChannel.SMS, "dev-service-sms", "Service update", "Hi {{name}}, your Valor request {{serviceId}} is {{status}}. — Valor");
        template("DEV_COMM_SERVICE", CommunicationChannel.WHATSAPP, "dev-service-whatsapp", "Hi {{name}}, service update", "Hi {{name}} 👋\n\nYour Valor service request {{serviceId}} is currently {{status}}. We will keep you updated.");
        template("DEV_COMM_INVOICE", CommunicationChannel.EMAIL, "dev-invoice-email", "Hi {{name}}, your invoice is ready", "Hi {{name}},\n\nYour Valor invoice {{invoiceNumber}} for {{amount}} {{currency}} is ready for review.\n\n— Valor Finance Team");
        template("DEV_COMM_INVOICE", CommunicationChannel.SMS, "dev-invoice-sms", "Invoice ready", "Hi {{name}}, Valor invoice {{invoiceNumber}} for {{amount}} {{currency}} is ready. — Valor");
        template("DEV_COMM_INVOICE", CommunicationChannel.WHATSAPP, "dev-invoice-whatsapp", "Hi {{name}}, invoice ready", "Hi {{name}} 👋\n\nYour Valor invoice {{invoiceNumber}} for {{amount}} {{currency}} is ready for review.");
        template("DEV_COMM_APPOINTMENT", CommunicationChannel.EMAIL, "dev-appointment-email", "Hi {{name}}, your service visit is scheduled", "Hi {{name}},\n\nYour Valor service visit for {{serviceId}} is scheduled for {{date}}, {{startTime}}–{{endTime}}.\n\n— Valor Service Team");
        template("DEV_COMM_APPOINTMENT", CommunicationChannel.SMS, "dev-appointment-sms", "Visit scheduled", "Hi {{name}}, your Valor visit is scheduled for {{date}} {{startTime}}–{{endTime}}. — Valor");
        template("DEV_COMM_APPOINTMENT", CommunicationChannel.WHATSAPP, "dev-appointment-whatsapp", "Hi {{name}}, visit scheduled", "Hi {{name}} 👋\n\nYour Valor service visit is scheduled for {{date}}, {{startTime}}–{{endTime}}.");
    }

    private void template(String eventType, CommunicationChannel channel, String key, String subject, String body) {
        if (templates.findTopByEventTypeAndChannelAndActiveTrueOrderByUpdatedAtDesc(eventType, channel).isPresent()) return;
        CommunicationTemplate template = new CommunicationTemplate();
        template.eventType = eventType; template.channel = channel; template.templateKey = key;
        template.subject = subject; template.body = body; template.variables = "name,serviceId,status,invoiceNumber,amount,currency,date,startTime,endTime"; template.active = true;
        templates.save(template);
    }

    private String displayName(User user) {
        if (user.getRole() == Role.CUSTOMER) {
            Object value = entityManager.createNativeQuery("select full_name from customer_profiles where user_id=?")
                    .setParameter(1, user.getId()).getResultStream().findFirst().orElse(null);
            if (value instanceof String text && !text.isBlank()) return text.trim();
        }
        String email = user.getEmail();
        if (email == null || email.isBlank()) return "there";
        String local = email.substring(0, email.indexOf('@') > 0 ? email.indexOf('@') : email.length());
        return local.replace('.', ' ').replace('_', ' ').replace('-', ' ').trim();
    }
}
