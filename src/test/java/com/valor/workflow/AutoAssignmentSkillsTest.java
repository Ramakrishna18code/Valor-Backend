package com.valor.workflow;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AutoAssignmentSkillsTest {
    @Test void matchesHumanSpecialtiesToIssueCodesWithoutAssigningWrongTrade() {
        assertTrue(WorkflowService.matchesSpecialization("DOOR_SYSTEM", "EMERGENCY", "Door systems"));
        assertTrue(WorkflowService.matchesSpecialization("Door Issue, Unusual Noise", "ROUTINE_MAINTENANCE", "Door systems"));
        assertTrue(WorkflowService.matchesSpecialization("CONTROL_PANEL", "BREAKDOWN", "Electrical and Control"));
        assertTrue(WorkflowService.matchesSpecialization("Lift Not Working", "BREAKDOWN", "Traction lifts"));
        assertTrue(WorkflowService.matchesSpecialization("DOOR_SYSTEM", "EMERGENCY", "General maintenance"));
        assertFalse(WorkflowService.matchesSpecialization("DOOR_SYSTEM", "EMERGENCY", "Hydraulic lifts"));
        assertFalse(WorkflowService.matchesSpecialization("CONTROL_PANEL", "BREAKDOWN", "Door systems"));
    }
}
