package com.valor.workflow;

import com.valor.auth.TechnicianProfile;
import com.valor.workflow.ServiceRequest;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

enum InspectionPackageState { DRAFT, SUBMITTED }

@Entity(name = "InspectionPackage")
@Table(name = "inspection_packages")
class InspectionPackage {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "service_request_id", nullable = false) ServiceRequest request;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "technician_profile_id", nullable = false) TechnicianProfile technician;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) InspectionPackageState state = InspectionPackageState.DRAFT;
    @Column(nullable = false) int versionNumber = 1;
    @Column(nullable = false) boolean active = true;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "previous_package_id") InspectionPackage previousPackage;
    @Version @Column(nullable = false) long lockVersion;
    @Column(name = "inspection_json", nullable = false, columnDefinition = "LONGTEXT") String inspectionJson = "{}";
    @Column(name = "additional_work_json", nullable = false, columnDefinition = "LONGTEXT") String additionalWorkJson = "{}";
    @Column(name = "additional_team_json", nullable = false, columnDefinition = "LONGTEXT") String additionalTeamJson = "{}";
    @Column(name = "submitted_at") LocalDateTime submittedAt;
    @Column(name = "submission_key", length = 120) String submissionKey;
    @Column(name = "created_at", nullable = false) LocalDateTime createdAt;
    @Column(name = "updated_at", nullable = false) LocalDateTime updatedAt;
    @PrePersist void create() { createdAt = updatedAt = LocalDateTime.now(); }
    @PreUpdate void update() { updatedAt = LocalDateTime.now(); }
}

interface InspectionPackageRepository extends JpaRepository<InspectionPackage, Long> {
    Optional<InspectionPackage> findFirstByRequestIdAndActiveTrue(Long requestId);
    List<InspectionPackage> findByRequestIdOrderByVersionNumberDesc(Long requestId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from InspectionPackage p where p.request.id=:requestId")
    Optional<InspectionPackage> lockByRequestId(@Param("requestId") Long requestId);
    @Query("select p from InspectionPackage p where p.request.id=:requestId and p.active=true")
    Optional<InspectionPackage> lockActiveByRequestId(@Param("requestId") Long requestId);
}

@Entity(name = "InspectionCorrectionRequest")
@Table(name = "inspection_correction_requests")
class InspectionCorrectionRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "package_id", nullable = false) InspectionPackage packageVersion;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "requested_by_user_id", nullable = false) com.valor.auth.User requestedBy;
    @Column(nullable = false, length = 1000) String reason;
    @Column(nullable = false, length = 20) String status = "OPEN";
    @Column(nullable = false) LocalDateTime createdAt;
    @PrePersist void create() { createdAt = LocalDateTime.now(); }
}

interface InspectionCorrectionRepository extends JpaRepository<InspectionCorrectionRequest, Long> {
    boolean existsByPackageVersionIdAndStatus(Long packageId, String status);
    List<InspectionCorrectionRequest> findByPackageVersionRequestIdOrderByCreatedAtDesc(Long requestId);
}
