package com.valor.communication;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.*;

final class CommunicationDtos {
    private CommunicationDtos() {}
    record SendRequest(@NotBlank @Size(max=80) String eventType, @NotNull @Positive Long recipientUserId,
            @NotEmpty Set<CommunicationChannel> channels, @Size(max=120) String templateKey,
            Map<String,String> variables, @NotBlank @Size(max=160) String idempotencyKey) {
        @JsonAnySetter public void rejectUnknown(String k, JsonNode v) { throw new IllegalArgumentException("Unsupported communication field"); }
    }
    record PreferenceRequest(boolean emailEnabled, boolean smsEnabled, boolean whatsappEnabled, boolean inAppEnabled,
            Boolean otpSmsEnabled, Boolean otpWhatsappEnabled, Boolean serviceNotificationsEnabled,
            Boolean billingNotificationsEnabled, Boolean appointmentNotificationsEnabled, Boolean jobNotificationsEnabled,
            Boolean visitNotificationsEnabled, Boolean systemNotificationsEnabled, Boolean criticalAlertsEnabled,
            Boolean reportNotificationsEnabled) {}
    record PreferenceView(Long userId, boolean emailEnabled, boolean smsEnabled, boolean whatsappEnabled, boolean inAppEnabled,
            boolean otpSmsEnabled, boolean otpWhatsappEnabled, boolean serviceNotificationsEnabled,
            boolean billingNotificationsEnabled, boolean appointmentNotificationsEnabled, boolean jobNotificationsEnabled,
            boolean visitNotificationsEnabled, boolean systemNotificationsEnabled, boolean criticalAlertsEnabled,
            boolean reportNotificationsEnabled, boolean promotionalWhatsappEnabled, boolean promotionalSmsEnabled,
            boolean promotionalEmailEnabled, String financePreferredMobileChannel, boolean mobileContactPresent) {}
    record CustomerPreferenceRequest(boolean promotionalWhatsappEnabled, boolean promotionalSmsEnabled, boolean promotionalEmailEnabled, String financePreferredMobileChannel) {}
    record MessageView(Long id, Long eventId, String eventType, Long recipientUserId, String recipientMasked,
            CommunicationRecipientType recipientType, CommunicationChannel channel, CommunicationCategory businessCategory,
            CommunicationDirection direction, String locale, CommunicationStatus status, String provider, String providerMessageId,
            String templateKey, String subject, String body, boolean sensitiveRedacted,
            Long serviceRequestId, Long serviceVisitId, Long invoiceId, Long paymentId, Long amcContractId, Long liftId, Long buildingId,
            int retryCount, int maxRetryCount, LocalDateTime nextRetryAt,
            String failureReason, LocalDateTime sentAt, LocalDateTime deliveredAt, LocalDateTime failedAt,
            LocalDateTime createdAt, LocalDateTime updatedAt) {}
    record StatusEventView(Long id, CommunicationStatus previousStatus, CommunicationStatus newStatus, String provider,
            String providerMessageId, int attemptNumber, String safeReason, LocalDateTime occurredAt) {}
    record PageView(List<MessageView> items, int page, int size, long totalElements, int totalPages) {}
    record MessageDetail(MessageView message, List<StatusEventView> statusHistory) {}
    record ConsentEventView(Long id, CommunicationChannel channel, String purpose, Boolean previousState,
            boolean newState, String source, String consentVersion, LocalDateTime recordedAt) {}
}
