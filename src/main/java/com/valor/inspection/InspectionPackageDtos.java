package com.valor.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;

public final class InspectionPackageDtos {
    private InspectionPackageDtos() {}

    record Section(JsonNode value) {}

    record Draft(@NotNull @Valid Section inspection, @NotNull @Valid Section additionalWork,
                 @NotNull @Valid Section additionalTeam, @Positive long expectedLockVersion) {}

    record Submit(@NotNull @Size(min = 16, max = 120) String idempotencyKey, @Positive long expectedLockVersion) {}
    public record Correction(@jakarta.validation.constraints.NotBlank @Size(max = 1000) String reason) {}
    public record CorrectionView(Long id, Long packageId, int packageVersion, String reason, Long requestedByUserId, String status, LocalDateTime createdAt) {}
    public record TechnicianCorrectionView(Long id, String reason, Long submittedPackageId, int submittedPackageVersion,
            String status, Long requestedByUserId, LocalDateTime createdAt, boolean correctionVersionCreated,
            Long currentPackageId, Integer currentPackageVersion) {}
    public record Difference(String section, String path, String kind, JsonNode before, JsonNode after) {}

    public record View(Long id, Long serviceRequestId, Long technicianProfileId, InspectionPackageState state,
                int versionNumber, long lockVersion, JsonNode inspection, JsonNode additionalWork,
                JsonNode additionalTeam, LocalDateTime submittedAt, LocalDateTime updatedAt, java.util.List<com.valor.workflow.WorkflowDtos.AttachmentView> attachments) {}

    record SubmitResult(View packageView, boolean alreadySubmitted) {}
}
