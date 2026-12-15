package com.valor.commerce;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Entity(name = "ServiceQuotationItem")
@Table(name = "service_quotation_items")
@Getter
@Setter
class ServiceQuotationItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "quotation_id", nullable = false)
    private ServiceQuotation quotation;

    @Column(name = "line_number", nullable = false)
    private int lineNumber;

    @Column(name = "pricing_code", nullable = false, length = 80)
    private String pricingCode;

    @Column(name = "coverage_scope", length = 20)
    private String coverageScope;

    @Column(nullable = false, length = 500)
    private String description;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "unit_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitAmount;

    @Column(name = "line_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal lineAmount;

    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="group_id")
    private ServiceQuotationGroup group;
    @Column(name="display_order",nullable=false) private int displayOrder;
    @Column(name="pricing_mode",nullable=false,length=16) private String pricingMode="CATALOGUE";
    @Column(name="listed_unit_amount",precision=12,scale=2) private BigDecimal listedUnitAmount;
    @Column(name="listed_line_amount",precision=12,scale=2) private BigDecimal listedLineAmount;
    @Column(name="covered_amount",nullable=false,precision=12,scale=2) private BigDecimal coveredAmount=BigDecimal.ZERO;
    @Column(name="payable_amount",precision=12,scale=2) private BigDecimal payableAmount;
}
