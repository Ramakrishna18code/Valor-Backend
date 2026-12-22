package com.valor.communication;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import java.util.Properties;
import io.mailtrap.client.MailtrapClient;
import io.mailtrap.config.MailtrapConfig;
import io.mailtrap.factory.MailtrapClientFactory;
import io.mailtrap.model.request.emails.Address;
import io.mailtrap.model.request.emails.MailtrapMail;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@ConfigurationProperties(prefix = "email")
record EmailProperties(String provider, String host, Integer port, String username, String password,
        String apiKey, String from, String fromName, String replyTo, boolean enabled,
        Integer connectionTimeoutMs, Integer readTimeoutMs, Integer writeTimeoutMs,
        boolean sandbox, Long sandboxId) {
    EmailProperties {
        provider = provider == null || provider.isBlank() ? "mock" : provider.trim();
        from = from == null || from.isBlank() ? "no-reply@example.test" : from.trim();
        fromName = fromName == null || fromName.isBlank() ? "Valor" : fromName.trim();
        replyTo = replyTo == null || replyTo.isBlank() ? from : replyTo.trim();
        connectionTimeoutMs = connectionTimeoutMs == null ? 5000 : connectionTimeoutMs;
        readTimeoutMs = readTimeoutMs == null ? 5000 : readTimeoutMs;
        writeTimeoutMs = writeTimeoutMs == null ? 5000 : writeTimeoutMs;
    }
}

@ConfigurationProperties(prefix = "sms")
record SmsProperties(String provider, String msg91AuthKey, String msg91TemplateId, String msg91SenderId, boolean enabled) {
    SmsProperties { provider = provider == null || provider.isBlank() ? "mock" : provider.trim(); }
}

@ConfigurationProperties(prefix = "whatsapp")
record WhatsAppProperties(String provider, String apiKey, String templateId, String namespace, String sender, boolean enabled,
        String phoneNumberId, String graphApiVersion, String allowedRecipients) {
    WhatsAppProperties { provider = provider == null || provider.isBlank() ? "mock" : provider.trim(); }
}

record ProviderRequest(String recipient, String sender, String senderName, String replyTo,
        String subject, String htmlBody, String textBody, String communicationMessageId,
        String eventType, String templateKey, String idempotencyKey) {
    String body() { return (htmlBody == null ? "" : htmlBody) + "\n" + (textBody == null ? "" : textBody); }
}
record ProviderResult(boolean success, String provider, String providerMessageId, String failureReason) {
    static ProviderResult ok(String provider) { return new ProviderResult(true, provider, provider + "-" + UUID.randomUUID(), null); }
    static ProviderResult fail(String provider, String reason) { return new ProviderResult(false, provider, null, reason); }
}

interface EmailProvider { ProviderResult send(ProviderRequest request); }
interface SmsProvider { ProviderResult send(ProviderRequest request); }
interface WhatsAppProvider { ProviderResult send(ProviderRequest request); }

@Component
@ConditionalOnProperty(name = "email.provider", havingValue = "mock", matchIfMissing = true)
class MockEmailProvider implements EmailProvider {
    private final EmailProperties properties;
    MockEmailProvider(EmailProperties properties) { this.properties = properties; }
    public ProviderResult send(ProviderRequest request) {
        if (request.body().contains("FORCE_PROVIDER_FAILURE")) return ProviderResult.fail("MOCK_EMAIL", "mock email failure token=hidden");
        return ProviderResult.ok("MOCK_EMAIL");
    }
}

@Component
@ConditionalOnProperty(name = "email.provider", havingValue = "smtp")
class SmtpEmailProvider implements EmailProvider {
    private final EmailProperties properties;
    private final JavaMailSender testSender;

    @Autowired
    SmtpEmailProvider(EmailProperties properties) { this(properties, null); }
    SmtpEmailProvider(EmailProperties properties, JavaMailSender testSender) { this.properties = properties; this.testSender = testSender; }

    @Override
    public ProviderResult send(ProviderRequest request) {
        if (!properties.enabled()) return ProviderResult.fail("SMTP", "SMTP delivery disabled");
        String configurationError = configurationError();
        if (configurationError != null) return ProviderResult.fail("SMTP", configurationError);
        try {
            JavaMailSender sender = testSender == null ? configuredSender() : testSender;
            var message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setTo(request.recipient());
            helper.setFrom(new InternetAddress(request.sender(), request.senderName()).toString());
            if (request.replyTo() != null && !request.replyTo().isBlank()) helper.setReplyTo(request.replyTo());
            helper.setSubject(request.subject() == null ? request.eventType() : request.subject());
            helper.setText(request.textBody() == null ? "" : request.textBody(), request.htmlBody());
            sender.send(message);
            return ProviderResult.ok("SMTP");
        } catch (MessagingException | java.io.UnsupportedEncodingException | RuntimeException ex) {
            return ProviderResult.fail("SMTP", "SMTP delivery failed (" + ex.getClass().getSimpleName() + ")");
        }
    }

    private JavaMailSender configuredSender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(properties.host().trim()); sender.setPort(properties.port());
        sender.setUsername(properties.username().trim()); sender.setPassword(properties.password());
        Properties javaMail = sender.getJavaMailProperties();
        javaMail.put("mail.transport.protocol", "smtp"); javaMail.put("mail.smtp.auth", "true");
        javaMail.put("mail.smtp.starttls.enable", "true"); javaMail.put("mail.smtp.starttls.required", "true");
        javaMail.put("mail.smtp.connectiontimeout", String.valueOf(properties.connectionTimeoutMs()));
        javaMail.put("mail.smtp.timeout", String.valueOf(properties.readTimeoutMs()));
        javaMail.put("mail.smtp.writetimeout", String.valueOf(properties.writeTimeoutMs()));
        return sender;
    }

    private String configurationError() {
        if (blank(properties.host()) || properties.port() == null || properties.port() < 1 || properties.port() > 65535)
            return "SMTP configuration missing or invalid";
        if (blank(properties.username()) || blank(properties.password()) || blank(properties.from()))
            return "SMTP configuration missing or invalid";
        if (properties.connectionTimeoutMs() < 1 || properties.readTimeoutMs() < 1 || properties.writeTimeoutMs() < 1)
            return "SMTP configuration missing or invalid";
        return null;
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}

@Component
@ConditionalOnProperty(name = "email.provider", havingValue = "mailtrap")
class MailtrapEmailProvider implements EmailProvider {
    private final EmailProperties properties;

    MailtrapEmailProvider(EmailProperties properties) { this.properties = properties; }

    @Override
    public ProviderResult send(ProviderRequest request) {
        if (!properties.enabled()) return ProviderResult.fail("MAILTRAP", "Mailtrap delivery disabled");
        if (blank(properties.apiKey()) || blank(properties.from())) {
            return ProviderResult.fail("MAILTRAP", "Mailtrap configuration missing or invalid");
        }
        if (properties.sandbox() && (properties.sandboxId() == null || properties.sandboxId() < 1)) {
            return ProviderResult.fail("MAILTRAP", "Mailtrap sandbox configuration missing or invalid");
        }
        try {
            var configBuilder = new MailtrapConfig.Builder().token(properties.apiKey().trim());
            if (properties.sandbox()) configBuilder.sandbox(true).sandboxId(properties.sandboxId());
            MailtrapClient client = MailtrapClientFactory.createMailtrapClient(configBuilder.build());
            var mailBuilder = MailtrapMail.builder()
                    .from(new Address(properties.from().trim(), properties.fromName()))
                    .to(List.of(new Address(request.recipient())))
                    .subject(request.subject() == null ? request.eventType() : request.subject())
                    .text(request.textBody() == null ? "" : request.textBody())
                    .html(request.htmlBody() == null ? "" : request.htmlBody())
                    .category(request.templateKey() == null ? request.eventType() : request.templateKey());
            if (request.replyTo() != null && !request.replyTo().isBlank()) {
                mailBuilder.replyTo(new Address(request.replyTo().trim()));
            }
            client.send(mailBuilder.build());
            return ProviderResult.ok("MAILTRAP");
        } catch (RuntimeException ex) {
            return ProviderResult.fail("MAILTRAP", "Mailtrap delivery failed (" + ex.getClass().getSimpleName() + ")");
        }
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}

@Component class MockSmsProvider implements SmsProvider {
    public ProviderResult send(ProviderRequest request) { return request.body().contains("FORCE_PROVIDER_FAILURE") ? ProviderResult.fail("MOCK_SMS", "provider failed token=hidden") : ProviderResult.ok("MOCK_SMS"); }
}
@Component
@ConditionalOnProperty(name = "whatsapp.provider", havingValue = "mock", matchIfMissing = true)
class MockWhatsAppProvider implements WhatsAppProvider {
    public ProviderResult send(ProviderRequest request) { return request.body().contains("FORCE_PROVIDER_FAILURE") ? ProviderResult.fail("MOCK_WHATSAPP", "provider failed token=hidden") : ProviderResult.ok("MOCK_WHATSAPP"); }
}

@Component
@ConditionalOnProperty(name = "whatsapp.provider", havingValue = "meta")
class MetaWhatsAppProvider implements WhatsAppProvider {
    private static final String PROVIDER = "META_WHATSAPP";
    private final WhatsAppProperties properties;
    private final RestClient rest;
    private final ObjectMapper mapper;

    @Autowired
    MetaWhatsAppProvider(WhatsAppProperties properties, RestClient.Builder builder, ObjectMapper mapper) {
        this(properties, builder.baseUrl("https://graph.facebook.com").build(), mapper);
    }

    MetaWhatsAppProvider(WhatsAppProperties properties, RestClient rest, ObjectMapper mapper) {
        this.properties = properties;
        this.rest = rest;
        this.mapper = mapper;
    }

    @Override
    public ProviderResult send(ProviderRequest request) {
        if (!properties.enabled()) return ProviderResult.fail(PROVIDER, "Meta WhatsApp delivery disabled");
        if (blank(properties.apiKey()) || blank(properties.phoneNumberId()) || blank(properties.graphApiVersion())
                || blank(properties.allowedRecipients())) {
            return ProviderResult.fail(PROVIDER, "Meta WhatsApp configuration missing");
        }
        if (!properties.graphApiVersion().matches("v\\d+\\.\\d+") || !properties.phoneNumberId().matches("\\d+")) {
            return ProviderResult.fail(PROVIDER, "Meta WhatsApp configuration invalid");
        }
        String recipient = digits(request.recipient());
        if (recipient.length() < 7 || recipient.length() > 15) {
            return ProviderResult.fail(PROVIDER, "WhatsApp recipient number is invalid");
        }
        boolean allowlisted = List.of(properties.allowedRecipients().split(",")).stream()
                .map(MetaWhatsAppProvider::digits).anyMatch(recipient::equals);
        if (!allowlisted) return ProviderResult.fail(PROVIDER, "WhatsApp recipient is not on the demo allowlist");
        if (request.textBody() == null || request.textBody().isBlank()) {
            return ProviderResult.fail(PROVIDER, "WhatsApp message content is empty");
        }

        try {
            String responseBody = rest.post()
                    .uri("/{apiVersion}/{phoneNumberId}/messages", properties.graphApiVersion(), properties.phoneNumberId())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.apiKey().trim())
                    .body(Map.of(
                            "messaging_product", "whatsapp",
                            "recipient_type", "individual",
                            "to", recipient,
                            "type", "text",
                            "text", Map.of("preview_url", false, "body", request.textBody())))
                    .retrieve()
                    .body(String.class);
            JsonNode response = mapper.readTree(responseBody);
            String messageId = response == null ? null : response.path("messages").path(0).path("id").asText(null);
            return blank(messageId) ? ProviderResult.fail(PROVIDER, "Meta WhatsApp response did not include a message ID")
                    : new ProviderResult(true, PROVIDER, messageId, null);
        } catch (JsonProcessingException ex) {
            return ProviderResult.fail(PROVIDER, "Meta WhatsApp response was invalid");
        } catch (RestClientResponseException ex) {
            return ProviderResult.fail(PROVIDER, "Meta WhatsApp request failed (HTTP " + ex.getStatusCode().value() + ")");
        } catch (RestClientException ex) {
            return ProviderResult.fail(PROVIDER, "Meta WhatsApp request failed");
        }
    }

    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("\\D", "");
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}

class Msg91WhatsAppProvider implements WhatsAppProvider {
    private final WhatsAppProperties properties;
    Msg91WhatsAppProvider(WhatsAppProperties properties) { this.properties = properties; }
    public ProviderResult send(ProviderRequest request) {
        if (properties.apiKey() == null || properties.apiKey().isBlank()) return ProviderResult.fail("MSG91_WHATSAPP", "MSG91 WhatsApp configuration missing");
        return ProviderResult.fail("MSG91_WHATSAPP", "MSG91 WhatsApp external delivery not activated");
    }
}
