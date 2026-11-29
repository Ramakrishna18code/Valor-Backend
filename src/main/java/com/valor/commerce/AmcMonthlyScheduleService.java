package com.valor.commerce;

import com.valor.auth.Role;
import com.valor.response.ApiResponse;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Service
@Transactional(readOnly = true)
public class AmcMonthlyScheduleService {
    public record MonthView(String month, String status, LocalDate dueDate, LocalDate visitDate, Long serviceRequestId) {}
    public record ContractView(Long contractId, Long liftId, String liftName, String amcNumber, String plan,
                               LocalDate startDate, LocalDate endDate, List<MonthView> months) {}
    record RequestInfo(Long id, LocalDate requestedDate, String status) {}
    record VisitInfo(Long id, Long serviceRequestId, LocalDate scheduledDate, String status) {}

    private final FinanceAccess access;

    AmcMonthlyScheduleService(FinanceAccess access) {
        this.access = access;
    }

    public List<ContractView> forCustomer() {
        var actor = access.actor();
        if (actor.getRole() != Role.CUSTOMER) throw new AccessDeniedException("Customer access required");
        access.identities.requireActiveCustomerUser(actor);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        var contracts = access.rows("""
                SELECT a.id AS contract_id, a.lift_id, l.name AS lift_name, a.amc_number, a.plan,
                       a.start_date, a.end_date, l.next_maintenance_date
                FROM amc_contracts a
                JOIN lifts l ON l.id = a.lift_id
                JOIN buildings b ON b.id = l.building_id
                JOIN customer_profiles c ON c.id = b.customer_id
                WHERE c.user_id = ? AND a.status = 'ACTIVE'
                  AND a.start_date <= ? AND a.end_date >= ? AND l.is_active = TRUE
                ORDER BY a.end_date, a.id
                """, actor.getId(), today, today);
        List<ContractView> result = new ArrayList<>();
        for (var contract : contracts) {
            Long liftId = number(contract.get("liftId"));
            LocalDate start = (LocalDate) contract.get("startDate");
            LocalDate end = (LocalDate) contract.get("endDate");
            var requestRows = access.rows("""
                    SELECT r.id, r.status, r.preferred_visit_date, r.service_requested_at
                    FROM service_requests r
                    JOIN customer_profiles c ON c.id = r.customer_id
                    WHERE c.user_id = ? AND r.lift_id = ? AND r.service_type = 'ROUTINE_MAINTENANCE'
                      AND COALESCE(r.preferred_visit_date, DATE(r.service_requested_at)) BETWEEN ? AND ?
                    """, actor.getId(), liftId, start, end);
            List<RequestInfo> requests = requestRows.stream().map(row -> new RequestInfo(
                    number(row.get("id")),
                    row.get("preferredVisitDate") instanceof LocalDate date ? date
                            : ((LocalDateTime) row.get("serviceRequestedAt")).toLocalDate(),
                    String.valueOf(row.get("status")))).toList();
            var visitRows = access.rows("""
                    SELECT v.id, v.service_request_id, v.scheduled_date,
                           CASE WHEN r.status = 'CANCELLED' THEN 'CANCELLED' ELSE v.status END AS status
                    FROM service_visits v
                    JOIN service_requests r ON r.id = v.service_request_id
                    JOIN customer_profiles c ON c.id = r.customer_id
                    WHERE c.user_id = ? AND r.lift_id = ? AND r.service_type = 'ROUTINE_MAINTENANCE'
                      AND v.scheduled_date BETWEEN ? AND ?
                    """, actor.getId(), liftId, start, end);
            List<VisitInfo> visits = visitRows.stream().map(row -> new VisitInfo(
                    number(row.get("id")), number(row.get("serviceRequestId")),
                    (LocalDate) row.get("scheduledDate"), String.valueOf(row.get("status")))).toList();
            LocalDate due = (LocalDate) contract.get("nextMaintenanceDate");
            List<MonthView> months = new ArrayList<>();
            for (YearMonth month = YearMonth.from(start);
                 !month.isAfter(YearMonth.from(end)) && months.size() < 120;
                 month = month.plusMonths(1)) {
                months.add(monthFor(month, requests, visits,
                        due != null && !due.isBefore(start) && !due.isAfter(end) ? due : null, today));
            }
            result.add(new ContractView(number(contract.get("contractId")), liftId,
                    String.valueOf(contract.get("liftName")), String.valueOf(contract.get("amcNumber")),
                    String.valueOf(contract.get("plan")), start, end, months));
        }
        return result;
    }

    static MonthView monthFor(YearMonth month, List<RequestInfo> requests, List<VisitInfo> visits,
                              LocalDate nextMaintenanceDate, LocalDate today) {
        LocalDate due = nextMaintenanceDate != null && YearMonth.from(nextMaintenanceDate).equals(month)
                ? nextMaintenanceDate : null;
        var visit = visits.stream().filter(row -> YearMonth.from(row.scheduledDate()).equals(month))
                .max(Comparator.comparingInt((VisitInfo row) -> visitPriority(row.status()))
                        .thenComparing(VisitInfo::scheduledDate).thenComparing(VisitInfo::id));
        if (visit.isPresent()) {
            var row = visit.get();
            return new MonthView(month.toString(), row.status(), due, row.scheduledDate(), row.serviceRequestId());
        }
        var request = requests.stream().filter(row -> YearMonth.from(row.requestedDate()).equals(month))
                .max(Comparator.comparingInt((RequestInfo row) -> requestPriority(row.status()))
                        .thenComparing(RequestInfo::id));
        if (request.isPresent()) {
            var row = request.get();
            String status = "CANCELLED".equals(row.status()) ? "CANCELLED"
                    : "COMPLETED".equals(row.status()) ? "NO_VISIT_RECORDED" : "AWAITING_SCHEDULING";
            return new MonthView(month.toString(), status, due, null, row.id());
        }
        String status = due != null ? (due.isBefore(today) ? "OVERDUE" : "DUE")
                : month.isBefore(YearMonth.from(today)) ? "NO_VISIT_RECORDED" : "NOT_SCHEDULED";
        return new MonthView(month.toString(), status, due, null, null);
    }

    private static int visitPriority(String status) {
        return switch (status) {
            case "COMPLETED" -> 4;
            case "IN_PROGRESS" -> 3;
            case "SCHEDULED" -> 2;
            default -> 1;
        };
    }

    private static int requestPriority(String status) {
        return switch (status) {
            case "CANCELLED" -> 0;
            case "COMPLETED" -> 1;
            default -> 2;
        };
    }

    private static Long number(Object value) {
        return ((Number) value).longValue();
    }
}

@RestController
@RequestMapping("/api/v1/customers/me")
class AmcMonthlyScheduleController {
    private final AmcMonthlyScheduleService schedules;

    AmcMonthlyScheduleController(AmcMonthlyScheduleService schedules) {
        this.schedules = schedules;
    }

    @GetMapping("/amc-months")
    ApiResponse<List<AmcMonthlyScheduleService.ContractView>> months() {
        return ApiResponse.success("AMC monthly status", schedules.forCustomer(), 200);
    }
}
