package com.valor.workflow;

import com.valor.auth.*;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.valor.workflow.ChecklistDtos.*;

@Service
@Transactional
class ChecklistService {
    private final ChecklistTemplateRepository templates;
    private final ChecklistItemRepository items;
    private final JobChecklistRepository jobs;
    private final ChecklistResponseRepository responses;
    private final JobChecklistItemRepository snapshotItems;
    private final ServiceRequestAttachmentRepository attachments;
    private final ChecklistResponseEventRepository responseEvents;
    private final AuditService audit;
    private final RequestRepository requests;
    private final AssignmentRepository assignments;
    private final ServiceVisitRepository visits;
    private final AssetIdentityAccess identities;
    private final WorkflowIdentityAccess profiles;

    ChecklistService(ChecklistTemplateRepository templates, ChecklistItemRepository items, JobChecklistRepository jobs,
            ChecklistResponseRepository responses, RequestRepository requests, AssignmentRepository assignments,
            ServiceVisitRepository visits, AssetIdentityAccess identities, WorkflowIdentityAccess profiles,
            JobChecklistItemRepository snapshotItems, ServiceRequestAttachmentRepository attachments, AuditService audit,
            ChecklistResponseEventRepository responseEvents) {
        this.templates = templates; this.items = items; this.jobs = jobs; this.responses = responses; this.requests = requests;
        this.assignments = assignments; this.visits = visits; this.identities = identities; this.profiles = profiles;
        this.snapshotItems = snapshotItems; this.attachments = attachments; this.audit = audit; this.responseEvents = responseEvents;
    }

    List<TemplateView> templates() { admin(); return templates.findAll().stream().sorted(Comparator.comparing(t -> t.id)).map(this::view).toList(); }
    TemplateView createTemplate(TemplateWrite input) {
        admin(); ChecklistTemplate t = new ChecklistTemplate(); apply(t, input); return view(templates.saveAndFlush(t));
    }
    TemplateView updateTemplate(Long id, TemplateWrite input) {
        admin(); ChecklistTemplate t = templates.findById(id).orElseThrow(ChecklistService::missing); apply(t, input); t.version++; return view(t);
    }
    ItemView addItem(Long templateId, ItemWrite input) {
        admin(); ChecklistTemplate t = templates.findById(templateId).orElseThrow(ChecklistService::missing);
        ChecklistItem item = new ChecklistItem(); item.template = t; apply(item, input); t.version++; return itemView(items.saveAndFlush(item));
    }
    ItemView updateItem(Long templateId, Long itemId, ItemWrite input) {
        admin(); ChecklistItem item = item(templateId, itemId); apply(item, input); item.template.incrementVersion(); return itemView(item);
    }
    void deleteItem(Long templateId, Long itemId) {
        admin(); ChecklistItem item = item(templateId, itemId); item.template.incrementVersion(); items.delete(item);
    }
    JobChecklistView technicianChecklist(Long requestId) {
        User actor = identities.actor(); TechnicianProfile technician = profiles.technician(actor);
        ServiceRequest request = technicianRequest(requestId, technician, false);
        try {
            return jobs.findByRequestId(requestId).or(() -> createJobChecklist(request)).map(job -> { refreshStatus(job); return jobView(job); }).orElse(null);
        } catch (DataIntegrityViolationException error) {
            if (isChecklistInitializationDuplicate(error)) throw new ChecklistInitializationRace(requestId);
            throw error;
        }
    }

    JobChecklistView committedView(Long requestId) {
        return jobs.findByRequestId(requestId).map(this::jobView).orElse(null);
    }
    JobChecklistView saveResponses(Long requestId, ResponseBatch input) {
        User actor = identities.actor(); TechnicianProfile technician = profiles.technician(actor);
        technicianRequest(requestId, technician, true);
        JobChecklist job = jobs.findByRequestId(requestId).orElseThrow(ChecklistService::missing);
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        Map<Long, JobChecklistItem> allowedSnapshots = new HashMap<>();
        if (!snapshots.isEmpty()) for (JobChecklistItem item : snapshots) if (item.sourceItemId != null) allowedSnapshots.put(item.sourceItemId, item);
        Map<Long, ChecklistItem> allowedLegacy = new HashMap<>();
        if (snapshots.isEmpty()) for (ChecklistItem item : items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId())) allowedLegacy.put(item.id, item);
        for (ResponseWrite write : Optional.ofNullable(input.responses()).orElse(List.of())) {
            JobChecklistItem snapshot = allowedSnapshots.get(write.itemId());
            ChecklistItem item = snapshots.isEmpty() ? allowedLegacy.get(write.itemId()) : items.findById(write.itemId()).orElse(null);
            if (item == null) throw new WorkflowException(400, "Invalid checklist item");
            ChecklistResponse response = responses.findByChecklistIdAndItemId(job.id, item.id).orElseGet(ChecklistResponse::new);
            response.checklist = job; response.item = item; response.technician = technician;
            response.jobChecklistItemId = snapshot == null ? null : snapshot.id;
            ChecklistOutcome outcome = write.outcome();
            if (outcome == null && Boolean.TRUE.equals(write.checked())) outcome = ChecklistOutcome.PASS;
            if (outcome == ChecklistOutcome.NOT_APPLICABLE && (snapshot != null ? snapshot.critical : item.critical))
                throw new WorkflowException(400, "Critical checks cannot be marked not applicable");
            if (outcome == ChecklistOutcome.FAIL) {
                if (write.valueText() == null || write.valueText().isBlank()) throw new WorkflowException(400, "A failed check needs a note");
                if (write.evidenceAttachmentId() == null) throw new WorkflowException(400, "A failed check needs a photo");
                ServiceRequestAttachment evidence = attachments.findById(write.evidenceAttachmentId()).orElseThrow(() -> new WorkflowException(400, "Checklist photo not found"));
                if (!evidence.getRequest().getId().equals(requestId) || !evidence.getContentType().startsWith("image/"))
                    throw new WorkflowException(400, "Checklist photo must belong to this job");
            }
            if (outcome == ChecklistOutcome.FAIL && (snapshot != null ? snapshot.critical : item.critical)
                    && response.outcome != ChecklistOutcome.FAIL) {
                job.criticalFailureAt = LocalDateTime.now(); job.criticalFailureClearedAt = null; job.criticalFailureClearReason = null;
                audit.record("CHECKLIST_CRITICAL_FAILURE", "SERVICE_REQUEST", requestId,
                        "Critical checklist item " + item.id + " failed with photo " + write.evidenceAttachmentId());
            }
            response.checked = outcome == null ? write.checked() : outcome == ChecklistOutcome.PASS;
            response.valueText = clean(write.valueText(), 2000); response.outcome = outcome;
            response.evidenceAttachmentId = outcome == ChecklistOutcome.FAIL ? write.evidenceAttachmentId() : null;
            response.respondedAt = LocalDateTime.now();
            responses.save(response);
            ChecklistResponseEvent event = new ChecklistResponseEvent();
            event.jobChecklistId = job.id; event.itemId = item.id; event.technicianProfileId = technician.getId();
            event.outcome = outcome; event.checked = response.checked; event.valueText = response.valueText;
            event.evidenceAttachmentId = response.evidenceAttachmentId; event.respondedAt = response.respondedAt;
            responseEvents.save(event);
        }
        refreshStatus(job);
        return jobView(job);
    }
    WorkflowDtos.PageView<AdminChecklistSummary> adminList(Long requestId, JobChecklistStatus status, int page, int size) {
        admin();
        int safePage = Math.max(0, page), safeSize = Math.min(Math.max(1, size), 100);
        var result = jobs.search(requestId, status, Pageable.ofSize(safeSize).withPage(safePage));
        return new WorkflowDtos.PageView<>(result.getContent().stream().map(this::summaryView).toList(), safePage, safeSize, result.getTotalElements(), result.getTotalPages());
    }
    JobChecklistView adminDetail(Long requestId) {
        admin();
        return jobs.findByRequestId(requestId).map(this::jobView).orElseThrow(ChecklistService::missing);
    }
    JobChecklistView clearCriticalFailure(Long requestId, String reason) {
        admin();
        if (reason == null || reason.isBlank()) throw new WorkflowException(400, "Review reason is required");
        JobChecklist job = jobs.findByRequestId(requestId).orElseThrow(ChecklistService::missing);
        refreshStatus(job);
        if (job.criticalFailureAt == null || job.criticalFailureClearedAt != null)
            throw new WorkflowException(409, "No active critical failure escalation");
        boolean failing = responses.findByChecklistId(job.id).stream().anyMatch(r -> r.outcome == ChecklistOutcome.FAIL);
        if (failing) throw new WorkflowException(409, "Failed checks must be corrected before review can be cleared");
        job.criticalFailureClearedAt = LocalDateTime.now();
        job.criticalFailureClearReason = clean(reason, 1000);
        refreshStatus(job);
        audit.record("CHECKLIST_CRITICAL_FAILURE_CLEARED", "SERVICE_REQUEST", requestId,
                "Critical failure review cleared for checklist " + job.id);
        return jobView(job);
    }
    void requireComplete(Long requestId) {
        jobs.findByRequestId(requestId).ifPresent(job -> {
            refreshStatus(job);
            if (job.status != JobChecklistStatus.COMPLETED) throw new WorkflowException(409, "Required checklist items must be completed");
        });
    }

    private Optional<JobChecklist> createJobChecklist(ServiceRequest request) {
        List<ChecklistTemplate> matches = templates.activeFor(request.getServiceType(), PageRequest.of(0, 1));
        if (matches.isEmpty()) return Optional.empty();
        JobChecklist job = new JobChecklist(); job.request = request; job.template = matches.get(0); job.templateVersion = job.template.getVersion();
        visits.activeForRequest(request.getId(), List.of(VisitStatus.SCHEDULED, VisitStatus.IN_PROGRESS)).stream().findFirst().ifPresent(v -> job.visit = v);
        JobChecklist saved = jobs.saveAndFlush(job);
        List<JobChecklistItem> snapshots = items.findByTemplateIdOrderBySortOrderAscIdAsc(saved.template.getId()).stream().map(item -> {
            JobChecklistItem snapshot = new JobChecklistItem();
            snapshot.checklist = saved; snapshot.sourceItemId = item.id; snapshot.label = item.label; snapshot.description = item.description;
            snapshot.required = item.required; snapshot.sortOrder = item.sortOrder; snapshot.inputType = item.inputType; snapshot.critical = item.critical;
            snapshot.snapshotQuality = ChecklistSnapshotQuality.VERIFIED;
            return snapshot;
        }).toList();
        snapshotItems.saveAllAndFlush(snapshots);
        return Optional.of(saved);
    }
    private void refreshStatus(JobChecklist job) {
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        Map<Long, ChecklistResponse> byItem = new HashMap<>();
        for (ChecklistResponse r : responses.findByChecklistId(job.id)) byItem.put(r.jobChecklistItemId != null ? r.jobChecklistItemId : r.item.getId(), r);
        if (snapshots.isEmpty()) snapshots = items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId()).stream().map(i -> {
            JobChecklistItem s = new JobChecklistItem(); s.sourceItemId = i.id; s.required = i.required; s.critical = i.critical; return s;
        }).toList();
        boolean criticalFailure = snapshots.stream().filter(i -> i.critical).anyMatch(i -> {
            ChecklistResponse r = byItem.get(i.id != null ? i.id : i.sourceItemId);
            return r != null && r.outcome == ChecklistOutcome.FAIL;
        });
        if (criticalFailure && job.criticalFailureAt == null) job.criticalFailureAt = LocalDateTime.now();
        boolean complete = snapshots.stream().filter(i -> i.required).allMatch(i -> {
            ChecklistResponse r = byItem.get(i.id != null ? i.id : i.sourceItemId);
            return satisfied(r);
        }) && byItem.values().stream().noneMatch(r -> r.outcome == ChecklistOutcome.FAIL);
        job.status = criticalFailure || job.criticalFailureAt != null && job.criticalFailureClearedAt == null
                ? JobChecklistStatus.ESCALATED : complete ? JobChecklistStatus.COMPLETED : JobChecklistStatus.IN_PROGRESS;
    }
    private ServiceRequest technicianRequest(Long requestId, TechnicianProfile technician, boolean write) {
        ServiceRequest request = requests.lockById(requestId).orElseThrow(ChecklistService::missing);
        var active = assignments.active(requestId).orElse(null);
        if (active != null && active.getTechnician().getId().equals(technician.getId())) return request;
        if (!write && (request.getStatus() == RequestStatus.COMPLETED || request.getStatus() == RequestStatus.CANCELLED)
                && assignments.existsByRequestIdAndTechnicianId(requestId, technician.getId())) return request;
        throw denied();
    }
    private void apply(ChecklistTemplate t, TemplateWrite input) {
        t.name = input.name().trim(); t.description = clean(input.description(), 1000);
        if (input.active() != null) t.active = input.active();
        t.serviceTypes.clear(); if (input.serviceTypes() != null) t.serviceTypes.addAll(input.serviceTypes());
    }
    private static boolean satisfied(ChecklistResponse r) {
        return r != null && (r.outcome == ChecklistOutcome.PASS || r.outcome == ChecklistOutcome.NOT_APPLICABLE ||
                r.outcome == null && (Boolean.TRUE.equals(r.checked) || r.valueText != null && !r.valueText.isBlank()));
    }
    private void apply(ChecklistItem item, ItemWrite input) {
        item.label = input.label().trim(); item.description = clean(input.description(), 1000);
        item.required = input.required() == null || input.required(); item.sortOrder = input.sortOrder() == null ? 0 : input.sortOrder();
        item.inputType = input.inputType() == null ? ChecklistInputType.CHECKBOX : input.inputType();
        item.critical = Boolean.TRUE.equals(input.critical());
    }
    private ChecklistItem item(Long templateId, Long itemId) {
        ChecklistItem item = items.findById(itemId).orElseThrow(ChecklistService::missing);
        if (!item.template.getId().equals(templateId)) throw missing(); return item;
    }
    private TemplateView view(ChecklistTemplate t) { return new TemplateView(t.id, t.name, t.description, t.active, t.serviceTypes, t.version, items.findByTemplateIdOrderBySortOrderAscIdAsc(t.id).stream().map(this::itemView).toList(), t.createdAt, t.updatedAt); }
    private ItemView itemView(ChecklistItem i) { return new ItemView(i.id, i.template.getId(), i.label, i.description, i.required, i.sortOrder, i.inputType, i.critical); }
    private JobChecklistView jobView(JobChecklist job) {
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        List<ChecklistItem> itemRows = snapshots.isEmpty() ? items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId()) : List.of();
        List<ChecklistResponse> responseRows = responses.findByChecklistId(job.id);
        int required = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).count() : (int)snapshots.stream().filter(i -> i.required).count();
        int done = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> r.item.getId().equals(i.id) && satisfied(r))).count() : (int)snapshots.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> Objects.equals(r.jobChecklistItemId, i.id) && satisfied(r))).count();
        List<ItemView> views = snapshots.isEmpty() ? itemRows.stream().map(this::itemView).toList() : snapshots.stream().map(i -> new ItemView(i.sourceItemId, job.template.getId(), i.label, i.description, i.required, i.sortOrder, i.inputType, i.critical)).toList();
        return new JobChecklistView(job.id, job.request.getId(), job.visit == null ? null : job.visit.getId(), job.template.getId(), job.template.getName(),
                job.templateVersion, job.status, required, done, views,
                responseRows.stream().map(r -> new ResponseView(r.item.getId(), r.checked, r.valueText, r.outcome, r.evidenceAttachmentId, r.technician.getId(), r.respondedAt)).toList(),
                job.criticalFailureAt, job.criticalFailureClearedAt, job.criticalFailureClearReason,
                responseEvents.findByJobChecklistIdOrderByIdAsc(job.id).stream().map(e -> new ResponseHistoryView(e.id, e.itemId, e.outcome,
                        e.checked, e.valueText, e.evidenceAttachmentId, e.technicianProfileId, e.respondedAt)).toList(), job.updatedAt);
    }
    private AdminChecklistSummary summaryView(JobChecklist job) {
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        List<ChecklistItem> itemRows = snapshots.isEmpty() ? items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId()) : List.of();
        List<ChecklistResponse> responseRows = responses.findByChecklistId(job.id);
        int required = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).count() : (int)snapshots.stream().filter(i -> i.required).count();
        int done = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> r.item.getId().equals(i.id) && satisfied(r))).count() : (int)snapshots.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> Objects.equals(r.jobChecklistItemId, i.id) && satisfied(r))).count();
        return new AdminChecklistSummary(job.id, job.request.getId(), job.template.getId(), job.template.getName(), job.templateVersion, job.status, required, done, job.updatedAt);
    }
    private void admin() { User actor = identities.actor(); if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.SUPER_ADMIN) throw denied(); }
    private static String clean(String value, int max) { if (value == null || value.isBlank()) return null; String v = value.trim(); return v.length() > max ? v.substring(0, max) : v; }
    private static WorkflowException missing() { return new WorkflowException(404, "Checklist not found"); }
    private static AccessDeniedException denied() { return new AccessDeniedException("You do not have permission to access this information."); }

    static boolean isChecklistInitializationDuplicate(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("uk_job_checklist_request")) return true;
        }
        return false;
    }
}

final class ChecklistInitializationRace extends RuntimeException {
    final Long requestId;
    ChecklistInitializationRace(Long requestId) { this.requestId = requestId; }
}
