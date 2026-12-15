package com.valor.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.valor.auth.Role;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

@Service
class NotificationPushTask {
    private static final Logger log = LoggerFactory.getLogger(NotificationPushTask.class);
    private static final Pattern REQUEST_ID = Pattern.compile("request\\s*#(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERIFICATION_CODE = Pattern.compile("otp|service code|verification code", Pattern.CASE_INSENSITIVE);
    private final NotificationRepository notifications;
    private final NotificationPushDevices devices;
    private final Clock clock;
    private final RestClient expo;

    NotificationPushTask(NotificationRepository notifications, NotificationPushDevices devices, Clock clock) {
        this.notifications = notifications;
        this.devices = devices;
        this.clock = clock;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(4));
        factory.setReadTimeout(Duration.ofSeconds(8));
        expo = RestClient.builder().requestFactory(factory)
                .messageConverters(converters -> converters.add(0, new MappingJackson2HttpMessageConverter()))
                .defaultHeader("Accept", "application/json").build();
    }

    @Scheduled(fixedDelayString = "${valor.notifications.push.delay-ms:30000}", initialDelayString = "${valor.notifications.push.initial-delay-ms:30000}")
    @Transactional
    public void dispatch() {
        List<Notification> due = notifications.dueForPush(LocalDateTime.now(clock), PageRequest.of(0, 20));
        for (Notification notification : due) {
            try {
                send(notification);
                notification.setPushProcessedAt(LocalDateTime.now(clock));
                notifications.save(notification);
            } catch (Exception error) {
                log.warn("Push delivery for notification {} will retry; reasonType={}", notification.getId(), error.getClass().getSimpleName());
            }
        }
    }

    private void send(Notification notification) {
        var targets = devices.findByRecipientId(notification.getRecipient().getId());
        if (targets.isEmpty()) return;
        boolean failed = false;
        String title = notification.getTitle();
        boolean code = VERIFICATION_CODE.matcher(title + " " + notification.getMessage()).find();
        String body = code ? "Open Valor to view your verification code." : notification.getMessage();
        var matcher = REQUEST_ID.matcher(notification.getMessage());
        long requestId = matcher.find() ? Long.parseLong(matcher.group(1)) : 0L;
        String route = code ? "Notifications" : requestId > 0
                ? notification.getRecipient().getRole() == Role.TECHNICIAN ? "Job" : "RequestDetails"
                : title.toLowerCase(java.util.Locale.ROOT).contains("building") ? "Buildings"
                : title.toLowerCase(java.util.Locale.ROOT).contains("lift registered") ? "Lifts" : "Notifications";
        long unread = notifications.unreadCount(notification.getRecipient().getId(), LocalDateTime.now(clock));
        for (NotificationPushDevice device : targets) {
            try {
                JsonNode result = expo.post().uri("https://exp.host/--/api/v2/push/send").body(Map.of(
                        "to", device.getExpoToken(),
                        "title", code ? "Valor verification code" : title,
                        "body", body,
                        "sound", "default",
                        "priority", "high",
                        "channelId", "valor-updates",
                        "badge", Math.min(999, unread),
                        "data", Map.of("notificationId", notification.getId(), "route", route, "requestId", requestId)
                )).retrieve().body(JsonNode.class);
                JsonNode ticket = result == null ? null : result.path("data");
                if (ticket == null || !"ok".equals(ticket.path("status").asText())) {
                    if (ticket != null && "DeviceNotRegistered".equals(ticket.path("details").path("error").asText())) {
                        devices.delete(device);
                    } else {
                        failed = true;
                        log.warn("Expo rejected push for notification {}", notification.getId());
                    }
                }
            } catch (Exception error) {
                failed = true;
                log.warn("Expo push request for notification {} failed; reasonType={}", notification.getId(), error.getClass().getSimpleName());
            }
        }
        if (failed) throw new IllegalStateException("Push delivery will retry");
    }
}
