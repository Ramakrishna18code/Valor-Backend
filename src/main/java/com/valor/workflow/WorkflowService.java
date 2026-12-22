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
import static com.valor.workflow.WorkflowDtos.*;

@Service
@Transactional
public class WorkflowService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(WorkflowService.class);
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
    private org.springframework.jdbc.core.JdbcTemplate notificationDb;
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

    public Detail create(CreateRequest input) { return create(input, null); }

    public Detail createUnregistered(UnregisteredCreateRequest intake) {
        if (identities.actor().getRole() != Role.CUSTOMER) throw denied();
        if (intake.serviceType() == WorkflowServiceType.INSTALLATION)
            throw new WorkflowException(400, "Use the installation request for a new lift");
        return create(new CreateRequest(null, null, intake.title(), intake.description(), intake.issueCategory(),
                intake.priority(), intake.serviceType(), intake.customerRemarks(), intake.preferredVisitDate(),
                intake.preferredTimeSlot(), null, null, intake.submissionKey()), intake);
    }

    private Detail create(CreateRequest input, UnregisteredCreateRequest intake) {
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
        if (input.serviceType() != WorkflowServiceType.INSTALLATION && intake == null) {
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
        if (intake != null) {
            request.setRecipientName(intake.recipientName().trim());
            request.setRecipientPhone(intake.recipientPhone());
            request.setUnregisteredSiteAddress(intake.siteAddress().trim());
            if (input.serviceType() == WorkflowServiceType.EMERGENCY) request.setPriority(RequestPriority.HIGH);
        }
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
        emails.serviceRequestCreated(owner.getUser().getId(), owner.getFullName(), request.getId(), request.getServiceId(), request.getTitle(), request.getStatus().name());
        realtime.publish("SERVICE_REQUEST_CREATED", "SERVICE_REQUEST", request.getId(), request.getStatus().name(), Set.of(owner.getUser().getId()));
        return detail(request, actor);
    }

    public Detail linkUnregisteredLift(Long id, LinkLiftRequest input) {
        User actor = identities.actor(); admin(actor);
        ServiceRequest request = locked(id);
        if (request.getStatus() != RequestStatus.PENDING || request.getLift() != null || request.getUnregisteredSiteAddress() == null)
            throw new WorkflowException(409, "Only pending unregistered requests can be linked");
        var lift = lifts.forIntake(input.liftId()).orElseThrow(WorkflowService::missing);
        if (!lift.getBuilding().getCustomer().getId().equals(request.getCustomer().getId())) throw denied();
        if (!lift.isActive() || !lift.getBuilding().isActive()) throw new WorkflowException(409, "Asset is inactive");
        request.setLift(lift); requests.flush();
        if (amcCoverage != null) amcCoverage.capture(request.getId(), "VISIT", request.getPreferredVisitDate());
        audit.record("SERVICE_REQUEST_LINK_LIFT", "SERVICE_REQUEST", id, "Linked intake to lift " + lift.getId());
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
    public PageView<RequestView> list(RequestStatus status, RequestPriority priority, int page, int size) {
        User actor = identities.actor(); admin(actor);
        return page(requests.search(status, priority, paging(page, size)), actor);
    }

    public Detail updatePriority(Long id, PriorityUpdate input) {
        User actor = identities.actor(); admin(actor);
        ServiceRequest request = locked(id); nonterminal(request);
        RequestPriority previous = request.getPriority();
        request.setPriority(input.priority());
        requests.flush();
        audit.record("SERVICE_REQUEST_PRIORITY", "SERVICE_REQUEST", id,
                "Updated priority from " + previous + " to " + input.priority());
        Set<Long> recipients = new HashSet<>();
        recipients.add(request.getCustomer().getUser().getId());
        assignments.active(id).ifPresent(a -> recipients.add(a.getTechnician().getUser().getId()));
        realtime.publish("SERVICE_REQUEST_PRIORITY_CHANGED", "SERVICE_REQUEST", id, input.priority().name(), recipients);
        return detail(request, actor);
    }

    @Transactional(readOnly = true)
    public PageView<RequestView> jobs(RequestStatus status, int page, int size) {
        User actor = identities.actor();
        var technician = profiles.technician(actor);
        return page(requests.jobs(technician.getId(), status, paging(page, size)), actor);
    }

    public Detail assign(Long id, AssignRequest input) {
        User actor = identities.actor(); admin(actor);
        ServiceRequest request = locked(id); nonterminal(request);
        if (request.getLift() == null && request.getServiceType() != WorkflowServiceType.INSTALLATION)
            throw new WorkflowException(409, "Link a registered lift before assigning this request");
        TechnicianReassignmentRequest pendingReassignment = reassignmentRequests == null ? null
                : reassignmentRequests.findByServiceRequestIdAndStatus(request.getId(), ReassignmentStatus.PENDING)
                        .map(row -> reassignmentRequests.lockById(row.getId()).orElse(row)).orElse(null);
        var technician = profiles.activeTechnician(input.technicianProfileId());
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
        audit.record(previousTechnicianId == null ? "SERVICE_REQUEST_ASSIGN" : "SERVICE_REQUEST_REASSIGN", "SERVICE_REQUEST", request.getId(),
                "Assigned technician request=" + request.getId(),
                "status=" + from + ",technician=" + previousTechnicianId,
                "status=" + request.getStatus() + ",technician=" + technician.getId(), "SUCCESS");
        if (pendingReassignment != null) {
            pendingReassignment.setStatus(ReassignmentStatus.CANCELLED);
            pendingReassignment.setReviewedBy(actor);
            pendingReassignment.setDecisionReason(input.notes() == null ? "Superseded by Admin assignment." : input.notes().trim());
            pendingReassignment.setCancelledAt(LocalDateTime.now());
            reassignmentRequests.save(pendingReassignment);
            audit.record("TECHNICIAN_REASSIGNMENT_CANCEL", "TECHNICIAN_REASSIGNMENT_REQUEST", pendingReassignment.getId(),
                    "Pending request superseded by Admin assignment", "status=PENDING", "status=CANCELLED", "SUCCESS");
        }
        emails.technicianAssignment(technician.getUser().getId(), technician.getEmployeeId(), request.getId(), request.getServiceId(), request.getTitle());
        notifications.createSystem(technician.getUser().getId(), "New job assigned",
                "Request #" + request.getId() + " (" + request.getServiceId() + ") was assigned to you. Open Jobs to review and accept it.");
        Set<Long> assignmentRecipients = new HashSet<>(); assignmentRecipients.add(technician.getUser().getId());
        if (previous != null) assignmentRecipients.add(previous.getTechnician().getUser().getId());
        assignmentRecipients.add(request.getCustomer().getUser().getId());
        realtime.publish("JOB_ASSIGNMENT_CHANGED", "SERVICE_REQUEST", request.getId(), request.getStatus().name(), assignmentRecipients);
        return detail(request, actor);
    }

    public AutoAssignSummary autoAssignPending() {
        User actor = identities.actor(); admin(actor);
        List<TechnicianProfile> available = autoAssignTechnicians.availableTechnicians();
        List<ServiceRequest> pending = requests.findByStatusOrderByIdAsc(RequestStatus.PENDING).stream()
                .sorted(Comparator.comparing((ServiceRequest request) -> request.getPriority() != RequestPriority.HIGH)
                        .thenComparing(ServiceRequest::getId)).toList();
        int assigned = 0;
        List<AutoAssignSkipped> skipped = new ArrayList<>();
        for (ServiceRequest request : pending) {
            if (request.getLift() == null && request.getServiceType() != WorkflowServiceType.INSTALLATION) {
                skipped.add(new AutoAssignSkipped(request.getId(), "Link a registered lift before assigning this request."));
                continue;
            }
            if (assignments.active(request.getId()).isPresent()) {
                skipped.add(new AutoAssignSkipped(request.getId(), "Already has an active technician assignment."));
                continue;
            }
            TechnicianProfile technician = available.stream()
                    .filter(candidate -> eligibleForAutoAssignment(request, candidate))
                    .min(Comparator.comparingInt((TechnicianProfile candidate) -> matchingScore(request, candidate))
                            .thenComparingLong(candidate -> assignments.activeCount(candidate.getId()))
                            .thenComparing(TechnicianProfile::getId)).orElse(null);
            if (technician == null) {
                skipped.add(new AutoAssignSkipped(request.getId(), autoAssignReason(request, available)));
                continue;
            }
            assign(request.getId(), new AssignRequest(technician.getId(), "Auto-assigned by availability, service match, and active workload."));
            assigned++;
        }
        return new AutoAssignSummary(assigned, skipped.size(), skipped);
    }

    private String autoAssignReason(ServiceRequest request, List<TechnicianProfile> available) {
        if (available.isEmpty()) return "No technician is currently available. Please try again shortly.";
        String service = request.getServiceType() == null ? "service type" : request.getServiceType().name();
        String category = request.getIssueCategory();
        String city = request.getLift() == null || request.getLift().getBuilding() == null ? null : request.getLift().getBuilding().getCity();
        List<TechnicianProfile> skilled = available.stream().filter(candidate -> matchesSpecialization(request, candidate)).toList();
        if (skilled.isEmpty()) return "No available technician has the required skill for '" +
                (category == null || category.isBlank() ? service : category) + "'.";
        if (city != null && skilled.stream().noneMatch(candidate -> {
            String area = normalize(candidate.getAssignedArea());
            return area.isEmpty() || area.contains(normalize(city)) || normalize(city).contains(area);
        })) return "Technicians with the required skill do not cover '" + city + "'. Review their assigned area or assign manually.";
        return "No eligible technician passed the service, issue category, and city/area matching rules.";
    }

    private int matchingScore(ServiceRequest request, TechnicianProfile technician) {
        String specialization = normalize(technician.getSpecialization());
        String category = normalize(request.getIssueCategory());
        int score = 0;
        if (!specialization.isEmpty() && !category.isEmpty() &&
                (specialization.contains(category) || category.contains(specialization))) score -= 2;
        String city = request.getLift() == null ? "" : normalize(request.getLift().getBuilding().getCity());
        String area = normalize(technician.getAssignedArea());
        if (!city.isEmpty() && !area.isEmpty() && (area.contains(city) || city.contains(area))) score--;
        return score;
    }

    private boolean eligibleForAutoAssignment(ServiceRequest request, TechnicianProfile technician) {
        if (!matchesSpecialization(request, technician)) return false;
        String city = request.getLift() == null ? "" : normalize(request.getLift().getBuilding().getCity());
        String area = normalize(technician.getAssignedArea());
        return city.isEmpty() || area.isEmpty() || area.contains(city) || city.contains(area);
    }

    private boolean matchesSpecialization(ServiceRequest request, TechnicianProfile technician) {
        return matchesSpecialization(request.getIssueCategory(),
                request.getServiceType() == null ? null : request.getServiceType().name(), technician.getSpecialization());
    }

    static boolean matchesSpecialization(String issueCategory, String serviceType, String specialization) {
        String skill = normalize(specialization);
        if (skill.isEmpty()) return true;
        if (skill.matches(".*\\b(general|all round|maintenance|multi skilled)\\b.*")) return true;
        String category = normalize(issueCategory);
        String service = normalize(serviceType);
        if ((!category.isEmpty() && (skill.contains(category) || category.contains(skill))) ||
                (!service.isEmpty() && (skill.contains(service) || service.contains(skill)))) return true;
        Set<String> needed = skillDomains(category);
        if (!needed.isEmpty()) return !Collections.disjoint(needed, skillDomains(skill));
        // General lift faults and routine visits do not identify a particular component.
        return category.isEmpty() || category.contains("lift") || category.contains("movement") ||
                category.contains("noise") || category.contains("vibration") || category.contains("maintenance");
    }

    private static Set<String> skillDomains(String value) {
        Set<String> domains = new HashSet<>();
        if (value.matches(".*\\b(door|gate|lock|interlock|sensor)\\w*\\b.*")) domains.add("DOOR");
        if (value.matches(".*\\b(power|electrical|wiring|control|panel|display|indicator|circuit)\\w*\\b.*")) domains.add("ELECTRICAL");
        if (value.matches(".*\\b(hydraulic|oil|valve|cylinder)\\w*\\b.*")) domains.add("HYDRAULIC");
        if (value.matches(".*\\b(traction|rope|motor|mechanical|pulley)\\w*\\b.*")) domains.add("TRACTION");
        return domains;
    }

    private static String normalize(String value) {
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
        if (to == RequestStatus.QUOTATION_REQUESTED) {
            if (financeAccess == null) throw new WorkflowException(503, "Inspection review is temporarily unavailable");
            financeAccess.requireSubmittedInspection(id);
        }
        if (to == RequestStatus.REPAIR_IN_PROGRESS) {
            if (financeAccess == null) throw new WorkflowException(503, "Quotation approval is temporarily unavailable");
            financeAccess.requireWorkApproved(id);
            financeAccess.requireQuotationApproved(id);
        }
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
        if (to == RequestStatus.QUOTATION_REQUESTED && notificationDb != null) {
            var admins = notificationDb.queryForList("SELECT id FROM users WHERE role IN ('ADMIN','SUPER_ADMIN') AND is_active=TRUE", Long.class);
            statusRecipients.addAll(admins);
            Long requestId = request.getId(); String serviceId = request.getServiceId();
            Runnable notifyAdmins = () -> admins.forEach(adminId -> {
                try { notifications.createSystem(adminId,
                        "Repair quotation requested",
                        "Technician requested a repair quotation for " + serviceId + ". Review the inspection and prepare the quotation."); }
                catch (RuntimeException failure) { log.warn("Could not notify admin {} about quotation request {}; reasonType={}", adminId, requestId, failure.getClass().getSimpleName()); }
            });
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() { notifyAdmins.run(); }
                });
            else notifyAdmins.run();
        }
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
            case DIAGNOSIS -> Set.of(RequestStatus.QUOTATION_REQUESTED, RequestStatus.WAITING_FOR_PARTS, RequestStatus.CANCELLED);
            case QUOTATION_REQUESTED -> Set.of(RequestStatus.REPAIR_IN_PROGRESS, RequestStatus.WAITING_FOR_PARTS, RequestStatus.CANCELLED);
            case REPAIR_IN_PROGRESS -> Set.of(RequestStatus.WAITING_FOR_PARTS, RequestStatus.TESTING, RequestStatus.CANCELLED);
            case WAITING_FOR_PARTS -> Set.of(RequestStatus.REPAIR_IN_PROGRESS, RequestStatus.QUOTATION_REQUESTED, RequestStatus.CANCELLED);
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
                classification == null ? "UNKNOWN" : classification.amcCategory(), classification == null ? "UNCONFIRMED" : classification.visitCoverage(),
                r.getRecipientName(), r.getRecipientPhone(), r.getUnregisteredSiteAddress());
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
