package com.valor.workflow;

import com.valor.auth.*;
import com.valor.communication.EmailEventService;
import com.valor.realtime.RealtimeEventService;
import com.valor.notifications.NotificationService;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.data.domain.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import static com.valor.workflow.WorkflowDtos.*;

@Service
@Transactional
public class WorkflowService {
    private static final Logger log = LoggerFactory.getLogger(WorkflowService.class);
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.valor.commerce.FinanceAccess financeAccess;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.valor.commerce.AmcCoverageService amcCoverage;
    private final RequestRepository requests;
    private final AssignmentRepository assignments;
    private final AutoAssignTechnicianRepository autoAssignTechnicians;
    private final HistoryRepository history;
    private final ReportRepository reports;
    private final WorkflowLiftRepository lifts;
    private final AssetIdentityAccess identities;
    private final WorkflowIdentityAccess profiles;
    private final ServiceVisitService visits;
    private final AuditService audit;
    private final ChecklistService checklists;
    private final CompletionOtpService completionOtps;
    private final ArrivalOtpService arrivalOtps;
    private final ServiceCodeService serviceCodes;
    private final EmailEventService emails;
    private final NotificationService notifications;
    private final RealtimeEventService realtime;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private AutoAssignmentActorRepository autoAssignmentActors;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.valor.auth.AutoAssignmentSettings autoAssignmentSettings;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private AssignmentEvaluationService assignmentEvaluation;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private AssignmentRetryRepository assignmentRetries;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ReassignmentRepository reassignmentRequests;
    @Value("${app.location.estimate-speed-kmh:25}") private double estimateSpeedKmh;

    public WorkflowService(RequestRepository requests, AssignmentRepository assignments, AutoAssignTechnicianRepository autoAssignTechnicians, HistoryRepository history,
            ReportRepository reports, WorkflowLiftRepository lifts, AssetIdentityAccess identities, WorkflowIdentityAccess profiles,
            ServiceVisitService visits, AuditService audit, ChecklistService checklists, CompletionOtpService completionOtps, ArrivalOtpService arrivalOtps, ServiceCodeService serviceCodes, EmailEventService emails, NotificationService notifications, RealtimeEventService realtime) {
        this.requests = requests; this.assignments = assignments; this.autoAssignTechnicians = autoAssignTechnicians; this.history = history;
        this.reports = reports; this.lifts = lifts; this.identities = identities; this.profiles = profiles; this.visits = visits; this.audit = audit;
        this.checklists = checklists; this.completionOtps = completionOtps; this.arrivalOtps = arrivalOtps; this.serviceCodes = serviceCodes; this.emails = emails; this.notifications = notifications; this.realtime = realtime;
    }

    @Transactional(readOnly=true)
    public PageView<RequestView> customerRequests(RequestStatus status,Integer year,Integer month,int page,int size) {
        User actor=identities.actor();if(actor.getRole()!=Role.CUSTOMER)throw new org.springframework.security.access.AccessDeniedException("You do not have permission to access this information.");
        var profile=profiles.customer(actor);
        if(page<0||size<1||size>100)throw new WorkflowException(400,"Please choose a valid page number.");
        if(month!=null&&year==null)throw new WorkflowException(400,"Enter a year when filtering by month.");
        if(year!=null&&(year<2000||year>2100))throw new WorkflowException(400,"Enter a year between 2000 and 2100.");
        if(month!=null&&(month<1||month>12))throw new WorkflowException(400,"Enter a month from 1 to 12.");
        LocalDateTime from=null,to=null;
        if(year!=null){
            from=month==null?LocalDateTime.of(year,1,1,0,0):LocalDateTime.of(year,month,1,0,0);
            to=month==null?from.plusYears(1):from.plusMonths(1);
        }
        var rows=requests.customerRequests(profile.getId(),status,from,to,PageRequest.of(page,size,Sort.by(Sort.Direction.DESC,"createdAt","id")));
        return new PageView<>(rows.getContent().stream().map(r->view(r,actor)).toList(),page,size,rows.getTotalElements(),rows.getTotalPages());
    }

    public Detail create(CreateRequest input) {
        User actor = identities.actor();
        CustomerProfile owner;
        if (actor.getRole() == Role.CUSTOMER) {
            if (input.customerProfileId() != null || input.internalAdminNotes() != null || input.estimatedCompletionMinutes() != null) {
                throw new WorkflowException(400, "Customer and administrator details cannot be changed here.");
            }
            owner = input.submissionKey() == null ? profiles.customer(actor) : profiles.customerForWrite(actor);
            if (input.submissionKey() != null) {
                var existing = requests.findByCustomerIdAndSubmissionKey(owner.getId(), input.submissionKey());
                if (existing.isPresent()) return detail(existing.get(), actor);
            }
        } else {
            admin(actor);
            if (input.customerProfileId() == null) throw new WorkflowException(400, "Customer profile is required");
            owner = identities.activeCustomer(input.customerProfileId());
        }
        com.valor.assets.Lift lift = null;
        if (input.serviceType() != WorkflowServiceType.INSTALLATION) {
            if (input.liftId() == null) throw new WorkflowException(400, "Please select a lift.");
            lift = lifts.forIntake(input.liftId()).orElseThrow(() -> missing());
            if (!lift.getBuilding().getCustomer().getId().equals(owner.getId())) throw denied();
            if (!lift.isActive() || !lift.getBuilding().isActive()) throw new WorkflowException(409, "Asset is inactive");
        } else if (input.liftId() != null) {
            lift = lifts.forIntake(input.liftId()).orElseThrow(() -> missing());
            if (!lift.getBuilding().getCustomer().getId().equals(owner.getId())) throw denied();
            if (!lift.isActive() || !lift.getBuilding().isActive()) throw new WorkflowException(409, "Asset is inactive");
        }
        String description = input.description();
        if (blank(description)) {
            if (input.serviceType() != WorkflowServiceType.ROUTINE_MAINTENANCE) {
                throw new WorkflowException(400, "Describe the service you need");
            }
            description = "Routine service requested";
        }
        ServiceRequest request = new ServiceRequest();
        request.setCustomer(owner); request.setLift(lift); request.setServiceId("SR-PENDING-" + UUID.randomUUID());
        request.setTitle(input.title()); request.setDescription(description); request.setIssueCategory(input.issueCategory());
        request.setPriority(input.priority() == null ? RequestPriority.MEDIUM : input.priority());
        request.setServiceType(input.serviceType()); request.setCustomerRemarks(input.customerRemarks());
        request.setPreferredVisitDate(input.preferredVisitDate()); request.setPreferredTimeSlot(input.preferredTimeSlot());
        request.setInternalAdminNotes(input.internalAdminNotes()); request.setEstimatedCompletionMinutes(input.estimatedCompletionMinutes());
        request.setSubmissionKey(actor.getRole() == Role.CUSTOMER ? input.submissionKey() : null);
        requests.saveAndFlush(request);
        request.setServiceId(ServiceRequestIds.forRequest(lift == null ? null : lift.getId(), request.getId()));
        requests.flush();
        if(lift!=null&&amcCoverage!=null)amcCoverage.capture(request.getId(),"VISIT",input.preferredVisitDate());
        event(request, null, actor, null);
        audit.record("SERVICE_REQUEST_CREATE", "SERVICE_REQUEST", request.getId(), "Created service request customer=" + owner.getId() + ",lift=" + (lift == null ? null : lift.getId()),
                null, requestSummary(request, null), "SUCCESS");
        if (assignmentRetries != null && autoAssignmentSettings != null && autoAssignmentSettings.autoAssignmentEnabled()) {
            scheduleRetry(request, "Queued after service-request creation; awaiting committed request evaluation.");
        }
        emails.serviceRequestCreated(owner.getUser().getId(), owner.getFullName(), request.getId(), request.getServiceId(), request.getTitle(), request.getStatus().name());
        realtime.publish("SERVICE_REQUEST_CREATED", "SERVICE_REQUEST", request.getId(), request.getStatus().name(), Set.of(owner.getUser().getId()));
        return detail(request, actor);
    }

    @Transactional(readOnly = true)
    public Detail read(Long id, boolean technicianOnly) {
        User actor = identities.actor();
        if (technicianOnly && actor.getRole() != Role.TECHNICIAN) throw denied();
        ServiceRequest request = requests.findById(id).orElseThrow(WorkflowService::missing);
        authorizeRead(request, actor);
        return detail(request, actor);
    }

    @Transactional(readOnly = true)
    public PageView<RequestView> list(RequestStatus status, RequestPriority priority, String query, int page, int size) {
        User actor = identities.actor(); admin(actor);
        return page(requests.search(status, priority, query, requestListPaging(page, size)), actor);
    }

    @Transactional(readOnly = true)
    public PageView<RequestView> jobs(RequestStatus status, int page, int size) {
        User actor = identities.actor();
        var technician = profiles.technician(actor);
        return page(requests.jobs(technician.getId(), status, paging(page, size)), actor);
    }

    public Detail assign(Long id, AssignRequest input) {
        User actor = identities.actor(); admin(actor);
        return assignAs(id, input, actor);
    }

    public Detail priority(Long id, PriorityRequest input) {
        User actor = identities.actor();
        admin(actor);
        ServiceRequest request = locked(id);
        RequestPriority previous = request.getPriority();
        if (previous == input.priority()) return detail(request, actor);
        request.setPriority(input.priority());
        requests.flush();
        audit.record("SERVICE_REQUEST_PRIORITY", "SERVICE_REQUEST", request.getId(), "Changed service request priority",
                "priority=" + previous, "priority=" + request.getPriority(), "SUCCESS");
        return detail(request, actor);
    }

    private Detail assignAs(Long id, AssignRequest input, User actor) {
        ServiceRequest request = locked(id); nonterminal(request);
        Set<String> overrides = input.overrides() == null ? Set.of() : Set.copyOf(input.overrides());
        Set<String> allowedOverrides = Set.of(AssignmentEvaluationService.AREA, AssignmentEvaluationService.WORKLOAD, AssignmentEvaluationService.SPECIALIZATION);
        if (!allowedOverrides.containsAll(overrides)) throw new WorkflowException(400, "Unsupported assignment override.");
        if (!overrides.isEmpty() && blank(input.overrideReason())) throw new WorkflowException(400, "Explain why the assignment exception is required.");
        TechnicianReassignmentRequest pendingReassignment = reassignmentRequests == null ? null
                : reassignmentRequests.findByServiceRequestIdAndStatus(request.getId(), ReassignmentStatus.PENDING)
                        .map(row -> reassignmentRequests.lockById(row.getId()).orElse(row)).orElse(null);
        var technician = profiles.activeTechnician(input.technicianProfileId());
        if (!overrides.isEmpty() && assignmentEvaluation != null) {
            var candidate = assignmentEvaluation.evaluate(request, technician, overrides);
            if (!candidate.eligible()) throw new WorkflowException(409, "Technician still fails mandatory assignment conditions: " + String.join(", ", candidate.failedConditions()));
        }
        TechnicianAssignment previous = assignments.active(id).orElse(null);
        Long previousTechnicianId = previous == null ? null : previous.getTechnician().getId();
        if (previous == null && request.getStatus() != RequestStatus.PENDING) throw conflict();
        if (previous != null) {
            previous.setStatus(AssignmentStatus.RELEASED); previous.setReleasedAt(LocalDateTime.now());
            assignments.flush(); // Free the generated unique key before inserting the new assignment.
        }
        TechnicianAssignment assignment = new TechnicianAssignment();
        assignment.setRequest(request); assignment.setTechnician(technician); assignment.setAssignedBy(actor);
        assignment.setNotes(input.notes()); assignments.saveAndFlush(assignment);
        RequestStatus from = request.getStatus();
        if (from == RequestStatus.PENDING) request.setStatus(RequestStatus.ASSIGNED);
        // Reassignment is an operational event: preserve advanced lifecycle state, never regress it.
        event(request, from, actor, input.notes());
        requests.flush();
        audit.record(overrides.isEmpty() ? (previousTechnicianId == null ? "SERVICE_REQUEST_ASSIGN" : "SERVICE_REQUEST_REASSIGN") : "SERVICE_REQUEST_ASSIGN_OVERRIDE", "SERVICE_REQUEST", request.getId(),
                "Assigned technician request=" + request.getId(),
                "status=" + from + ",technician=" + previousTechnicianId,
                "status=" + request.getStatus() + ",technician=" + technician.getId() + (overrides.isEmpty() ? "" : ",overrides=" + overrides + ",reason=" + input.overrideReason()), "SUCCESS");
        if (pendingReassignment != null) {
            pendingReassignment.setStatus(ReassignmentStatus.CANCELLED);
            pendingReassignment.setReviewedBy(actor);
            pendingReassignment.setDecisionReason(input.notes() == null ? "Superseded by Admin assignment." : input.notes().trim());
            pendingReassignment.setCancelledAt(LocalDateTime.now());
            reassignmentRequests.save(pendingReassignment);
            audit.record("TECHNICIAN_REASSIGNMENT_CANCEL", "TECHNICIAN_REASSIGNMENT_REQUEST", pendingReassignment.getId(),
                    "Pending request superseded by Admin assignment", "status=PENDING", "status=CANCELLED", "SUCCESS");
        }
        try { emails.technicianAssignment(technician.getUser().getId(), technician.getEmployeeId(), request.getId(), request.getServiceId(), request.getTitle()); }
        catch (RuntimeException failure) { recordNotificationFailure(request, "EMAIL", failure); }
        try { notifications.createSystem(technician.getUser().getId(), "New job assigned",
                "Request #" + request.getId() + " (" + request.getServiceId() + ") was assigned to you. Open Jobs to review and accept it."); }
        catch (RuntimeException failure) { recordNotificationFailure(request, "SYSTEM", failure); }
        Set<Long> assignmentRecipients = new HashSet<>(); assignmentRecipients.add(technician.getUser().getId());
        if (previous != null) assignmentRecipients.add(previous.getTechnician().getUser().getId());
        assignmentRecipients.add(request.getCustomer().getUser().getId());
        try { realtime.publish("JOB_ASSIGNMENT_CHANGED", "SERVICE_REQUEST", request.getId(), request.getStatus().name(), assignmentRecipients); }
        catch (RuntimeException failure) { recordNotificationFailure(request, "REALTIME", failure); }
        return detail(request, actor);
    }

    private void recordNotificationFailure(ServiceRequest request, String channel, RuntimeException failure) {
        log.warn("Assignment notification failed request={} channel={}", request.getId(), channel, failure);
        try { audit.record("SERVICE_REQUEST_ASSIGNMENT_NOTIFICATION_FAILED", "SERVICE_REQUEST", request.getId(),
                "Assignment persisted but notification failed: " + channel, null, "channel=" + channel, "FAILED"); }
        catch (RuntimeException auditFailure) { log.warn("Unable to record notification failure request={}", request.getId(), auditFailure); }
    }

    public AutoAssignSummary autoAssignPending() {
        User actor = identities.actor(); admin(actor);
        return runAutomaticAssignment();
    }

    AutoAssignSummary runAutomaticAssignment() {
        User actor = autoAssignmentActors == null ? null : autoAssignmentActors.activeAdminActors().stream().findFirst().orElse(null);
        if (actor == null) return new AutoAssignSummary(0, 0, List.of());
        List<ServiceRequest> pending = requests.findByStatusOrderByIdAsc(RequestStatus.PENDING).stream()
                .sorted(Comparator.comparing((ServiceRequest request) -> request.getPriority() != RequestPriority.EMERGENCY)
                        .thenComparing(ServiceRequest::getId)).toList();
        int assigned = 0;
        List<AutoAssignSkipped> skipped = new ArrayList<>();
        for (ServiceRequest request : pending) {
            if (assignments.active(request.getId()).isPresent()) {
                skipped.add(new AutoAssignSkipped(request.getId(), "Already has an active technician assignment."));
                continue;
            }
            var candidates = assignmentEvaluation == null ? List.<AssignmentEvaluationService.Candidate>of()
                    : assignmentEvaluation.evaluate(request, Set.of(), true);
            var best = candidates.stream().filter(AssignmentEvaluationService.Candidate::eligible).findFirst().orElse(null);
            if (best == null) {
                if (assignmentRetries != null) scheduleRetry(request, "No eligible technician after candidate evaluation.");
                String reason = candidates.isEmpty() ? "No technician is currently available." : String.join(", ", candidates.get(0).failedConditions());
                skipped.add(new AutoAssignSkipped(request.getId(), reason));
                continue;
            }
            assignAs(request.getId(), new AssignRequest(best.technicianId(), "Auto-assigned by the shared candidate evaluation engine.", Set.of(), null), actor);
            if (assignmentRetries != null) assignmentRetries.findByRequestId(request.getId()).ifPresent(retry -> { retry.status = "ASSIGNED"; assignmentRetries.save(retry); });
            assigned++;
        }
        return new AutoAssignSummary(assigned, skipped.size(), skipped);
    }

    public List<AssignmentCandidate> assignmentCandidates(Long id, Set<String> overrides) {
        User actor = identities.actor(); admin(actor);
        ServiceRequest request = requests.findById(id).orElseThrow(WorkflowService::missing);
        if (assignmentEvaluation == null) return List.of();
        return assignmentEvaluation.evaluate(request, overrides == null ? Set.of() : overrides, false).stream()
                .map(c -> new AssignmentCandidate(c.technicianId(), c.employeeId(), c.assignedArea(), c.specialization(), c.availabilityStatus(), c.workload(), c.eligible(), c.failedConditions(), c.warnings(), c.score())).toList();
    }

    public void retryAssignment(Long id) {
        User actor = identities.actor(); admin(actor);
        ServiceRequest request = locked(id); nonterminal(request);
        if (assignmentRetries != null) {
            AssignmentRetry retry = assignmentRetries.findByRequestId(id).orElseGet(() -> AssignmentRetry.schedule(request));
            retry.status = "PENDING"; retry.nextAttemptAt = LocalDateTime.now(); retry.lastOutcome = "Manual retry requested by Admin.";
            assignmentRetries.save(retry);
        }
    }

    private void scheduleRetry(ServiceRequest request, String outcome) {
        if (assignmentRetries.findByRequestId(request.getId()).isPresent()) return;
        AssignmentRetry retry = AssignmentRetry.schedule(request);
        retry.lastOutcome = outcome;
        assignmentRetries.save(retry);
    }

    private String autoAssignReason(ServiceRequest request, List<TechnicianProfile> available) {
        if (available.isEmpty()) return "No technician is currently available. Please try again shortly.";
        String service = request.getServiceType() == null ? "service type" : request.getServiceType().name();
        String category = request.getIssueCategory();
        String city = request.getLift() == null || request.getLift().getBuilding() == null ? null : request.getLift().getBuilding().getCity();
        if (available.stream().noneMatch(candidate -> {
            String specialization = normalize(candidate.getSpecialization());
            return specialization.isEmpty() || ((!normalize(service).isEmpty() && (specialization.contains(normalize(service)) || normalize(service).contains(specialization)))
                    || (!normalize(category).isEmpty() && (specialization.contains(normalize(category)) || normalize(category).contains(specialization))));
        })) return "No available technician matches service type '" + service + "' or issue category '" + (category == null ? "not provided" : category) + "'.";
        if (city != null && available.stream().noneMatch(candidate -> {
            String area = normalize(candidate.getAssignedArea());
            return area.isEmpty() || area.contains(normalize(city)) || normalize(city).contains(area);
        })) return "Available technicians do not cover the request city/area ('" + city + "').";
        return "No eligible technician passed the service, issue category, and city/area matching rules.";
    }

    private int matchingScore(ServiceRequest request, TechnicianProfile technician) {
        String specialization = normalize(technician.getSpecialization());
        String service = normalize(request.getServiceType() == null ? null : request.getServiceType().name());
        String category = normalize(request.getIssueCategory());
        int score = 0;
        if (!specialization.isEmpty() && ((!service.isEmpty() && specialization.contains(service))
                || (!category.isEmpty() && specialization.contains(category)))) score -= 2;
        String city = request.getLift() == null ? "" : normalize(request.getLift().getBuilding().getCity());
        String area = normalize(technician.getAssignedArea());
        if (!city.isEmpty() && !area.isEmpty() && (area.contains(city) || city.contains(area))) score--;
        return score;
    }

    private boolean eligibleForAutoAssignment(ServiceRequest request, TechnicianProfile technician) {
        String specialization = normalize(technician.getSpecialization());
        String service = normalize(request.getServiceType() == null ? null : request.getServiceType().name());
        String category = normalize(request.getIssueCategory());
        boolean matchesService = !service.isEmpty() && (specialization.contains(service) || service.contains(specialization));
        boolean matchesCategory = !category.isEmpty() && (specialization.contains(category) || category.contains(specialization));
        if (!specialization.isEmpty() && !matchesService && !matchesCategory) return false;
        String city = request.getLift() == null ? "" : normalize(request.getLift().getBuilding().getCity());
        String area = normalize(technician.getAssignedArea());
        return city.isEmpty() || area.isEmpty() || area.contains(city) || city.contains(area);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    public record AutoAssignSummary(int assigned, int skipped, List<AutoAssignSkipped> skippedRequests) {}
    public record AutoAssignSkipped(Long requestId, String reason) {}

    public Detail accept(Long id, Long assignmentId) {
        User actor = identities.actor();
        ServiceRequest request = locked(id); nonterminal(request);
        TechnicianAssignment assignment = ownedActive(request, actor);
        if (!assignment.getId().equals(assignmentId)) throw denied();
        if (assignment.getStatus() != AssignmentStatus.ASSIGNED) throw conflict();
        RequestStatus from = request.getStatus();
        assignment.setStatus(AssignmentStatus.ACCEPTED); assignment.setAcceptedAt(LocalDateTime.now());
        if (from == RequestStatus.ASSIGNED) request.setStatus(RequestStatus.ACCEPTED);
        event(request, from, actor, null);
        requests.flush();
        return detail(request, actor);
    }

    public Detail status(Long id, StatusRequest input) {
        User actor = identities.actor();
        ServiceRequest request = locked(id); nonterminal(request);
        if (actor.getRole() == Role.CUSTOMER) {
            var customer = profiles.customer(actor);
            if (!request.getCustomer().getId().equals(customer.getId())) throw denied();
            if (input.toStatus() != RequestStatus.CANCELLED || !EnumSet.of(RequestStatus.PENDING, RequestStatus.ASSIGNED, RequestStatus.ACCEPTED).contains(request.getStatus())) {
                throw new WorkflowException(409, "Customer cancellation is not allowed in this state");
            }
            if (blank(input.notes())) throw new WorkflowException(400, "Please add a note explaining this update.");
            visits.cancelActiveForRequest(request, actor, input.notes());
            TechnicianAssignment active = assignments.active(id).orElse(null);
            if (active != null) { active.setStatus(AssignmentStatus.RELEASED); active.setReleasedAt(LocalDateTime.now()); }
            RequestStatus from = request.getStatus(); request.setStatus(RequestStatus.CANCELLED); event(request, from, actor, input.notes());
            requests.flush();
            audit.record("SERVICE_REQUEST_STATUS", "SERVICE_REQUEST", request.getId(), "Changed service request status",
                    "status=" + from + ",technician=" + assignmentTechnician(id),
                    "status=" + request.getStatus() + ",technician=" + assignmentTechnician(id), "SUCCESS");
            emails.serviceRequestStatusChanged(request.getCustomer().getUser().getId(), request.getCustomer().getFullName(), request.getId(), request.getServiceId(), from.name(), request.getStatus().name());
            realtime.publish("SERVICE_REQUEST_STATUS_CHANGED", "SERVICE_REQUEST", request.getId(), request.getStatus().name(), Set.of(request.getCustomer().getUser().getId()));
            return detail(request, actor);
        }
        TechnicianAssignment assignment;
        if (actor.getRole() == Role.TECHNICIAN) assignment = ownedActive(request, actor);
        else { admin(actor); assignment = assignments.active(id).orElse(null); }
        RequestStatus from = request.getStatus(), to = input.toStatus();
        if (from == to && to == RequestStatus.ON_THE_WAY) return detail(request, actor);
        if (!next(from).contains(to)) throw new WorkflowException(409, "This request cannot move to that status yet.");
        if (to == RequestStatus.ASSIGNED) throw new WorkflowException(409, "Use the assignment endpoint");
        if ((to == RequestStatus.CANCELLED || to == RequestStatus.WAITING_FOR_PARTS) && blank(input.notes())) {
            throw new WorkflowException(400, "Please add a note explaining this update.");
        }
        if (to != RequestStatus.CANCELLED && assignment == null) throw conflict();
        if (to == RequestStatus.ON_THE_WAY && request.getStartedAt() == null) {
            request.setStartLatitude(input.startLatitude());
            request.setStartLongitude(input.startLongitude());
            request.setStartedAt(LocalDateTime.now());
            calculateArrivalEstimate(request);
        }
        if (to == RequestStatus.ACCEPTED) {
            if (assignment.getStatus() != AssignmentStatus.ASSIGNED) throw conflict();
            assignment.setStatus(AssignmentStatus.ACCEPTED); assignment.setAcceptedAt(LocalDateTime.now());
        } else if (to != RequestStatus.CANCELLED && assignment.getStatus() != AssignmentStatus.ACCEPTED) {
            throw new WorkflowException(409, "Assignment must be accepted first");
        }
        if (to == RequestStatus.COMPLETED) {
            if (financeAccess != null) financeAccess.requireWorkApproved(id);
            ServiceReport report = reports.findByRequestId(id).orElseThrow(() -> new WorkflowException(409, "Valid report required"));
            if (!validReport(report, request, assignment)) throw new WorkflowException(409, "Valid report required");
            checklists.requireComplete(id);
            completionOtps.requireVerified(id);
            serviceCodes.requireVerified(id, ServiceCodeAction.COMPLETE);
            request.setCompletedAt(LocalDateTime.now()); assignment.setStatus(AssignmentStatus.COMPLETED);
        }
        if (to == RequestStatus.DIAGNOSIS && actor.getRole() == Role.TECHNICIAN) serviceCodes.requireVerified(id, ServiceCodeAction.START);
        if (to == RequestStatus.REPAIR_IN_PROGRESS && financeAccess != null) financeAccess.requireWorkApproved(id);
        if (to == RequestStatus.CANCELLED && assignment != null) {
            assignment.setStatus(AssignmentStatus.RELEASED); assignment.setReleasedAt(LocalDateTime.now());
        }
        request.setStatus(to); event(request, from, actor, input.notes());
        if (to == RequestStatus.REACHED_SITE && request.getLift() != null) {
            var code = serviceCodes.stateForRequest(id, ServiceCodeAction.START, true);
            serviceCodes.notifyCustomer(request, ServiceCodeAction.START, code);
        }
        requests.flush();
        audit.record("SERVICE_REQUEST_STATUS", "SERVICE_REQUEST", request.getId(), "Changed service request status",
                "status=" + from + ",technician=" + (assignment == null ? null : assignment.getTechnician().getId()),
                "status=" + request.getStatus() + ",technician=" + (assignment == null ? null : assignment.getTechnician().getId()), "SUCCESS");
        emails.serviceRequestStatusChanged(request.getCustomer().getUser().getId(), request.getCustomer().getFullName(), request.getId(), request.getServiceId(), from.name(), request.getStatus().name());
        if (assignment != null) emails.technicianJobStatusChanged(assignment.getTechnician().getUser().getId(), assignment.getTechnician().getEmployeeId(), request.getId(), request.getServiceId(), from.name(), request.getStatus().name());
        if (to == RequestStatus.COMPLETED) emails.serviceCompleted(request.getCustomer().getUser().getId(), request.getCustomer().getFullName(), request.getId(), request.getServiceId());
        Set<Long> statusRecipients = new HashSet<>(); statusRecipients.add(request.getCustomer().getUser().getId());
        if (assignment != null) statusRecipients.add(assignment.getTechnician().getUser().getId());
        realtime.publish("SERVICE_REQUEST_STATUS_CHANGED", "SERVICE_REQUEST", request.getId(), request.getStatus().name(), statusRecipients);
        return detail(request, actor);
    }

    private void calculateArrivalEstimate(ServiceRequest request) {
        var lift = request.getLift();
        var building = lift == null ? null : lift.getBuilding();
        if (request.getStartLatitude() == null || request.getStartLongitude() == null || building == null
                || building.getLatitude() == null || building.getLongitude() == null) return;
        double distanceKm = haversine(request.getStartLatitude().doubleValue(), request.getStartLongitude().doubleValue(),
                building.getLatitude().doubleValue(), building.getLongitude().doubleValue());
        request.setArrivalEstimateMinutes((int) Math.ceil(distanceKm / estimateSpeedKmh * 60.0));
        request.setArrivalEstimatedAt(LocalDateTime.now());
    }

    private static double haversine(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public ReportView report(Long id, ReportRequest input) {
        User actor = identities.actor();
        ServiceRequest request = locked(id); nonterminal(request);
        TechnicianAssignment assignment = ownedActive(request, actor);
        if (blank(input.diagnosis()) || blank(input.workPerformed()) || blank(input.testingResult())) {
            throw new WorkflowException(400, "Report fields are required");
        }
        ServiceReport report = reports.findByRequestId(id).orElseGet(ServiceReport::new);
        report.setRequest(request); report.setAssignment(assignment); report.setReportedBy(actor);
        report.setDiagnosis(input.diagnosis()); report.setWorkPerformed(input.workPerformed());
        report.setTestingResult(input.testingResult()); report.setCompletionNotes(input.completionNotes());
        reports.saveAndFlush(report);
        return reportView(report);
    }

    private boolean validReport(ServiceReport report, ServiceRequest request, TechnicianAssignment assignment) {
        return report.getRequest().getId().equals(request.getId()) && report.getAssignment().getId().equals(assignment.getId())
                && report.getReportedBy().getId().equals(assignment.getTechnician().getUser().getId())
                && !blank(report.getDiagnosis()) && !blank(report.getWorkPerformed()) && !blank(report.getTestingResult());
    }
    private ServiceRequest locked(Long id) { return requests.lockById(id).orElseThrow(WorkflowService::missing); }
    private void nonterminal(ServiceRequest request) {
        if (request.getStatus() == RequestStatus.COMPLETED || request.getStatus() == RequestStatus.CANCELLED) {
            throw new WorkflowException(409, "Request is terminal");
        }
    }
    private TechnicianAssignment ownedActive(ServiceRequest request, User actor) {
        var technician = profiles.technician(actor);
        TechnicianAssignment assignment = assignments.active(request.getId()).orElseThrow(WorkflowService::denied);
        if (!assignment.getTechnician().getId().equals(technician.getId())) throw denied();
        return assignment;
    }
    private void authorizeRead(ServiceRequest request, User actor) {
        if (actor.getRole() == Role.CUSTOMER) {
            var customer = profiles.customer(actor);
            if (!request.getCustomer().getId().equals(customer.getId())) throw denied();
        } else if (actor.getRole() == Role.TECHNICIAN) {
            if (request.getStatus() == RequestStatus.COMPLETED || request.getStatus() == RequestStatus.CANCELLED) {
                var technician = profiles.technician(actor);
                if (!assignments.existsByRequestIdAndTechnicianId(request.getId(), technician.getId())) throw denied();
            } else ownedActive(request, actor);
        }
        else admin(actor);
    }
    private void event(ServiceRequest request, RequestStatus from, User actor, String notes) {
        if (from != request.getStatus()) history.save(new ServiceStatusHistory(request, from, request.getStatus(), actor, notes));
    }
    private Long assignmentTechnician(Long requestId) {
        return assignments.active(requestId).map(a -> a.getTechnician().getId()).orElse(null);
    }
    private String requestSummary(ServiceRequest request, Long technicianId) {
        return "customer=" + request.getCustomer().getId()
                + ",lift=" + (request.getLift() == null ? null : request.getLift().getId())
                + ",status=" + request.getStatus()
                + ",technician=" + technicianId;
    }
    private static void admin(User actor) {
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.SUPER_ADMIN) throw denied();
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static AccessDeniedException denied() { return new AccessDeniedException("You do not have permission to access this information."); }
    private static WorkflowException missing() { return new WorkflowException(404, "Request or asset not found"); }
    private static WorkflowException conflict() { return new WorkflowException(409, "Workflow conflict"); }
    private Pageable paging(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new WorkflowException(400, "Please choose a valid page number.");
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
    }
    private Pageable requestListPaging(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new WorkflowException(400, "Please choose a valid page number.");
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "serviceRequestedAt")
                .and(Sort.by(Sort.Direction.DESC, "createdAt"))
                .and(Sort.by(Sort.Direction.DESC, "id")));
    }
    private PageView<RequestView> page(Page<ServiceRequest> page, User actor) {
        return new PageView<>(page.getContent().stream().map(r -> view(r, actor)).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
    static Set<RequestStatus> next(RequestStatus status) {
        return switch (status) {
            case PENDING -> Set.of(RequestStatus.ASSIGNED, RequestStatus.CANCELLED);
            case ASSIGNED -> Set.of(RequestStatus.ACCEPTED, RequestStatus.CANCELLED);
            case ACCEPTED -> Set.of(RequestStatus.ON_THE_WAY, RequestStatus.CANCELLED);
            case ON_THE_WAY -> Set.of(RequestStatus.REACHED_SITE, RequestStatus.CANCELLED);
            case REACHED_SITE -> Set.of(RequestStatus.DIAGNOSIS, RequestStatus.CANCELLED);
            case DIAGNOSIS -> Set.of(RequestStatus.REPAIR_IN_PROGRESS, RequestStatus.WAITING_FOR_PARTS, RequestStatus.CANCELLED);
            case REPAIR_IN_PROGRESS -> Set.of(RequestStatus.WAITING_FOR_PARTS, RequestStatus.TESTING, RequestStatus.CANCELLED);
            case WAITING_FOR_PARTS -> Set.of(RequestStatus.REPAIR_IN_PROGRESS, RequestStatus.CANCELLED);
            case TESTING -> Set.of(RequestStatus.COMPLETED, RequestStatus.REPAIR_IN_PROGRESS, RequestStatus.CANCELLED);
            case COMPLETED, CANCELLED -> Set.of();
        };
    }

    private RequestView view(ServiceRequest r, User actor) {
        boolean admin = actor.getRole() == Role.ADMIN || actor.getRole() == Role.SUPER_ADMIN;
        var classification = !admin || amcCoverage == null ? null : amcCoverage.requestClassification(r.getId());
        var lift = r.getLift();
        var building = lift == null ? null : lift.getBuilding();
        String technicianName = assignments.active(r.getId()).map(a -> technicianName(a.getTechnician())).orElse(null);
        return new RequestView(r.getId(), r.getServiceId(), r.getCustomer().getId(), r.getLift() == null ? null : r.getLift().getId(), r.getTitle(),
                r.getDescription(), r.getIssueCategory(), r.getPriority(), r.getStatus(), r.getServiceType(), r.getCustomerRemarks(),
                actor.getRole() == Role.CUSTOMER ? null : r.getTechnicianRemarks(), r.getServiceRequestedAt(), r.getPreferredVisitDate(),
                r.getPreferredTimeSlot(), admin ? r.getInternalAdminNotes() : null, r.getCompletedAt(), r.getEstimatedCompletionMinutes(),
                r.getCreatedAt(), r.getUpdatedAt(), r.getCustomer().getFullName(), building == null ? null : building.getBuildingName(),
                building == null ? r.getCustomer().getAddress() : java.util.stream.Stream.of(building.getAddress(), building.getCity(), building.getState(), building.getPincode()).filter(v -> v != null && !v.isBlank()).distinct().collect(java.util.stream.Collectors.joining(", ")), lift == null ? null : lift.getName(), lift == null ? null : lift.getLiftNumber(),
                technicianName, building == null ? null : building.getLatitude(), building == null ? null : building.getLongitude(),
                r.getStartLatitude(), r.getStartLongitude(), r.getStartedAt(), r.getArrivalEstimateMinutes(), r.getArrivalEstimatedAt(),
                classification == null ? "UNKNOWN" : classification.amcCategory(), classification == null ? "UNCONFIRMED" : classification.visitCoverage());
    }
    private Detail detail(ServiceRequest request, User actor) {
        var assignment = assignments.active(request.getId()).map(a -> new AssignmentView(a.getId(), request.getId(),
                a.getTechnician().getId(), a.getStatus(), a.getAssignedBy().getId(), a.getAssignedAt(), a.getAcceptedAt(), a.getReleasedAt(),
                actor.getRole() == Role.CUSTOMER ? null : a.getNotes(), technicianName(a.getTechnician()))).orElse(null);
        var events = history.findByRequestIdOrderByChangedAtAscIdAsc(request.getId()).stream()
                .map(e -> new HistoryView(e.getId(), e.getFromStatus(), e.getToStatus(), e.getChangedBy().getId(),
                        e.getNotes(), e.getChangedAt())).toList();
        var report = reports.findByRequestId(request.getId()).map(this::reportView).orElse(null);
        return new Detail(view(request, actor), assignment, events, report);
    }
    private ReportView reportView(ServiceReport r) {
        return new ReportView(r.getId(), r.getRequest().getId(), r.getAssignment().getId(), r.getDiagnosis(), r.getWorkPerformed(),
                r.getTestingResult(), r.getCompletionNotes(), r.getReportedBy().getId(), r.getCreatedAt(), r.getUpdatedAt());
    }
    private String technicianName(TechnicianProfile technician) {
        if (technician == null) return null;
        if (technician.getEmployeeId() != null && !technician.getEmployeeId().isBlank()) return technician.getEmployeeId();
        User user = technician.getUser();
        return user.getEmail() == null || user.getEmail().isBlank() ? user.getPhone() : user.getEmail();
    }
}
