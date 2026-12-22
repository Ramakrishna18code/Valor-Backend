package com.valor.commerce;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.FutureOrPresent;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

final class ServiceQuotationDtos {
    private ServiceQuotationDtos() {}

    record Create(
            @Size(max = 80) String pricingCode,
            @Size(max = 500) String description,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal subtotal,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal taxAmount,
            @Pattern(regexp = "[A-Za-z]{3}") String currency,
            @FutureOrPresent LocalDate validUntil,
            @Size(min = 1, max = 50) List<@Valid LineItemCreate> items
    ) implements CommerceDtos.StrictInput {}

    record LineItemCreate(
            @Size(max = 80) String pricingCode,
            @Size(max = 500) String description,
            @NotNull @jakarta.validation.constraints.Positive @jakarta.validation.constraints.Max(1000) Integer quantity,
            @Digits(integer = 10, fraction = 2) BigDecimal unitAmount,
            @Pattern(regexp = "VISIT|LABOUR|PARTS") String coverageScope,
            @Pattern(regexp = "CATALOGUE|MANUAL") String pricingMode,
            @Size(max=160) String categoryLabel,
            @Size(max=160) String subcategoryLabel,
            @jakarta.validation.constraints.PositiveOrZero Integer displayOrder
    ) implements CommerceDtos.StrictInput {
        LineItemCreate(String pricingCode,String description,Integer quantity,BigDecimal unitAmount){this(pricingCode,description,quantity,unitAmount,null,"CATALOGUE",null,null,0);}
        LineItemCreate(String pricingCode,String description,Integer quantity,BigDecimal unitAmount,String coverageScope){this(pricingCode,description,quantity,unitAmount,coverageScope,"CATALOGUE",null,null,0);}
    }

    record LineItemView(String pricingCode, String description, int quantity, BigDecimal unitAmount, BigDecimal lineAmount, String coverageScope,
                        String pricingMode, String categoryLabel, String subcategoryLabel, int displayOrder,
                        BigDecimal listedUnitAmount, BigDecimal listedLineAmount, BigDecimal coveredAmount,
                        BigDecimal payableAmount, String coverageOutcome) {
        LineItemView(String pricingCode, String description, int quantity, BigDecimal unitAmount, BigDecimal lineAmount, String coverageScope) {
            this(pricingCode, description, quantity, unitAmount, lineAmount, coverageScope, "CATALOGUE", null, null, 0,
                    unitAmount, lineAmount, BigDecimal.ZERO, lineAmount, null);
        }
    }

    record GroupView(Long id, String categoryLabel, String subcategoryLabel, int displayOrder, List<LineItemView> items) {}

    record Decision(@NotNull ServiceQuotationDecision decision) implements CommerceDtos.StrictInput {}
    record Revision(@NotNull @Valid Create quotation,@NotBlank @Size(max=1000) String reason) implements CommerceDtos.StrictInput {}
    record Milestone(@NotBlank @Size(max=120) String label,@NotBlank String dueCondition,LocalDate dueDate,
                     @NotNull @DecimalMin("0.01") @Digits(integer=10,fraction=2) BigDecimal amount) {}
    record Plan(@NotNull @Size(min=1,max=12) List<@Valid Milestone> milestones) {}

    enum ServiceQuotationDecision {
        ACCEPT,
        DECLINE
    }

    record View(
            Long id,
            String quotationNumber,
            Long serviceRequestId,
            String serviceName,
            String pricingCode,
            String description,
            BigDecimal subtotal,
            BigDecimal taxAmount,
            BigDecimal totalAmount,
            String currency,
            ServiceQuotationStatus status,
            LocalDate validUntil,
            LocalDateTime respondedAt,
            Long invoiceId,
            List<LineItemView> items,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            int versionNumber,Long supersedesQuotationId,String revisionKind,String releaseStatus,String revisionReason,String approvedTermsHash,
            BigDecimal listedSubtotal, BigDecimal coveredAmount, BigDecimal payableSubtotal, BigDecimal payableTotal,
            String financialStatus, List<GroupView> groups, Long inspectionPackageId, Integer inspectionPackageVersion
    ) {
        View(Long id,String quotationNumber,Long serviceRequestId,String serviceName,String pricingCode,String description,
             BigDecimal subtotal,BigDecimal taxAmount,BigDecimal totalAmount,String currency,ServiceQuotationStatus status,
             LocalDate validUntil,LocalDateTime respondedAt,Long invoiceId,List<LineItemView> items,LocalDateTime createdAt,
             LocalDateTime updatedAt,int versionNumber,Long supersedesQuotationId,String revisionKind,String releaseStatus,
             String revisionReason,String approvedTermsHash) {
            this(id,quotationNumber,serviceRequestId,serviceName,pricingCode,description,subtotal,taxAmount,totalAmount,currency,status,
                    validUntil,respondedAt,invoiceId,items,createdAt,updatedAt,versionNumber,supersedesQuotationId,revisionKind,
                    releaseStatus,revisionReason,approvedTermsHash,subtotal,BigDecimal.ZERO,subtotal,totalAmount,
                    totalAmount.signum()==0?"COVERED_ONLY":"CUSTOMER_PAYABLE",List.of(),null,null);
        }
    }
}
