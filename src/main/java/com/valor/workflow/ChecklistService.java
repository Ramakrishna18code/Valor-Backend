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
    private final ServiceRequestChecklistConfigurationRepository configurations;
    private final RequestRepository requests;
    private final AssignmentRepository assignments;
    private final ServiceVisitRepository visits;
    private final AssetIdentityAccess identities;
    private final WorkflowIdentityAccess profiles;

    ChecklistService(ChecklistTemplateRepository templates, ChecklistItemRepository items, JobChecklistRepository jobs,
            ChecklistResponseRepository responses, RequestRepository requests, AssignmentRepository assignments,
            ServiceVisitRepository visits, AssetIdentityAccess identities, WorkflowIdentityAccess profiles,
            JobChecklistItemRepository snapshotItems, ServiceRequestChecklistConfigurationRepository configurations) {
        this.templates = templates; this.items = items; this.jobs = jobs; this.responses = responses; this.requests = requests;
        this.assignments = assignments; this.visits = visits; this.identities = identities; this.profiles = profiles;
        this.snapshotItems = snapshotItems;
        this.configurations = configurations;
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
    ConfigurationView configuration(Long requestId) {
        admin();
        ServiceRequest request = requests.findById(requestId).orElseThrow(ChecklistService::missing);
        // Reads must not create a row. Apart from avoiding an unnecessary write, this
        // prevents two detail-page loads from racing on the unique request constraint.
        return configurations.findByRequestId(requestId)
                .map(this::configurationView)
                .orElseGet(() -> configurationViewDefaults(request));
    }
    void ensureConfiguration(ServiceRequest request) { configurationFor(request); }
    ConfigurationView saveConfiguration(Long requestId, SelectionWrite input) {
        admin();
        ServiceRequest request = requests.lockById(requestId).orElseThrow(ChecklistService::missing);
        ServiceRequestChecklistConfiguration configuration = configurations.lockByRequestId(requestId).orElseGet(() -> configurationFor(request));
        if (configuration.state == ChecklistConfigurationState.INITIALIZED || jobs.findByRequestId(requestId).isPresent()) throw new WorkflowException(409, "Checklist selection is locked after initialization");
        List<Long> ids = Optional.ofNullable(input.itemIds()).orElse(List.of());
        if (ids.stream().anyMatch(Objects::isNull) || ids.size() != new HashSet<>(ids).size()) throw new WorkflowException(400, "Checklist items must be unique");
        Set<Long> allowed = configuration.catalogueTemplate == null ? Set.of() : items.findByTemplateIdOrderBySortOrderAscIdAsc(configuration.catalogueTemplate.id).stream().map(i -> i.id).collect(java.util.stream.Collectors.toSet());
        Set<Long> currentAllowed = allowed;
        if (!ids.isEmpty() && !ids.stream().allMatch(currentAllowed::contains) && configuration.state == ChecklistConfigurationState.NOT_CONFIGURED) {
            List<ChecklistTemplate> candidates = templates.findAll().stream().filter(t -> t.active).filter(t -> {
                Set<Long> candidateIds = items.findByTemplateIdOrderBySortOrderAscIdAsc(t.id).stream().map(i -> i.id).collect(java.util.stream.Collectors.toSet());
                return ids.stream().allMatch(candidateIds::contains);
            }).sorted(Comparator.comparing(ChecklistTemplate::getVersion).reversed().thenComparing(Comparator.comparing(ChecklistTemplate::getId).reversed())).toList();
            if (!candidates.isEmpty()) { configuration.catalogueTemplate = candidates.get(0); allowed = items.findByTemplateIdOrderBySortOrderAscIdAsc(configuration.catalogueTemplate.id).stream().map(i -> i.id).collect(java.util.stream.Collectors.toSet()); }
        }
        Set<Long> finalAllowed = allowed;
        if (configuration.catalogueTemplate == null || ids.stream().anyMatch(id -> !finalAllowed.contains(id))) throw new WorkflowException(400, "Checklist item is not in the default catalogue");
        configuration.selectedItemIds = ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        configuration.state = ids.isEmpty() ? ChecklistConfigurationState.CONFIGURED_EMPTY : ChecklistConfigurationState.CONFIGURED;
        configuration.version++;
        return configurationView(configurations.saveAndFlush(configuration));
    }
    JobChecklistView technicianChecklist(Long requestId) {
        User actor = identities.actor(); TechnicianProfile technician = profiles.technician(actor);
        ServiceRequest request = technicianRequest(requestId, technician, false);
        ServiceRequestChecklistConfiguration configuration = configurations.findByRequestId(requestId).orElse(null);
        if (configuration != null && configuration.state == ChecklistConfigurationState.NOT_CONFIGURED) return stateView(request, configuration);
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
        JobChecklist job = jobs.findByRequestId(requestId).orElseThrow(() -> new WorkflowException(409, "Checklist configuration is required before responses can be saved"));
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        boolean legacy = configurations.findByRequestId(requestId).isEmpty();
        Map<Long, JobChecklistItem> allowedSnapshots = new HashMap<>();
        if (!snapshots.isEmpty()) for (JobChecklistItem item : snapshots) if (item.sourceItemId != null) allowedSnapshots.put(item.sourceItemId, item);
        Map<Long, ChecklistItem> allowedLegacy = new HashMap<>();
        if (snapshots.isEmpty() && legacy) for (ChecklistItem item : items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId())) allowedLegacy.put(item.id, item);
        for (ResponseWrite write : Optional.ofNullable(input.responses()).orElse(List.of())) {
            JobChecklistItem snapshot = allowedSnapshots.get(write.itemId());
            ChecklistItem item = snapshots.isEmpty() ? allowedLegacy.get(write.itemId()) : items.findById(write.itemId()).orElse(null);
            if (item == null) throw new WorkflowException(400, "Invalid checklist item");
            ChecklistResponse response = responses.findByChecklistIdAndItemId(job.id, item.id).orElseGet(ChecklistResponse::new);
            response.checklist = job; response.item = item; response.technician = technician;
            response.jobChecklistItemId = snapshot == null ? null : snapshot.id;
            response.checked = write.checked(); response.valueText = clean(write.valueText(), 2000); response.respondedAt = LocalDateTime.now();
            responses.save(response);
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
        Optional<JobChecklist> job = jobs.findByRequestId(requestId);
        if (job.isPresent()) return jobView(job.get());
        ServiceRequest request = requests.findById(requestId).orElseThrow(ChecklistService::missing);
        ServiceRequestChecklistConfiguration configuration = configurations.findByRequestId(requestId).orElse(null);
        return configuration == null ? stateViewDefaults(request) : stateView(request, configuration);
    }
    void requireComplete(Long requestId) {
        jobs.findByRequestId(requestId).ifPresent(job -> {
            refreshStatus(job);
            if (job.status != JobChecklistStatus.COMPLETED) throw new WorkflowException(409, "Required checklist items must be completed");
        });
    }

    private Optional<JobChecklist> createJobChecklist(ServiceRequest request) {
        ServiceRequestChecklistConfiguration configuration = configurations.lockByRequestId(request.getId()).orElse(null);
        if (configuration != null && configuration.state == ChecklistConfigurationState.NOT_CONFIGURED) return Optional.empty();
        List<ChecklistTemplate> matches = templates.activeFor(request.getServiceType(), PageRequest.of(0, 1));
        if (matches.isEmpty()) return Optional.empty();
        JobChecklist job = new JobChecklist(); job.request = request; job.template = configuration == null ? matches.get(0) : configuration.catalogueTemplate; job.templateVersion = job.template.getVersion();
        visits.activeForRequest(request.getId(), List.of(VisitStatus.SCHEDULED, VisitStatus.IN_PROGRESS)).stream().findFirst().ifPresent(v -> job.visit = v);
        JobChecklist saved = jobs.saveAndFlush(job);
        Set<Long> selectedIds = configuration == null ? null : (configuration.state == ChecklistConfigurationState.CONFIGURED_EMPTY ? Set.of() : Arrays.stream(configuration.selectedItemIds.split(",")).filter(s -> !s.isBlank()).map(Long::valueOf).collect(java.util.stream.Collectors.toSet()));
        List<JobChecklistItem> snapshots = items.findByTemplateIdOrderBySortOrderAscIdAsc(saved.template.getId()).stream().filter(item -> selectedIds == null || selectedIds.contains(item.id)).map(item -> {
            JobChecklistItem snapshot = new JobChecklistItem();
            snapshot.checklist = saved; snapshot.sourceItemId = item.id; snapshot.label = item.label; snapshot.description = item.description;
            snapshot.required = item.required; snapshot.sortOrder = item.sortOrder; snapshot.inputType = item.inputType;
            snapshot.snapshotQuality = ChecklistSnapshotQuality.VERIFIED;
            return snapshot;
        }).toList();
        snapshotItems.saveAllAndFlush(snapshots);
        if (configuration != null) { configuration.state = ChecklistConfigurationState.INITIALIZED; configuration.version++; configurations.save(configuration); }
        return Optional.of(saved);
    }
    private ServiceRequestChecklistConfiguration configurationFor(ServiceRequest request) {
        return configurations.findByRequestId(request.getId()).orElseGet(() -> {
            List<ChecklistTemplate> catalogue = templates.findAll().stream().filter(t -> t.active)
                    .sorted(Comparator.comparing(ChecklistTemplate::getVersion).reversed()
                            .thenComparing(Comparator.comparing(ChecklistTemplate::getId).reversed())).toList();
            ServiceRequestChecklistConfiguration c = new ServiceRequestChecklistConfiguration(); c.request=request; c.catalogueTemplate=catalogue.isEmpty() ? null : catalogue.get(0); return configurations.saveAndFlush(c);
        });
    }
    private ConfigurationView configurationView(ServiceRequestChecklistConfiguration c) {
        List<SelectionItem> available = c.catalogueTemplate == null ? List.of() : items.findByTemplateIdOrderBySortOrderAscIdAsc(c.catalogueTemplate.id).stream().map(i -> new SelectionItem(i.id,i.label,i.description,i.required,i.sortOrder,i.inputType)).toList();
        List<Long> selected = parseSelectedIds(c.selectedItemIds);
        return new ConfigurationView(c.request.getId(),c.state,c.state==ChecklistConfigurationState.INITIALIZED,c.catalogueTemplate == null ? null : c.catalogueTemplate.id,c.catalogueTemplate == null ? null : c.catalogueTemplate.name,available,selected,c.version);
    }
    private ConfigurationView configurationViewDefaults(ServiceRequest request) {
        ChecklistTemplate catalogue = templates.findAll().stream().filter(t -> t.active)
                .sorted(Comparator.comparing(ChecklistTemplate::getVersion).reversed()
                        .thenComparing(Comparator.comparing(ChecklistTemplate::getId).reversed()))
                .findFirst().orElse(null);
        List<SelectionItem> available = catalogue == null ? List.of() : items.findByTemplateIdOrderBySortOrderAscIdAsc(catalogue.id).stream()
                .map(i -> new SelectionItem(i.id, i.label, i.description, i.required, i.sortOrder, i.inputType)).toList();
        return new ConfigurationView(request.getId(), ChecklistConfigurationState.NOT_CONFIGURED, false,
                catalogue == null ? null : catalogue.id, catalogue == null ? null : catalogue.name, available, List.of(), 0);
    }
    private static List<Long> parseSelectedIds(String raw) {
        if (raw == null || raw.isBlank() || "[]".equals(raw.trim())) return List.of();
        String normalized = raw.trim();
        if (normalized.startsWith("[") && normalized.endsWith("]")) normalized = normalized.substring(1, normalized.length() - 1).trim();
        if (normalized.isBlank()) return List.of();
        return Arrays.stream(normalized.split(",")).map(String::trim).filter(s -> !s.isBlank()).map(Long::valueOf).toList();
    }
    private void refreshStatus(JobChecklist job) {
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        boolean legacy = configurations.findByRequestId(job.request.getId()).isEmpty();
        Map<Long, ChecklistResponse> byItem = new HashMap<>();
        for (ChecklistResponse r : responses.findByChecklistId(job.id)) byItem.put(r.jobChecklistItemId != null ? r.jobChecklistItemId : r.item.getId(), r);
        if (snapshots.isEmpty() && legacy) snapshots = items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId()).stream().map(i -> {
            JobChecklistItem s = new JobChecklistItem(); s.sourceItemId = i.id; s.required = i.required; return s;
        }).toList();
        boolean complete = snapshots.stream().filter(i -> i.required).allMatch(i -> {
            ChecklistResponse r = byItem.get(i.id != null ? i.id : i.sourceItemId);
            return r != null && (Boolean.TRUE.equals(r.checked) || r.valueText != null && !r.valueText.isBlank());
        });
        job.status = complete ? JobChecklistStatus.COMPLETED : JobChecklistStatus.IN_PROGRESS;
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
    private void apply(ChecklistItem item, ItemWrite input) {
        item.label = input.label().trim(); item.description = clean(input.description(), 1000);
        item.required = input.required() == null || input.required(); item.sortOrder = input.sortOrder() == null ? 0 : input.sortOrder();
        item.inputType = input.inputType() == null ? ChecklistInputType.CHECKBOX : input.inputType();
    }
    private ChecklistItem item(Long templateId, Long itemId) {
        ChecklistItem item = items.findById(itemId).orElseThrow(ChecklistService::missing);
        if (!item.template.getId().equals(templateId)) throw missing(); return item;
    }
    private TemplateView view(ChecklistTemplate t) { return new TemplateView(t.id, t.name, t.description, t.active, t.serviceTypes, t.version, items.findByTemplateIdOrderBySortOrderAscIdAsc(t.id).stream().map(this::itemView).toList(), t.createdAt, t.updatedAt); }
    private ItemView itemView(ChecklistItem i) { return new ItemView(i.id, i.template.getId(), i.label, i.description, i.required, i.sortOrder, i.inputType); }
    private JobChecklistView jobView(JobChecklist job) {
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        ServiceRequestChecklistConfiguration configuration = configurations.findByRequestId(job.request.getId()).orElse(null);
        List<ChecklistItem> itemRows = snapshots.isEmpty() && configuration == null ? items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId()) : List.of();
        List<ChecklistResponse> responseRows = responses.findByChecklistId(job.id);
        int required = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).count() : (int)snapshots.stream().filter(i -> i.required).count();
        int done = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> r.item.getId().equals(i.id) && (Boolean.TRUE.equals(r.checked) || r.valueText != null && !r.valueText.isBlank()))).count() : (int)snapshots.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> Objects.equals(r.jobChecklistItemId, i.id) && (Boolean.TRUE.equals(r.checked) || r.valueText != null && !r.valueText.isBlank()))).count();
        List<ItemView> views = snapshots.isEmpty() ? itemRows.stream().map(this::itemView).toList() : snapshots.stream().map(i -> new ItemView(i.sourceItemId, job.template.getId(), i.label, i.description, i.required, i.sortOrder, i.inputType)).toList();
        return new JobChecklistView(job.id, job.request.getId(), job.visit == null ? null : job.visit.getId(), job.template.getId(), job.template.getName(),
                job.templateVersion, job.status, required, done, views,
                responseRows.stream().map(r -> new ResponseView(r.item.getId(), r.checked, r.valueText, r.technician.getId(), r.respondedAt)).toList(), job.updatedAt,
                configuration == null ? ChecklistConfigurationState.INITIALIZED : configuration.state, false);
    }
    private JobChecklistView stateView(ServiceRequest request, ServiceRequestChecklistConfiguration configuration) {
        return new JobChecklistView(null, request.getId(), null, configuration.catalogueTemplate == null ? null : configuration.catalogueTemplate.id,
                configuration.catalogueTemplate == null ? null : configuration.catalogueTemplate.name, 0, JobChecklistStatus.IN_PROGRESS,
                0, 0, List.of(), List.of(), configuration.updatedAt, configuration.state, configuration.state == ChecklistConfigurationState.NOT_CONFIGURED);
    }
    private JobChecklistView stateViewDefaults(ServiceRequest request) {
        return new JobChecklistView(null, request.getId(), null, null, null, 0, JobChecklistStatus.IN_PROGRESS,
                0, 0, List.of(), List.of(), null, ChecklistConfigurationState.NOT_CONFIGURED, true);
    }
    private AdminChecklistSummary summaryView(JobChecklist job) {
        List<JobChecklistItem> snapshots = snapshotItems.findByChecklistIdOrderBySortOrderAscIdAsc(job.id);
        List<ChecklistItem> itemRows = snapshots.isEmpty() ? items.findByTemplateIdOrderBySortOrderAscIdAsc(job.template.getId()) : List.of();
        List<ChecklistResponse> responseRows = responses.findByChecklistId(job.id);
        int required = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).count() : (int)snapshots.stream().filter(i -> i.required).count();
        int done = snapshots.isEmpty() ? (int)itemRows.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> r.item.getId().equals(i.id) && (Boolean.TRUE.equals(r.checked) || r.valueText != null && !r.valueText.isBlank()))).count() : (int)snapshots.stream().filter(i -> i.required).filter(i -> responseRows.stream().anyMatch(r -> Objects.equals(r.jobChecklistItemId, i.id) && (Boolean.TRUE.equals(r.checked) || r.valueText != null && !r.valueText.isBlank()))).count();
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
