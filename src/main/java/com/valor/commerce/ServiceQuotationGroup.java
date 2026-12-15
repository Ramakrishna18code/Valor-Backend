package com.valor.commerce;

import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="service_quotation_groups")
@Getter @Setter
class ServiceQuotationGroup {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="quotation_id",nullable=false) ServiceQuotation quotation;
    @Column(name="category_label",nullable=false,length=160) String categoryLabel;
    @Column(name="subcategory_label",nullable=false,length=160) String subcategoryLabel;
    @Column(name="display_order",nullable=false) int displayOrder;
    @OneToMany(mappedBy="group") @OrderBy("displayOrder ASC, id ASC") List<ServiceQuotationItem> items=new ArrayList<>();
}
