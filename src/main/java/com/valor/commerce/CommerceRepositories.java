package com.valor.commerce;

import com.valor.assets.*;
import com.valor.auth.*;
import com.valor.workflow.*;
import java.util.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface PaymentRecordRepository extends JpaRepository<PaymentRecord, Long> {
    Page<PaymentRecord> findByCustomerId(Long customerId, Pageable pageable);
    Page<PaymentRecord> findByStatus(PaymentStatus status, Pageable pageable);
    Page<PaymentRecord> findByCustomerIdAndStatus(Long customerId, PaymentStatus status, Pageable pageable);
    @Query("select p from PaymentRecord p left join p.invoice i where p.serviceRequest.id=:serviceRequestId or i.serviceRequest.id=:serviceRequestId")
    Page<PaymentRecord> findForServiceRequest(@Param("serviceRequestId") Long serviceRequestId, Pageable pageable);
    @Query("select p from PaymentRecord p left join p.invoice i where (p.serviceRequest.id=:serviceRequestId or i.serviceRequest.id=:serviceRequestId) and p.status=:status")
    Page<PaymentRecord> findForServiceRequestAndStatus(@Param("serviceRequestId") Long serviceRequestId, @Param("status") PaymentStatus status, Pageable pageable);
    @Query("select p from PaymentRecord p left join p.invoice i where p.customer.id=:customerId and (p.serviceRequest.id=:serviceRequestId or i.serviceRequest.id=:serviceRequestId)")
    Page<PaymentRecord> findForCustomerServiceRequest(@Param("customerId") Long customerId, @Param("serviceRequestId") Long serviceRequestId, Pageable pageable);
    @Query("select p from PaymentRecord p left join p.invoice i where p.customer.id=:customerId and (p.serviceRequest.id=:serviceRequestId or i.serviceRequest.id=:serviceRequestId) and p.status=:status")
    Page<PaymentRecord> findForCustomerServiceRequestAndStatus(@Param("customerId") Long customerId, @Param("serviceRequestId") Long serviceRequestId, @Param("status") PaymentStatus status, Pageable pageable);
    Optional<PaymentRecord> findFirstByCustomerIdAndPurposeAndStatusInOrderByCreatedAtDesc(Long customerId, PaymentPurpose purpose, Collection<PaymentStatus> statuses);
    List<PaymentRecord> findByIdGreaterThanOrderByIdAsc(Long id, Pageable pageable);
    Optional<PaymentRecord> findByInvoiceIdAndStatusIn(Long invoiceId, Collection<PaymentStatus> statuses);
    List<PaymentRecord> findByInvoiceIdOrderByCreatedAtDescIdDesc(Long invoiceId);
    Optional<PaymentRecord> findFirstByServiceRequestIdOrderByCreatedAtDesc(Long serviceRequestId);
    Optional<PaymentRecord> findByRazorpayOrderId(String razorpayOrderId);
    Optional<PaymentRecord> findByRazorpayPaymentId(String razorpayPaymentId);
    @Query("select coalesce(sum(p.amount),0) from PaymentRecord p where p.invoice.id=:invoiceId and p.status in :statuses")
    java.math.BigDecimal sumCollectedForInvoice(@Param("invoiceId") Long invoiceId, @Param("statuses") Collection<PaymentStatus> statuses);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PaymentRecord p where p.id=:id")
    Optional<PaymentRecord> lockById(@Param("id") Long id);
}
interface AmcPurchaseOrderRepository extends JpaRepository<AmcPurchaseOrder, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from AmcPurchaseOrder p join fetch p.payment where p.payment.id=:paymentId")
    Optional<AmcPurchaseOrder> lockByPaymentId(@Param("paymentId") Long paymentId);
    Optional<AmcPurchaseOrder> findFirstByLiftIdAndStatusOrderByCreatedAtDescIdDesc(Long liftId, AmcPurchaseStatus status);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from AmcPurchaseOrder p where p.id=:id")
    Optional<AmcPurchaseOrder> lockById(@Param("id") Long id);
}
interface WalletAccountRepository extends JpaRepository<WalletAccount, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WalletAccount w where w.customer.id=:customerId")
    Optional<WalletAccount> lockByCustomerId(@Param("customerId") Long customerId);
}
interface WalletTransactionRepository extends JpaRepository<WalletTransaction, Long> {
    Page<WalletTransaction> findByCustomerIdOrderByCreatedAtDescIdDesc(Long customerId, Pageable pageable);
    boolean existsByReference(String reference);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from WalletTransaction t where t.payment.id=:paymentId and t.type=:type")
    Optional<WalletTransaction> lockByPaymentIdAndType(@Param("paymentId") Long paymentId, @Param("type") WalletTransactionType type);
}
interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    Page<Invoice> findByCustomerId(Long customerId, Pageable pageable);
    Page<Invoice> findByServiceRequestIsNotNull(Pageable pageable);
    Optional<Invoice> findFirstByServiceRequestIdOrderByCreatedAtDesc(Long serviceRequestId);
    @Query("select i from Invoice i join fetch i.customer c join fetch c.user u where i.dueDate is not null and i.dueDate between :from and :to and i.status not in :excluded order by i.dueDate asc, i.id asc")
    List<Invoice> findCollectibleDueBetween(@Param("from") java.time.LocalDate from, @Param("to") java.time.LocalDate to,
            @Param("excluded") Collection<InvoiceStatus> excluded, Pageable pageable);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.id=:id")
    Optional<Invoice> lockById(@Param("id") Long id);
}
interface SupportTicketRepository extends JpaRepository<SupportTicket, Long> {
    Page<SupportTicket> findByCreatedById(Long userId, Pageable pageable);
    Page<SupportTicket> findByServiceRequestId(Long serviceRequestId, Pageable pageable);
    Page<SupportTicket> findByServiceRequestIdAndCreatedById(Long serviceRequestId, Long userId, Pageable pageable);
}
interface AmcRenewalRequestRepository extends JpaRepository<AmcRenewalRequest, Long> {
    Page<AmcRenewalRequest> findByCustomerId(Long customerId, Pageable pageable);
    boolean existsByContractIdAndStatusIn(Long contractId, Collection<RenewalRequestStatus> statuses);
    Optional<AmcRenewalRequest> findFirstByPaymentIdAndStatusIn(Long paymentId, Collection<RenewalRequestStatus> statuses);
    Optional<AmcRenewalRequest> findFirstByInvoiceIdAndStatusIn(Long invoiceId, Collection<RenewalRequestStatus> statuses);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from AmcRenewalRequest r join fetch r.contract c join fetch r.customer where r.id=:id")
    Optional<AmcRenewalRequest> lockById(@Param("id") Long id);
}
interface AssetDocumentRepository extends JpaRepository<AssetDocument, Long> {
    List<AssetDocument> findByOwnerTypeAndOwnerIdOrderByCreatedAtAscIdAsc(AssetDocumentOwnerType ownerType, Long ownerId);
}
interface PaymentRefundRepository extends JpaRepository<PaymentRefund, Long> {
    List<PaymentRefund> findByPaymentIdOrderByCreatedAtAscIdAsc(Long paymentId);
    Page<PaymentRefund> findByStatus(RefundStatus status, Pageable pageable);
    Optional<PaymentRefund> findByRazorpayRefundId(String razorpayRefundId);
    boolean existsByPaymentIdAndStatusIn(Long paymentId, Collection<RefundStatus> statuses);
    boolean existsByPaymentCustomerIdAndPaymentPurposeAndStatusIn(Long customerId, PaymentPurpose purpose, Collection<RefundStatus> statuses);
    @Query("select coalesce(sum(r.amount),0) from PaymentRefund r where r.payment.invoice.id=:invoiceId and r.status=:status")
    java.math.BigDecimal sumForInvoice(@Param("invoiceId") Long invoiceId, @Param("status") RefundStatus status);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PaymentRefund r where r.id=:id")
    Optional<PaymentRefund> lockById(@Param("id") Long id);
}
interface RazorpayWebhookEventRepository extends JpaRepository<RazorpayWebhookEvent, Long> {
    boolean existsByEventId(String eventId);
}
interface CommerceCustomerRepository extends JpaRepository<CustomerProfile, Long> {
    Optional<CustomerProfile> findByUserId(Long userId);
}
interface CommerceBuildingRepository extends JpaRepository<Building, Long> {
    @Query("select b from Building b join fetch b.customer c join fetch c.user where b.id=:id")
    Optional<Building> withOwner(@Param("id") Long id);
}
interface CommerceLiftRepository extends JpaRepository<Lift, Long> {
    @Query("select l from Lift l join fetch l.building b join fetch b.customer c join fetch c.user where l.id=:id")
    Optional<Lift> withOwner(@Param("id") Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Lift l join fetch l.building b join fetch b.customer c join fetch c.user where l.id=:id")
    Optional<Lift> lockWithOwner(@Param("id") Long id);
}
interface CommerceAmcRepository extends JpaRepository<AmcContract, Long> {
    @Query("select a from AmcContract a join fetch a.lift l join fetch l.building b join fetch b.customer c join fetch c.user where a.id=:id")
    Optional<AmcContract> withOwner(@Param("id") Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AmcContract a join fetch a.lift l join fetch l.building b join fetch b.customer c join fetch c.user where a.id=:id")
    Optional<AmcContract> lockWithOwner(@Param("id") Long id);
    boolean existsByLiftIdAndStatusAndEndDateGreaterThanEqual(Long liftId, AmcStatus status, java.time.LocalDate asOfDate);
    Optional<AmcContract> findFirstByLiftIdAndStatusOrderByEndDateDescIdDesc(Long liftId, AmcStatus status);
}
interface CommerceRequestRepository extends JpaRepository<ServiceRequest, Long> {
    @Query("select r from ServiceRequest r join fetch r.customer c left join fetch r.lift l left join fetch l.building b left join fetch b.customer bc left join fetch bc.user where r.id=:id")
    Optional<ServiceRequest> withOwner(@Param("id") Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ServiceRequest r join fetch r.customer c where r.id=:id")
    Optional<ServiceRequest> lockWithOwner(@Param("id") Long id);
}
interface CommerceAssignmentRepository extends JpaRepository<TechnicianAssignment, Long> {
    boolean existsByRequestIdAndTechnicianUserId(Long requestId, Long userId);
    boolean existsByRequestIdAndTechnicianUserIdAndStatusIn(Long requestId, Long userId, Collection<AssignmentStatus> statuses);
}
interface CommerceReportRepository extends JpaRepository<ServiceReport, Long> {
    Optional<ServiceReport> findByRequestId(Long requestId);
}
