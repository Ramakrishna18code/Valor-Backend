package com.valor.workflow;

import com.valor.auth.TechnicianProfile;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
class AssignmentEvaluationService {
    static final String AREA = "AREA_PREFERENCE";
    static final String WORKLOAD = "WORKLOAD_LIMIT";
    static final String SPECIALIZATION = "SPECIALIZATION_PREFERENCE";
    private final AutoAssignTechnicianRepository technicians;
    private final AssignmentRepository assignments;
    AssignmentEvaluationService(AutoAssignTechnicianRepository technicians, AssignmentRepository assignments) { this.technicians = technicians; this.assignments = assignments; }

    List<Candidate> evaluate(ServiceRequest request, Set<String> overrides, boolean availableOnly) {
        List<TechnicianProfile> rows = availableOnly ? technicians.availableTechnicians() : technicians.activeTechnicians();
        Set<String> allowed = overrides == null ? Set.of() : overrides;
        return rows.stream().map(row -> evaluate(request, row, allowed)).sorted(Comparator.comparing(Candidate::eligible).reversed().thenComparingInt(Candidate::score).thenComparingLong(Candidate::technicianId)).toList();
    }

    Candidate evaluate(ServiceRequest request, TechnicianProfile technician, Set<String> overrides) {
        String specialization = normalize(technician.getSpecialization());
        String service = normalize(request.getServiceType() == null ? null : request.getServiceType().name());
        String category = normalize(request.getIssueCategory());
        boolean specializationMatch = specialization.isEmpty() || (!service.isEmpty() && (specialization.contains(service) || service.contains(specialization))) || (!category.isEmpty() && (specialization.contains(category) || category.contains(specialization)));
        String city = request.getLift() == null || request.getLift().getBuilding() == null ? "" : normalize(request.getLift().getBuilding().getCity());
        String area = normalize(technician.getAssignedArea());
        boolean areaMatch = city.isEmpty() || area.isEmpty() || area.contains(city) || city.contains(area);
        List<String> failed = new ArrayList<>(), warnings = new ArrayList<>();
        if (!specializationMatch && !overrides.contains(SPECIALIZATION)) failed.add("SERVICE_COMPATIBILITY"); else if (!specializationMatch) warnings.add("Preferred specialization does not match the request.");
        if (!areaMatch && !overrides.contains(AREA)) failed.add(AREA); else if (!areaMatch) warnings.add("Technician is outside the preferred service area.");
        if (!"AVAILABLE".equalsIgnoreCase(technician.getAvailabilityStatus())) failed.add("AVAILABILITY");
        long workload = assignments.activeCount(technician.getId());
        if (workload >= 8 && !overrides.contains(WORKLOAD)) failed.add(WORKLOAD); else if (workload >= 8) warnings.add("Technician is above the normal workload threshold.");
        int score = (specializationMatch ? 0 : 3) + (areaMatch ? 0 : 2) + (int)Math.min(9, workload);
        return new Candidate(technician.getId(), technician.getEmployeeId(), technician.getAssignedArea(), technician.getSpecialization(), technician.getAvailabilityStatus(), workload, failed.isEmpty(), List.copyOf(failed), List.copyOf(warnings), score);
    }
    private static String normalize(String value) { return value == null ? "" : value.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim(); }
    record Candidate(Long technicianId, String employeeId, String assignedArea, String specialization, String availabilityStatus, long workload, boolean eligible, List<String> failedConditions, List<String> warnings, int score) {}
}
