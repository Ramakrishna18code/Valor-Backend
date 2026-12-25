package com.valor.workflow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valor.auth.AssetIdentityAccess;
import com.valor.auth.AuditService;
import com.valor.auth.TechnicianProfile;
import com.valor.auth.WorkflowIdentityAccess;
import com.valor.pricing.PricingCatalogue;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InspectionPackageService {
    private final InspectionPackageRepository packages;
    private final RequestRepository requests;
    private final AssignmentRepository assignments;
    private final WorkflowIdentityAccess profiles;
    private final AssetIdentityAccess identities;
    private final ArrivalOtpService arrivalOtps;
    private final ObjectMapper mapper;
    private final AuditService audit;
    private final PricingCatalogue catalogue;
    private final InspectionCorrectionRepository corrections;
    private final com.valor.workflow.ServiceRequestAttachmentRepository attachmentRepository;

    InspectionPackageService(InspectionPackageRepository packages, RequestRepository requests, AssignmentRepository assignments,
            WorkflowIdentityAccess profiles, AssetIdentityAccess identities, ArrivalOtpService arrivalOtps,
            ObjectMapper mapper, AuditService audit, PricingCatalogue catalogue, InspectionCorrectionRepository corrections,
            com.valor.workflow.ServiceRequestAttachmentRepository attachmentRepository) {
        this.packages = packages; this.requests = requests; this.assignments = assignments; this.profiles = profiles;
        this.identities = identities; this.arrivalOtps = arrivalOtps; this.mapper = mapper; this.audit = audit; this.catalogue = catalogue;
        this.corrections = corrections;
        this.attachmentRepository = attachmentRepository;
    }

    @Transactional
    InspectionPackageDtos.View draft(Long requestId, InspectionPackageDtos.Draft input) {
        TechnicianProfile technician = profiles.technician(identities.actor());
        arrivalOtps.requireVerified(requestId);
        ServiceRequest request = requests.lockById(requestId).orElseThrow(() -> new WorkflowException(404, "Service request not found"));
        requireAssignment(requestId, technician);
        InspectionPackage row = packages.lockActiveByRequestId(requestId).orElseGet(() -> newPackage(request, technician));
        if (!row.technician.getId().equals(technician.getId())) throw new org.springframework.security.access.AccessDeniedException("You do not have permission to access this information.");
        if (row.state != InspectionPackageState.DRAFT) throw new WorkflowException(409, "Submitted inspection package is read-only");
        if (row.lockVersion != input.expectedLockVersion()) throw new WorkflowException(409, "Inspection draft has changed; reload before saving");
        row.inspectionJson = json(input.inspection().value());
        row.additionalWorkJson = json(input.additionalWork().value());
        row.additionalTeamJson = json(input.additionalTeam().value());
        validateSections(input);
        validateCatalogueReferences(input.additionalWork().value());
        return view(packages.saveAndFlush(row));
    }

    @Transactional
    InspectionPackageDtos.SubmitResult submit(Long requestId, InspectionPackageDtos.Submit input) {
        TechnicianProfile technician = profiles.technician(identities.actor());
        arrivalOtps.requireVerified(requestId);
        ServiceRequest request = requests.lockById(requestId).orElseThrow(() -> new WorkflowException(404, "Service request not found"));
        requireAssignment(requestId, technician);
        InspectionPackage row = packages.lockActiveByRequestId(requestId).orElseThrow(() -> new WorkflowException(409, "Save the inspection draft before submitting"));
        if (!row.technician.getId().equals(technician.getId())) throw new org.springframework.security.access.AccessDeniedException("You do not have permission to access this information.");
        if (row.state == InspectionPackageState.SUBMITTED) {
            if (!input.idempotencyKey().equals(row.submissionKey)) throw new WorkflowException(409, "Inspection package was already submitted");
            return new InspectionPackageDtos.SubmitResult(view(row), true);
        }
        if (row.lockVersion != input.expectedLockVersion()) throw new WorkflowException(409, "Inspection draft has changed; reload before submitting");
        if (isEmpty(row.inspectionJson) || isEmpty(row.additionalWorkJson) || isEmpty(row.additionalTeamJson)) throw new WorkflowException(400, "All inspection sections are required");
        row.state = InspectionPackageState.SUBMITTED; row.submittedAt = LocalDateTime.now(); row.submissionKey = input.idempotencyKey();
        InspectionPackage saved = packages.saveAndFlush(row);
        audit.record("INSPECTION_PACKAGE_SUBMIT", "INSPECTION_PACKAGE", saved.id, "Technician submitted inspection package version " + saved.versionNumber);
        return new InspectionPackageDtos.SubmitResult(view(saved), false);
    }

    @Transactional
    InspectionPackageDtos.View technicianView(Long requestId) {
        TechnicianProfile technician = profiles.technician(identities.actor());
        requireAssignment(requestId, technician);
        InspectionPackage row = packages.findFirstByRequestIdAndActiveTrue(requestId).orElseGet(() -> {
            ServiceRequest request = requests.findById(requestId)
                    .orElseThrow(() -> new WorkflowException(404, "Service request not found"));
            return packages.save(newPackage(request, technician));
        });
        return view(row);
    }

    @Transactional(readOnly = true)
    public InspectionPackageDtos.View adminView(Long requestId) {
        identities.requireAdmin();
        return view(packages.findFirstByRequestIdAndActiveTrue(requestId).orElseThrow(() -> new WorkflowException(404, "Inspection package not found")));
    }

    @Transactional(readOnly = true)
    public InspectionPackageDtos.TechnicianCorrectionView technicianCorrection(Long requestId) {
        TechnicianProfile technician = profiles.technician(identities.actor());
        requireAssignment(requestId, technician);
        var requestsForJob = corrections.findByPackageVersionRequestIdOrderByCreatedAtDesc(requestId);
        var correction = requestsForJob.stream().filter(c -> "OPEN".equals(c.status)).findFirst()
                .orElseGet(() -> requestsForJob.isEmpty() ? null : requestsForJob.get(0));
        if (correction == null) return null;
        var current = packages.findFirstByRequestIdAndActiveTrue(requestId).orElse(null);
        boolean created = current != null && current.versionNumber > correction.packageVersion.versionNumber;
        return new InspectionPackageDtos.TechnicianCorrectionView(correction.id, correction.reason,
                correction.packageVersion.id, correction.packageVersion.versionNumber, correction.status,
                correction.requestedBy.getId(), correction.createdAt, created,
                current == null ? null : current.id, current == null ? null : current.versionNumber);
    }

    @Transactional(readOnly = true)
    public java.util.Map<String,Object> adminHistory(Long requestId) {
        identities.requireAdmin();
        var versions = packages.findByRequestIdOrderByVersionNumberDesc(requestId).stream().map(this::view).toList();
        var requests = corrections.findByPackageVersionRequestIdOrderByCreatedAtDesc(requestId).stream().map(c -> new InspectionPackageDtos.CorrectionView(c.id, c.packageVersion.id, c.packageVersion.versionNumber, c.reason, c.requestedBy.getId(), c.status, c.createdAt)).toList();
        var active = packages.findFirstByRequestIdAndActiveTrue(requestId).map(this::view).orElse(null);
        return java.util.Map.of("active", active, "versions", versions, "corrections", requests);
    }

    @Transactional(readOnly = true)
    public java.util.List<InspectionPackageDtos.Difference> compare(Long requestId, Long beforeId, Long afterId) {
        identities.requireAdmin();
        InspectionPackage before = packages.findById(beforeId).orElseThrow(() -> new WorkflowException(404, "Inspection package version not found"));
        InspectionPackage after = packages.findById(afterId).orElseThrow(() -> new WorkflowException(404, "Inspection package version not found"));
        if (!before.request.getId().equals(requestId) || !after.request.getId().equals(requestId)) throw new WorkflowException(404, "Inspection package version not found");
        try { var result = new java.util.ArrayList<InspectionPackageDtos.Difference>(); diff("inspection", "", mapper.readTree(before.inspectionJson), mapper.readTree(after.inspectionJson), result); diff("additionalWork", "", mapper.readTree(before.additionalWorkJson), mapper.readTree(after.additionalWorkJson), result); diff("additionalTeam", "", mapper.readTree(before.additionalTeamJson), mapper.readTree(after.additionalTeamJson), result); return result; }
        catch (JsonProcessingException e) { throw new WorkflowException(500, "Stored inspection package is invalid"); }
    }
    private void diff(String section, String path, JsonNode before, JsonNode after, java.util.List<InspectionPackageDtos.Difference> out) {
        if (java.util.Objects.equals(before, after)) return;
        if (before != null && before.isObject() && after != null && after.isObject()) { java.util.Set<String> keys = new java.util.TreeSet<>(); before.fieldNames().forEachRemaining(keys::add); after.fieldNames().forEachRemaining(keys::add); for (String key : keys) diff(section, path.isEmpty()?key:path+"."+key, before.get(key), after.get(key), out); return; }
        String kind = before == null || before.isMissingNode() ? "ADDED" : after == null || after.isMissingNode() ? "REMOVED" : "MODIFIED";
        out.add(new InspectionPackageDtos.Difference(section, path, kind, before, after));
    }

    @Transactional
    public InspectionPackageDtos.View requestCorrection(Long requestId, InspectionPackageDtos.Correction input) {
        identities.requireAdmin();
        InspectionPackage current = packages.lockActiveByRequestId(requestId).orElseThrow(() -> new WorkflowException(404, "Inspection package not found"));
        if (current.state != InspectionPackageState.SUBMITTED) throw new WorkflowException(409, "Only submitted packages can be corrected");
        if (corrections.existsByPackageVersionIdAndStatus(current.id, "OPEN")) throw new WorkflowException(409, "A correction request is already open");
        InspectionCorrectionRequest row = new InspectionCorrectionRequest(); row.packageVersion = current; row.requestedBy = identities.actor(); row.reason = input.reason().trim(); corrections.saveAndFlush(row);
        audit.record("INSPECTION_CORRECTION_REQUESTED", "INSPECTION_PACKAGE", current.id, row.reason);
        return view(current);
    }

    @Transactional
    public InspectionPackageDtos.View createCorrectionVersion(Long requestId) {
        TechnicianProfile technician = profiles.technician(identities.actor()); arrivalOtps.requireVerified(requestId); requireAssignment(requestId, technician);
        InspectionPackage previous = packages.lockActiveByRequestId(requestId).orElseThrow(() -> new WorkflowException(404, "Inspection package not found"));
        if (previous.state != InspectionPackageState.SUBMITTED || !corrections.existsByPackageVersionIdAndStatus(previous.id, "OPEN")) throw new WorkflowException(409, "No open correction request exists");
        previous.active = false;
        InspectionPackage next = newPackage(previous.request, technician); next.versionNumber = previous.versionNumber + 1; next.previousPackage = previous; next.inspectionJson = previous.inspectionJson; next.additionalWorkJson = previous.additionalWorkJson; next.additionalTeamJson = previous.additionalTeamJson;
        corrections.findAll().stream().filter(c -> c.packageVersion.id.equals(previous.id) && "OPEN".equals(c.status)).forEach(c -> c.status = "FULFILLED");
        InspectionPackage saved = packages.saveAndFlush(next);
        audit.record("INSPECTION_CORRECTION_VERSION_CREATED", "INSPECTION_PACKAGE", saved.id, "Based on version " + previous.versionNumber);
        return view(saved);
    }

    @Transactional
    public com.valor.workflow.WorkflowDtos.AttachmentView associateAttachment(Long requestId, Long attachmentId) {
        TechnicianProfile technician = profiles.technician(identities.actor()); arrivalOtps.requireVerified(requestId); requireAssignment(requestId, technician);
        InspectionPackage active = packages.lockActiveByRequestId(requestId).orElseThrow(() -> new WorkflowException(404, "Inspection package not found"));
        if (active.state != InspectionPackageState.DRAFT) throw new WorkflowException(409, "Submitted inspection packages are immutable");
        ServiceRequestAttachment attachment = attachmentRepository.findById(attachmentId).orElseThrow(() -> new WorkflowException(404, "Attachment not found"));
        if (!attachment.getRequest().getId().equals(requestId) || !attachment.getUploadedBy().getId().equals(identities.actor().getId())) throw new org.springframework.security.access.AccessDeniedException("You do not have permission to access this attachment.");
        attachment.setInspectionPackage(active); return attachmentView(attachmentRepository.saveAndFlush(attachment));
    }

    private InspectionPackage newPackage(ServiceRequest request, TechnicianProfile technician) {
        InspectionPackage row = new InspectionPackage(); row.request = request; row.technician = technician; return row;
    }
    private void requireAssignment(Long requestId, TechnicianProfile technician) {
        if (assignments.active(requestId).filter(a -> a.getTechnician().getId().equals(technician.getId())).isEmpty())
            throw new org.springframework.security.access.AccessDeniedException("You do not have permission to access this information.");
    }
    private void validateSections(InspectionPackageDtos.Draft input) {
        if (!input.inspection().value().isObject() || !input.additionalWork().value().isObject() || !input.additionalTeam().value().isObject())
            throw new WorkflowException(400, "Inspection sections must be JSON objects");
    }
    private void validateCatalogueReferences(JsonNode work) {
        JsonNode items = work.isArray() ? work : work.path("items");
        if (!items.isArray()) return;
        for (JsonNode node : items) {
            String code = firstText(node, "pricingCode", "serviceItemCode", "itemCode", "catalogueCode");
            if (code == null) continue;
            PricingCatalogue.Item item = catalogue.findByCode(code).orElseThrow(() -> new WorkflowException(400, "Unknown inspection catalogue item: " + code));
            if (!catalogue.approvedForFinancialUse(item) || !"PER_JOB".equals(item.billingUnit())) throw new WorkflowException(400, "Inspection catalogue item is not active for service work: " + code);
        }
    }
    private String firstText(JsonNode node, String... names) { for (String name : names) { JsonNode value=node.get(name); if (value != null && value.isTextual() && !value.asText().isBlank()) return value.asText().trim(); } return null; }
    private String json(JsonNode value) { try { return mapper.writeValueAsString(value); } catch (JsonProcessingException e) { throw new WorkflowException(400, "Invalid inspection section"); } }
    private boolean isEmpty(String value) { return value == null || value.isBlank() || "{}".equals(value); }
    private InspectionPackageDtos.View view(InspectionPackage row) { try {
        var attachments = attachmentRepository.findByInspectionPackageIdOrderByCreatedAtAscIdAsc(row.id).stream().map(this::attachmentView).toList();
        return new InspectionPackageDtos.View(row.id, row.request.getId(), row.technician.getId(), row.state, row.versionNumber, row.lockVersion,
                mapper.readTree(row.inspectionJson), mapper.readTree(row.additionalWorkJson), mapper.readTree(row.additionalTeamJson), row.submittedAt, row.updatedAt, attachments);
    } catch (JsonProcessingException e) { throw new IllegalStateException("Stored inspection package is invalid", e); } }
    private com.valor.workflow.WorkflowDtos.AttachmentView attachmentView(ServiceRequestAttachment row) { return new com.valor.workflow.WorkflowDtos.AttachmentView(row.getId(), row.getRequest().getId(), row.getOriginalFilename(), row.getContentType(), row.getFileSize(), row.getUploadedBy().getId(), row.getCreatedAt()); }
}
