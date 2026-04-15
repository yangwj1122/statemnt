package com.bairuihe.commission.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 销售订单表 {@code sales_order}。
 * <p>业务月份字段为字符串 {@code month}，格式与库中一致，例如 {@code 2025年12月}。</p>
 */
@Entity
@Table(name = "sales_order")
@Getter
@Setter
public class MonthlyOrderDetailEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 业务月份，如 2025年12月 */
    @Column(name = "month", length = 32)
    private String month;

    @Column(name = "order_date")
    private LocalDate orderDate;

    @Column(name = "document_type", length = 64)
    private String documentType;

    @Column(name = "order_no", length = 64)
    private String orderNo;

    @Column(name = "customer_code", length = 64)
    private String customerCode;

    @Column(name = "customer_name", length = 256)
    private String customerName;

    @Column(name = "salesperson", length = 64)
    private String salesperson;

    @Column(name = "position", length = 64)
    private String position;

    @Column(name = "tax_rate", length = 32)
    private String taxRate;

    @Column(name = "quantity", precision = 19, scale = 4)
    private BigDecimal quantity;

    @Column(name = "unit_price_tax_included", precision = 19, scale = 4)
    private BigDecimal unitPriceTaxIncluded;

    @Column(name = "order_total_amount_tax_included", precision = 19, scale = 4)
    private BigDecimal totalAmountTaxIncluded;

    @Column(name = "rebate_amount", precision = 19, scale = 4)
    private BigDecimal rebateAmount;

    @Column(name = "untaxed_performance_amount", precision = 19, scale = 4)
    private BigDecimal untaxedPerformanceAmount;

    @Column(name = "market_price", precision = 19, scale = 4)
    private BigDecimal marketPrice;

    @Column(name = "minimum_price", precision = 19, scale = 4)
    private BigDecimal minimumPrice;

    @Column(name = "material_code", length = 128)
    private String materialCode;

    @Column(name = "specification_model", length = 512)
    private String specificationModel;
}
