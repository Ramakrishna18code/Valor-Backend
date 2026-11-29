package com.valor.commerce;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AmcMonthlyScheduleServiceTest {
    @Test
    void unscheduledRoutineRequestKeepsItsReferenceAndDoesNotInventAVisit() {
        var request = new AmcMonthlyScheduleService.RequestInfo(42L, LocalDate.of(2026, 11, 24), "PENDING");
        var month = AmcMonthlyScheduleService.monthFor(YearMonth.of(2026, 11), List.of(request),
                List.of(), LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 26));

        assertEquals("AWAITING_SCHEDULING", month.status());
        assertEquals(42L, month.serviceRequestId());
        assertEquals(LocalDate.of(2026, 11, 27), month.dueDate());
        assertNull(month.visitDate());
    }

    @Test
    void completedVisitWinsOverCancelledVisitInTheSameMonth() {
        var visits = List.of(
                new AmcMonthlyScheduleService.VisitInfo(1L, 42L, LocalDate.of(2026, 11, 10), "COMPLETED"),
                new AmcMonthlyScheduleService.VisitInfo(2L, 43L, LocalDate.of(2026, 11, 20), "CANCELLED"));
        var month = AmcMonthlyScheduleService.monthFor(YearMonth.of(2026, 11), List.of(), visits,
                null, LocalDate.of(2026, 11, 26));

        assertEquals("COMPLETED", month.status());
        assertEquals(42L, month.serviceRequestId());
        assertEquals(LocalDate.of(2026, 11, 10), month.visitDate());
    }
}
