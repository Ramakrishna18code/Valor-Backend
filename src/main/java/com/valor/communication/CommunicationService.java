package com.valor.communication;

import com.valor.auth.*;
import com.valor.notifications.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.*;
import org.springframework.data.domain.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import static com.valor.communication.CommunicationDtos.*;

@Service
@Transactional
public class CommunicationService {
    private static final Logger log = LoggerFactory.getLogger(CommunicationService.class);
    private final CommunicationTemplateRepository templates; private final CommunicationPreferenceRepository preferences;
    private final CommunicationEventRepository events; private final CommunicationMessageRepository messages; private final CommunicationStatusEventRepository statusEvents; private final CommunicationConsentEventRepository consentEvents; private final CommunicationUserRepository users;
    private final EmailProvider email; private final SmsProvider sms; private final WhatsAppProvider whatsapp; private final NotificationService notifications;
    private final AssetIdentityAccess identities; private final Clock clock; private final EmailProperties emailProperties;
    private final TransactionTemplate idempotentWrite;

    public CommunicationService(CommunicationTemplateRepository templates, CommunicationPreferenceRepository preferences,
            CommunicationEventRepository events, CommunicationMessageRepository messages, CommunicationStatusEventRepository statusEvents, CommunicationConsentEventRepository consentEvents, CommunicationUserRepository users,
            EmailProvider email, SmsProvider sms, WhatsAppProvider whatsapp, NotificationService notifications,
            AssetIdentityAccess identities, Clock clock, EmailProperties emailProperties, PlatformTransactionManager transactionManager) {
        this.templates = templates; this.preferences = preferences; this.events = events; this.messages = messages; this.statusEvents = statusEvents; this.consentEvents = consentEvents; this.users = users;
        this.email = email; this.sms = sms; this.whatsapp = whatsapp; this.notifications = notifications; this.identities = identities; this.clock = clock; this.emailProperties = emailProperties;
        this.idempotentWrite = new TransactionTemplate(transactionManager);
        this.idempotentWrite.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public List<MessageView> enqueue(SendRequest input) {
        identities.requireAdmin();
        return enqueueInternal(input, false);
    }

    public List<MessageView> enqueueApplicationEmail(String eventType, Long recipientUserId, Map<String,String> variables, String idempotencyKey, boolean mandatory) {
        return enqueueInternal(new SendRequest(eventType, recipientUserId, Set.of(CommunicationChannel.EMAIL), null, variables, idempotencyKey), mandatory);
    }
    public List<MessageView> enqueueApplication(String eventType, Long recipientUserId, Set<CommunicationChannel> channels, Map<String,String> variables, String idempotencyKey, boolean mandatory) {
        return enqueueInternal(new SendRequest(eventType, recipientUserId, channels, null, variables, idempotencyKey), mandatory);
    }

    /** Records a delivered registration email without retaining its verification secret. */
    public void recordRegistrationEmail(Long recipientUserId, String registrationId) {
        User recipient = users.findById(recipientUserId).orElseThrow(() -> new CommunicationException(404, "Communication recipient not found."));
        String key = "registration-email:" + registrationId;
        if (events.findByIdempotencyKey(key).isPresent()) return;
        CommunicationEvent event = new CommunicationEvent(); event.eventType = "ACCOUNT_EMAIL_VERIFICATION"; event.recipient = recipient; event.idempotencyKey = key; event.payload = "{}"; event = events.save(event);
        CommunicationMessage message = new CommunicationMessage(); message.event = event; message.recipient = recipient; message.recipientType = recipientType(recipient.getRole()); message.businessCategory = CommunicationCategory.ACCOUNT_SECURITY; message.direction = CommunicationDirection.OUTBOUND; message.channel = CommunicationChannel.EMAIL; message.templateKey = "ACCOUNT_EMAIL_VERIFICATION"; message.subject = "Verify your Valor email"; message.body = "Verification email sent. The verification code is not retained in communication history."; message.sensitiveRedacted = true; message.recipientMasked = masked(recipient, CommunicationChannel.EMAIL); message.status = CommunicationStatus.SENT; message.provider = "REGISTRATION_TRANSPORT"; message.sentAt = LocalDateTime.now(clock); messages.saveAndFlush(message); recordStatus(message, CommunicationStatus.PENDING, CommunicationStatus.SENT, message.provider, null, 0, null);
    }

    /** Payment reminders use all configured billing channels without exposing the package-private channel enum. */
    public List<MessageView> enqueuePaymentReminder(Long recipientUserId, Map<String,String> variables, String idempotencyKey) {
        return enqueueApplication("PAYMENT_INVOICE_REMINDER", recipientUserId,
                Set.of(CommunicationChannel.IN_APP, CommunicationChannel.EMAIL, CommunicationChannel.SMS), variables, idempotencyKey, false);
    }
    public List<MessageView> enqueueDailyServiceReport(Long recipientUserId, Map<String,String> variables, String idempotencyKey) {
        return enqueueApplicationEmail("DAILY_SERVICE_REMINDER_REPORT", recipientUserId, variables, idempotencyKey, false);
    }

    private List<MessageView> enqueueInternal(SendRequest input, boolean mandatory) {
        try {
            return idempotentWrite.execute(status -> enqueueInternalOnce(input, mandatory));
        } catch (DataIntegrityViolationException ex) {
            if (!isIdempotencyConflict(ex) || input.idempotencyKey() == null) throw ex;
            CommunicationEvent event = events.findByIdempotencyKey(input.idempotencyKey()).orElseThrow(() -> ex);
            return input.channels().stream().filter(channel -> mandatory || allowed(event.recipient, channel, input.eventType()))
                    .map(channel -> messages.findByEventIdAndChannel(event.id, channel).map(this::view).orElse(null))
                    .filter(Objects::nonNull).toList();
        }
    }

    private List<MessageView> enqueueInternalOnce(SendRequest input, boolean mandatory) {
        User recipient = users.findById(input.recipientUserId()).orElseThrow(() -> new CommunicationException(404, "We could not find the notification recipient."));
        CommunicationEvent event = events.findByIdempotencyKey(input.idempotencyKey()).orElseGet(() -> {
            CommunicationEvent e = new CommunicationEvent(); e.eventType = input.eventType(); e.recipient = recipient;
            e.idempotencyKey = input.idempotencyKey(); e.payload = payload(input.variables()); return events.save(e);
        });
        List<MessageView> result = new ArrayList<>();
        for (CommunicationChannel channel : input.channels()) if (mandatory || allowed(recipient, channel, input.eventType())) {
            Optional<CommunicationMessage> existing = messages.findByEventIdAndChannel(event.id, channel);
            if (existing.isPresent()) { result.add(view(existing.get())); continue; }
            Optional<CommunicationTemplate> template = templates.findTopByEventTypeAndChannelAndActiveTrueOrderByUpdatedAtDesc(input.eventType(), channel);
            Map<String,String> vars = withEvent(input.variables(), input.eventType());
            CommunicationMessage m = new CommunicationMessage(); m.event = event; m.recipient = recipient; m.channel = channel;
            m.recipientType = recipientType(recipient.getRole()); m.businessCategory = category(input.eventType()); m.direction = CommunicationDirection.OUTBOUND;
            m.template = template.orElse(null); m.templateKey = input.templateKey() != null ? input.templateKey() : template.map(t -> t.templateKey).orElse(input.eventType());
            m.subject = render(template.map(t -> t.subject).orElse(fallbackSubject(input.eventType())), vars);
            m.body = textFallback(render(template.map(t -> t.body).orElse(fallbackBody(input.eventType())), vars));
            if (channel == CommunicationChannel.EMAIL) {
                m.htmlBody = html(render(template.map(t -> t.body).orElse(fallbackBody(input.eventType())), vars));
                m.fromAddress = value(vars, "from", emailProperties.from());
                m.fromName = value(vars, "fromName", emailProperties.fromName());
                m.replyTo = value(vars, "replyTo", emailProperties.replyTo());
            }
            m.recipientMasked = masked(recipient, channel);
            result.add(view(messages.saveAndFlush(m)));
        }
        if (result.isEmpty()) result.addAll(messages.list(null, null, null, null, null, null, null, PageRequest.of(0, 100)).stream()
                .filter(m -> m.event.id.equals(event.id)).map(this::view).toList());
        return result;
    }

    private static boolean isIdempotencyConflict(DataIntegrityViolationException ex) {
        String text = ex.toString().toLowerCase(Locale.ROOT);
        return text.contains("uk_comm_event_idempotency") || text.contains("uk_comm_message_channel")
                || text.contains("idempotency_key") || text.contains("event_id") && text.contains("channel");
    }

    public MessageView process(Long id) {
        CommunicationMessage message = messages.detail(id).orElseThrow(() -> new CommunicationException(404, "Communication message not found"));
        if (message.status == CommunicationStatus.SENT || message.status == CommunicationStatus.DELIVERED || message.status == CommunicationStatus.CANCELLED) return view(message);
        CommunicationStatus previous = message.status; message.status = CommunicationStatus.PROCESSING; recordStatus(message, previous, CommunicationStatus.PROCESSING, null, null, message.retryCount, null);
        ProviderResult result = send(message);
        LocalDateTime now = LocalDateTime.now(clock);
        message.provider = result.provider(); message.providerMessageId = result.providerMessageId();
        if (result.success()) {
            message.status = CommunicationStatus.SENT; message.sentAt = now; message.failureReason = null; message.nextRetryAt = null;
        } else {
            message.status = CommunicationStatus.FAILED; message.failedAt = now; message.failureReason = safeFailure(result.failureReason());
            message.retryCount++; message.nextRetryAt = message.retryCount < message.maxRetryCount ? now.plusMinutes(Math.min(60, 5L * message.retryCount)) : null;
        }
        recordStatus(message, CommunicationStatus.PROCESSING, message.status, result.provider(), result.providerMessageId(), message.retryCount, result.failureReason());
        log.info("communication status event={} channel={} status={} provider={} messageId={} recipient={} retry={} failure={}",
                message.event.eventType, message.channel, message.status, message.provider, message.providerMessageId, message.recipientMasked, message.retryCount, message.failureReason);
        return view(message);
    }

    public int processDueRetries(int limit) {
        var due = messages.dueRetries(LocalDateTime.now(clock), PageRequest.of(0, Math.max(1, Math.min(limit, 100))));
        due.forEach(m -> process(m.id)); return due.getNumberOfElements();
    }

    @Transactional(readOnly = true) public PageView list(CommunicationStatus status, int page, int size) {
        identities.requireAdmin(); if (page < 0 || size < 1 || size > 100) throw new CommunicationException(400, "Please choose a valid page number.");
        var rows = messages.list(status, null, null, null, null, null, null, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        return new PageView(rows.getContent().stream().map(this::view).toList(), rows.getNumber(), rows.getSize(), rows.getTotalElements(), rows.getTotalPages());
    }
    @Transactional(readOnly = true) public PageView adminList(CommunicationStatus status, CommunicationChannel channel, CommunicationCategory category, CommunicationRecipientType recipientType, String query, LocalDateTime fromDate, LocalDateTime toDate, int page, int size) {
        identities.requireAdmin(); if (page < 0 || size < 1 || size > 100) throw new CommunicationException(400, "Please choose a valid page number.");
        String q=query==null||query.isBlank()?null:query.trim(); if(q!=null&&q.length()>120) throw new CommunicationException(400,"Search text is too long.");
        if (fromDate != null && toDate != null && !fromDate.isBefore(toDate)) throw new CommunicationException(400,"The date range is invalid.");
        var rows=messages.list(status,channel,category,recipientType,q,fromDate,toDate,PageRequest.of(page,size,Sort.by(Sort.Direction.DESC,"createdAt","id")));
        return new PageView(rows.getContent().stream().map(this::view).toList(),rows.getNumber(),rows.getSize(),rows.getTotalElements(),rows.getTotalPages());
    }
    @Transactional(readOnly = true) public MessageDetail adminDetail(Long id) {
        identities.requireAdmin();
        CommunicationMessage m = messages.detail(id).orElseThrow(() -> new CommunicationException(404, "Communication message not found"));
        var history = statusEvents.findByMessageIdOrderByOccurredAtAscIdAsc(id).stream()
                .map(e -> new StatusEventView(e.id, e.previousStatus, e.newStatus, e.provider, e.providerMessageId, e.attemptNumber, e.safeReason, e.occurredAt)).toList();
        return new MessageDetail(view(m), history);
    }
    @Transactional(readOnly = true) public PageView history(CommunicationChannel channel, CommunicationCategory category, String query, int page, int size) {
        User actor = identities.actor();
        if (actor.getRole() != Role.CUSTOMER && actor.getRole() != Role.TECHNICIAN) throw new AccessDeniedException("You do not have permission to access this information.");
        if (page < 0 || size < 1 || size > 100) throw new CommunicationException(400, "Please choose a valid page number.");
        String q = query == null || query.isBlank() ? null : query.trim();
        if (q != null && q.length() > 120) throw new CommunicationException(400, "Search text is too long.");
        var rows = messages.history(actor.getId(), channel, category, q, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        var items = rows.getContent().stream().filter(m -> actor.getRole() == Role.CUSTOMER || m.businessCategory == CommunicationCategory.SERVICE_MAINTENANCE || m.businessCategory == CommunicationCategory.CUSTOMER_SUPPORT || m.businessCategory == CommunicationCategory.ACCOUNT_SECURITY).map(this::view).toList();
        return new PageView(items, rows.getNumber(), rows.getSize(), rows.getTotalElements(), rows.getTotalPages());
    }
    @Transactional(readOnly = true) public MessageDetail historyDetail(Long id) {
        User actor = identities.actor();
        CommunicationMessage m = messages.detail(id).orElseThrow(() -> new CommunicationException(404, "Communication message not found"));
        if (!m.recipient.getId().equals(actor.getId()) || actor.getRole() == Role.ADMIN || actor.getRole() == Role.SUPER_ADMIN) throw new AccessDeniedException("You do not have permission to access this information.");
        var events = statusEvents.findByMessageIdOrderByOccurredAtAscIdAsc(id).stream().map(e -> new StatusEventView(e.id,e.previousStatus,e.newStatus,e.provider,e.providerMessageId,e.attemptNumber,e.safeReason,e.occurredAt)).toList();
        return new MessageDetail(view(m), events);
    }

    public PreferenceView preferences(Long userId, PreferenceRequest input) {
        identities.requireAdmin(); User user = users.findById(userId).orElseThrow(() -> new CommunicationException(404, "User not found"));
        CommunicationPreference pref = preferences.findByUserId(userId).orElseGet(() -> { CommunicationPreference p = new CommunicationPreference(); p.user = user; return p; });
        pref.emailEnabled = input.emailEnabled(); pref.smsEnabled = input.smsEnabled(); pref.whatsappEnabled = input.whatsappEnabled(); pref.inAppEnabled = input.inAppEnabled();
        pref.otpSmsEnabled = bool(input.otpSmsEnabled(), pref.otpSmsEnabled); pref.otpWhatsappEnabled = bool(input.otpWhatsappEnabled(), pref.otpWhatsappEnabled);
        pref.serviceNotificationsEnabled = bool(input.serviceNotificationsEnabled(), pref.serviceNotificationsEnabled);
        pref.billingNotificationsEnabled = bool(input.billingNotificationsEnabled(), pref.billingNotificationsEnabled);
        pref.appointmentNotificationsEnabled = bool(input.appointmentNotificationsEnabled(), pref.appointmentNotificationsEnabled);
        pref.jobNotificationsEnabled = bool(input.jobNotificationsEnabled(), pref.jobNotificationsEnabled);
        pref.visitNotificationsEnabled = bool(input.visitNotificationsEnabled(), pref.visitNotificationsEnabled);
        pref.systemNotificationsEnabled = bool(input.systemNotificationsEnabled(), pref.systemNotificationsEnabled);
        pref.criticalAlertsEnabled = bool(input.criticalAlertsEnabled(), pref.criticalAlertsEnabled);
        pref.reportNotificationsEnabled = bool(input.reportNotificationsEnabled(), pref.reportNotificationsEnabled);
        return view(preferences.saveAndFlush(pref));
    }

    @Transactional(readOnly = true) public PreferenceView preferences(Long userId) {
        identities.requireAdmin(); users.findById(userId).orElseThrow(() -> new CommunicationException(404, "User not found"));
        return preferences.findByUserId(userId).map(this::view).orElse(new PreferenceView(userId, true, true, true, true, true, false, true, true, true, true, true, true, true, true, false, false, false, null, users.findById(userId).map(u -> u.getPhone()!=null&&!u.getPhone().isBlank()).orElse(false)));
    }
    @Transactional(readOnly=true) public PreferenceView ownPreferences(){
        User u=identities.actor();
        if(u.getRole()!=Role.CUSTOMER) throw new AccessDeniedException("You do not have permission to access this information.");
        identities.requireActiveCustomerUser(u);
        return preferences.findByUserId(u.getId()).map(this::view).orElse(new PreferenceView(u.getId(), true, true, true, true, true, false, true, true, true, true, true, true, true, true, false, false, false, null, u.isPhoneVerified()));
    }
    public PreferenceView ownPreferences(CustomerPreferenceRequest input){ User u=identities.actor(); if(u.getRole()!=Role.CUSTOMER) throw new AccessDeniedException("You do not have permission to access this information."); identities.requireActiveCustomerUser(u); if(input.financePreferredMobileChannel()!=null&&!input.financePreferredMobileChannel().isBlank() && (!u.isPhoneVerified() || u.getPhone()==null||u.getPhone().isBlank())) throw new CommunicationException(400,"A verified mobile contact is required for Finance & Payments preference."); CommunicationPreference p=preferences.findByUserId(u.getId()).orElseGet(()->{CommunicationPreference n=new CommunicationPreference();n.user=u;return n;}); boolean oldWa=p.promotionalWhatsappEnabled, oldSms=p.promotionalSmsEnabled, oldEmail=p.promotionalEmailEnabled; p.promotionalWhatsappEnabled=input.promotionalWhatsappEnabled();p.promotionalSmsEnabled=input.promotionalSmsEnabled();p.promotionalEmailEnabled=input.promotionalEmailEnabled();p.financePreferredMobileChannel=input.financePreferredMobileChannel(); PreferenceView result=view(preferences.saveAndFlush(p)); recordConsent(u, CommunicationChannel.WHATSAPP, oldWa, p.promotionalWhatsappEnabled); recordConsent(u, CommunicationChannel.SMS, oldSms, p.promotionalSmsEnabled); recordConsent(u, CommunicationChannel.EMAIL, oldEmail, p.promotionalEmailEnabled); return result; }
    @Transactional(readOnly=true) public List<ConsentEventView> consentHistory(Long userId) { identities.requireAdmin(); users.findById(userId).orElseThrow(() -> new CommunicationException(404, "User not found")); return consentEvents.findByUserIdOrderByRecordedAtDescIdDesc(userId).stream().map(e -> new ConsentEventView(e.id,e.channel,e.purpose,e.previousState,e.newState,e.source,e.consentVersion,e.recordedAt)).toList(); }

    private ProviderResult send(CommunicationMessage m) {
        ProviderRequest request = new ProviderRequest(recipient(m.recipient, m.channel), m.fromAddress, m.fromName, m.replyTo,
                m.subject, m.htmlBody, m.body, String.valueOf(m.id), m.event.eventType, m.templateKey, m.event.idempotencyKey + ":" + m.channel);
        return switch (m.channel) {
            case EMAIL -> email.send(request);
            case SMS -> sms.send(request);
            case WHATSAPP -> whatsapp.send(request);
            case IN_APP -> { notifications.createSystem(m.recipient.getId(), m.subject == null ? m.event.eventType : m.subject, m.body); yield ProviderResult.ok("IN_APP"); }
        };
    }
    private boolean allowed(User user, CommunicationChannel channel, String eventType) {
        CommunicationPreference p = preferences.findByUserId(user.getId()).orElse(null);
        if (p == null) return true;
        boolean channelAllowed = switch (channel) { case EMAIL -> p.emailEnabled; case SMS -> p.smsEnabled; case WHATSAPP -> p.whatsappEnabled; case IN_APP -> p.inAppEnabled; };
        return channelAllowed && categoryAllowed(p, channel, eventType);
    }
    private static boolean categoryAllowed(CommunicationPreference p, CommunicationChannel channel, String eventType) {
        String e = eventType == null ? "" : eventType;
        if (e.contains("PROMO") || e.contains("OFFER")) return switch (channel) { case EMAIL -> p.promotionalEmailEnabled; case SMS -> p.promotionalSmsEnabled; case WHATSAPP -> p.promotionalWhatsappEnabled; case IN_APP -> p.inAppEnabled; };
        if (e.contains("OTP")) return channel == CommunicationChannel.SMS ? p.otpSmsEnabled : channel != CommunicationChannel.WHATSAPP || p.otpWhatsappEnabled;
        if (e.contains("PAYMENT") || e.contains("INVOICE") || e.contains("BILLING")) return p.billingNotificationsEnabled;
        if (e.contains("APPOINTMENT")) return p.appointmentNotificationsEnabled;
        if (e.contains("VISIT")) return p.visitNotificationsEnabled;
        if (e.contains("TECHNICIAN") || e.contains("JOB") || e.contains("ASSIGNMENT")) return p.jobNotificationsEnabled;
        if (e.contains("REPORT")) return p.reportNotificationsEnabled;
        if (e.contains("CRITICAL") || e.contains("ALERT")) return p.criticalAlertsEnabled;
        if (e.contains("SYSTEM")) return p.systemNotificationsEnabled;
        return p.serviceNotificationsEnabled;
    }
    private static String recipient(User user, CommunicationChannel channel) { return channel == CommunicationChannel.EMAIL ? user.getEmail() : user.getPhone(); }
    static String masked(User user, CommunicationChannel channel) {
        String value = recipient(user, channel);
        if (value == null || value.isBlank()) return "unavailable";
        if (channel == CommunicationChannel.EMAIL) {
            int at = value.indexOf('@'); if (at <= 1) return "***" + (at >= 0 ? value.substring(at) : "");
            return value.charAt(0) + "***" + value.substring(at);
        }
        String digits = value.replaceAll("\\D", ""); if (digits.length() <= 4) return "****";
        return "+" + digits.substring(0, Math.min(2, digits.length() - 4)) + "******" + digits.substring(digits.length() - 4);
    }
    private static String render(String text, Map<String,String> variables) {
        String out = text == null ? "" : text;
        for (var e : Optional.ofNullable(variables).orElse(Map.of()).entrySet()) out = out.replace("{{" + e.getKey() + "}}", e.getValue() == null ? "" : e.getValue());
        return out;
    }
    private static Map<String,String> withEvent(Map<String,String> input, String eventType) { Map<String,String> map = new HashMap<>(Optional.ofNullable(input).orElse(Map.of())); map.putIfAbsent("eventType", eventType); return map; }
    private static String value(Map<String,String> input, String key, String fallback) { String v = input.get(key); return v == null || v.isBlank() ? fallback : v.trim(); }
    private static String html(String body) {
        String text = body == null ? "" : body;
        if (text.contains("<html") || text.contains("<p") || text.contains("<br")) return text;
        String content = escape(text).replace("\n", "<br>");
        return "<!doctype html><html><body style=\"margin:0;background:#f4f7fb;font-family:Arial,Helvetica,sans-serif;color:#172033;\">"
                + "<div style=\"display:none;max-height:0;overflow:hidden;opacity:0;\">Valor notification</div>"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f4f7fb;padding:32px 16px;\"><tr><td align=\"center\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:600px;background:#ffffff;border:1px solid #e4eaf2;border-radius:16px;overflow:hidden;\">"
                + "<tr><td style=\"padding:24px 28px;background:#102a43;color:#ffffff;font-size:22px;font-weight:700;letter-spacing:.2px;\">Valor</td></tr>"
                + "<tr><td style=\"padding:32px 28px;font-size:15px;line-height:1.7;\">" + content + "</td></tr>"
                + "<tr><td style=\"padding:18px 28px;border-top:1px solid #e4eaf2;color:#667085;font-size:12px;line-height:1.5;\">This is an automated message from Valor. Please do not reply unless the message provides a reply address.</td></tr>"
                + "</table></td></tr></table></body></html>";
    }
    private static String textFallback(String body) { return (body == null ? "" : body).replaceAll("<[^>]+>", "").replace("&nbsp;", " ").trim(); }
    private static String escape(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }
    private static String payload(Map<String,String> variables) { return Optional.ofNullable(variables).orElse(Map.of()).toString(); }
    private static String fallbackSubject(String eventType) {
        return switch (eventType == null ? "" : eventType) {
            case "DAILY_SERVICE_REMINDER_REPORT" -> "Valor daily pending service report";
            case "CUSTOMER_WELCOME" -> "Welcome to Valor";
            case "REFUND_RESULT" -> "Refund status update";
            default -> eventType == null ? "Valor notification" : eventType;
        };
    }
    private static String fallbackBody(String eventType) {
        return switch (eventType == null ? "" : eventType) {
            case "DAILY_SERVICE_REMINDER_REPORT" -> "Daily service report for {{reportDate}} ({{timezone}}).\nPending: {{totalPending}}\nToday: {{todayScheduled}}\nOverdue: {{overdue}}\nUnassigned: {{unassigned}}\nPending acceptance: {{pendingAcceptance}}\nIn progress: {{inProgress}}\nUpcoming AMC: {{upcomingAmc}}\nCustomer approvals: {{customerApprovals}}";
            case "CUSTOMER_WELCOME" -> "Hello {{name}},\n\nYour Valor account has been created. You can sign in using your existing credentials.\n\nThis email does not contain a password or authentication secret.";
            case "REFUND_RESULT" -> "Hello {{name}},\n\nRefund {{refundId}} is now {{status}} for {{amount}} {{currency}}. The status reflects verified backend records.";
            default -> "{{eventType}}";
        };
    }
    private static String safeFailure(String reason) { return reason == null ? "Provider failed" : Pattern.compile("(?i)(key|secret|token|password)=\\S+").matcher(reason).replaceAll("$1=***"); }
    private static boolean bool(Boolean value, boolean fallback) { return value == null ? fallback : value; }
    private MessageView view(CommunicationMessage m) { return new MessageView(m.id, m.event.id, m.event.eventType, m.recipient.getId(), m.recipientMasked, m.recipientType, m.channel, m.businessCategory, m.direction, m.locale, m.status, m.provider, m.providerMessageId, m.templateKey, m.subject, m.sensitiveRedacted ? redacted(m.event.eventType) : m.body, m.sensitiveRedacted, m.serviceRequestId, m.serviceVisitId, m.invoiceId, m.paymentId, m.amcContractId, m.liftId, m.buildingId, m.retryCount, m.maxRetryCount, m.nextRetryAt, m.failureReason, m.sentAt, m.deliveredAt, m.failedAt, m.createdAt, m.updatedAt); }
    private static String redacted(String eventType) { return eventType != null && eventType.toUpperCase(Locale.ROOT).contains("OTP") ? "Verification code sent" : "Sensitive account-security message"; }
    private static CommunicationRecipientType recipientType(Role role) { return role == Role.CUSTOMER ? CommunicationRecipientType.CUSTOMER : role == Role.TECHNICIAN ? CommunicationRecipientType.TECHNICIAN : CommunicationRecipientType.ADMIN; }
    private static CommunicationCategory category(String eventType) {
        String e = eventType == null ? "" : eventType.toUpperCase(Locale.ROOT);
        if (e.contains("AMC")) return CommunicationCategory.AMC_RENEWALS;
        if (e.contains("PAYMENT") || e.contains("INVOICE") || e.contains("REFUND") || e.contains("BILLING")) return CommunicationCategory.FINANCE_PAYMENTS;
        if (e.contains("ACCOUNT") || e.contains("OTP") || e.contains("PASSWORD") || e.contains("REGISTRATION")) return CommunicationCategory.ACCOUNT_SECURITY;
        if (e.contains("ADMIN") || e.contains("REPORT")) return CommunicationCategory.CUSTOMER_SUPPORT;
        if (e.contains("PROMO") || e.contains("OFFER")) return CommunicationCategory.PROMOTIONS_OFFERS;
        return CommunicationCategory.SERVICE_MAINTENANCE;
    }
    private void recordStatus(CommunicationMessage m, CommunicationStatus previous, CommunicationStatus next, String provider, String providerId, int attempt, String reason) { CommunicationStatusEvent e = new CommunicationStatusEvent(); e.message=m; e.previousStatus=previous; e.newStatus=next; e.provider=provider; e.providerMessageId=providerId; e.attemptNumber=attempt; e.safeReason=safeFailure(reason); statusEvents.save(e); }
    private void recordConsent(User user, CommunicationChannel channel, boolean previous, boolean current) { if (previous == current) return; CommunicationConsentEvent e = new CommunicationConsentEvent(); e.user=user; e.channel=channel; e.purpose="PROMOTIONS_OFFERS"; e.previousState=previous; e.newState=current; e.source="CUSTOMER_SETTINGS"; e.consentVersion="v1"; consentEvents.save(e); }
    private PreferenceView view(CommunicationPreference p) { return new PreferenceView(p.user.getId(), p.emailEnabled, p.smsEnabled, p.whatsappEnabled, p.inAppEnabled, p.otpSmsEnabled, p.otpWhatsappEnabled, p.serviceNotificationsEnabled, p.billingNotificationsEnabled, p.appointmentNotificationsEnabled, p.jobNotificationsEnabled, p.visitNotificationsEnabled, p.systemNotificationsEnabled, p.criticalAlertsEnabled, p.reportNotificationsEnabled, p.promotionalWhatsappEnabled, p.promotionalSmsEnabled, p.promotionalEmailEnabled, p.financePreferredMobileChannel, p.user.isPhoneVerified()); }
}

class CommunicationException extends RuntimeException { final int status; CommunicationException(int status, String message) { super(message); this.status = status; } }
