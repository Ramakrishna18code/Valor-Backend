package com.valor.workflow;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

@Entity
@Table(name = "technician_assignment_retries")
class AssignmentRetry {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @OneToOne(optional = false, fetch = FetchType.LAZY) @JoinColumn(name = "service_request_id", nullable = false, unique = true) ServiceRequest request;
    @Column(nullable = false) int attempts;
    @Column(name = "next_attempt_at", nullable = false) LocalDateTime nextAttemptAt;
    @Column(name = "last_attempt_at") LocalDateTime lastAttemptAt;
    @Column(name = "last_outcome", length = 500) String lastOutcome;
    @Column(nullable = false, length = 20) String status = "PENDING";

    static AssignmentRetry schedule(ServiceRequest request) {
        AssignmentRetry retry = new AssignmentRetry();
        retry.request = request;
        retry.nextAttemptAt = LocalDateTime.now().plusMinutes(2);
        return retry;
    }
}

interface AssignmentRetryRepository extends JpaRepository<AssignmentRetry, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AssignmentRetry r join fetch r.request q where r.id=:id")
    java.util.Optional<AssignmentRetry> lockById(@Param("id") Long id);
    @Query("select r from AssignmentRetry r where r.status='PENDING' and r.nextAttemptAt<=:now order by r.nextAttemptAt asc, r.id asc")
    java.util.List<AssignmentRetry> due(@Param("now") LocalDateTime now, org.springframework.data.domain.Pageable page);
    java.util.Optional<AssignmentRetry> findByRequestId(Long requestId);
}
