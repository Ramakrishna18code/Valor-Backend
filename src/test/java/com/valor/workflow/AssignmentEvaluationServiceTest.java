package com.valor.workflow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.valor.auth.TechnicianProfile;
import com.valor.assets.Building;
import com.valor.assets.Lift;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AssignmentEvaluationServiceTest {
    private final AutoAssignTechnicianRepository technicians = mock(AutoAssignTechnicianRepository.class);
    private final AssignmentRepository assignments = mock(AssignmentRepository.class);
    private final AssignmentEvaluationService service = new AssignmentEvaluationService(technicians, assignments);

    @Test
    void confirmedUnavailableTechnicianCannotBeOverridden() {
        ServiceRequest request = request("ROUTINE_MAINTENANCE", "Bengaluru");
        TechnicianProfile technician = technician(1L, "ROUTINE_MAINTENANCE", "Bengaluru", "OFF_DUTY");
        when(assignments.activeCount(1L)).thenReturn(0L);

        var candidate = service.evaluate(request, technician, Set.of(AssignmentEvaluationService.AREA, AssignmentEvaluationService.WORKLOAD));

        assertFalse(candidate.eligible());
        assertTrue(candidate.failedConditions().contains("AVAILABILITY"));
    }

    @Test
    void areaOverrideConvertsOnlyThePermittedSoftFailure() {
        ServiceRequest request = request("ROUTINE_MAINTENANCE", "Bengaluru");
        TechnicianProfile technician = technician(2L, "ROUTINE_MAINTENANCE", "Mysuru", "AVAILABLE");
        when(assignments.activeCount(2L)).thenReturn(0L);

        var normal = service.evaluate(request, technician, Set.of());
        var overridden = service.evaluate(request, technician, Set.of(AssignmentEvaluationService.AREA));

        assertFalse(normal.eligible());
        assertTrue(overridden.eligible());
        assertTrue(overridden.warnings().stream().anyMatch(value -> value.contains("service area")));
    }

    @Test
    void rankingIsDeterministicByScoreThenTechnicianId() {
        ServiceRequest request = request("ROUTINE_MAINTENANCE", "Bengaluru");
        TechnicianProfile first = technician(20L, "ROUTINE_MAINTENANCE", "Bengaluru", "AVAILABLE");
        TechnicianProfile second = technician(10L, "ROUTINE_MAINTENANCE", "Bengaluru", "AVAILABLE");
        when(technicians.availableTechnicians()).thenReturn(List.of(first, second));
        when(assignments.activeCount(anyLong())).thenReturn(0L);

        var candidates = service.evaluate(request, Set.of(), true);

        assertEquals(List.of(10L, 20L), candidates.stream().map(AssignmentEvaluationService.Candidate::technicianId).toList());
    }

    @Test
    void missingAvailabilityIsNotTreatedAsAvailable() {
        ServiceRequest request = request("ROUTINE_MAINTENANCE", "Bengaluru");
        TechnicianProfile technician = technician(3L, "ROUTINE_MAINTENANCE", "Bengaluru", null);
        when(assignments.activeCount(3L)).thenReturn(0L);

        var candidate = service.evaluate(request, technician, Set.of());

        assertFalse(candidate.eligible());
        assertTrue(candidate.failedConditions().contains("AVAILABILITY"));
    }

    private static ServiceRequest request(String type, String city) {
        ServiceRequest request = mock(ServiceRequest.class);
        when(request.getServiceType()).thenReturn(WorkflowServiceType.valueOf(type));
        when(request.getIssueCategory()).thenReturn(null);
        Building building = mock(Building.class);
        when(building.getCity()).thenReturn(city);
        Lift lift = mock(Lift.class);
        when(lift.getBuilding()).thenReturn(building);
        when(request.getLift()).thenReturn(lift);
        return request;
    }

    private static TechnicianProfile technician(Long id, String specialization, String area, String availability) {
        TechnicianProfile technician = mock(TechnicianProfile.class);
        when(technician.getId()).thenReturn(id);
        when(technician.getSpecialization()).thenReturn(specialization);
        when(technician.getAssignedArea()).thenReturn(area);
        when(technician.getAvailabilityStatus()).thenReturn(availability);
        return technician;
    }
}
