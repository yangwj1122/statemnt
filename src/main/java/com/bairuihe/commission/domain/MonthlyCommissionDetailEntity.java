package com.bairuihe.commission.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 月度业绩提成结算结果，表 {@code sales_performance_commission}。
 * <p>需含 {@code stat_year}、{@code stat_month}，否则无法按统计月删除/查询；见 {@code schema/alter_sales_performance_commission_stat_ym.sql}。</p>
 */
@Entity
@Table(name = "sales_performance_commission")
@Getter
@Setter
public class MonthlyCommissionDetailEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "stat_year", nullable = false)
    private Integer statYear;

    @Column(name = "stat_month", nullable = false)
    private Integer statMonth;

    @Column(name = "serial_number", nullable = false)
    private Integer serialNumber;

    @Column(name = "salesman", nullable = false, length = 50)
    private String salesman;

    @Column(name = "document_type", nullable = false, length = 50)
    private String documentType;

    @Column(name = "document_date", nullable = false)
    private LocalDate documentDate;

    @Column(name = "order_no", nullable = false, length = 50)
    private String orderNo;

    @Column(name = "customer_name", nullable = false, length = 100)
    private String customerName;

    @Column(name = "new_old_customer", nullable = false, length = 20)
    private String newOldCustomer;

    @Column(name = "material_code", length = 50)
    private String materialCode;

    @Column(name = "spec_model", length = 100)
    private String specModel;

    @Column(name = "quantity", nullable = false, precision = 10, scale = 2)
    private BigDecimal quantity;

    @Column(name = "tax_unit_price", precision = 12, scale = 2)
    private BigDecimal taxUnitPrice;

    @Column(name = "order_tax_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal orderTaxAmount;

    /** 阶梯比例锁定部分（不含高价加提），对应业务「基础提成」基数 */
    @Column(name = "base_amount", precision = 12, scale = 2)
    private BigDecimal baseAmount;

    @Column(name = "rebate_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal rebateAmount;

    @Column(name = "untaxed_performance", nullable = false, precision = 12, scale = 2)
    private BigDecimal untaxedPerformance;

    @Column(name = "market_price", precision = 12, scale = 2)
    private BigDecimal marketPrice;

    @Column(name = "minimum_price", precision = 12, scale = 2)
    private BigDecimal minimumPrice;

    @Column(name = "price_excess_ratio", precision = 5, scale = 2)
    private BigDecimal priceExcessRatio;

    @Column(name = "excess_commission_amount", precision = 12, scale = 2)
    private BigDecimal excessCommissionAmount;

    @Column(name = "new_order_bonus", precision = 12, scale = 2)
    private BigDecimal newOrderBonus;

    @Column(name = "payment_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal paymentAmount;

    @Column(name = "payment_time")
    private LocalDate paymentTime;

    @Column(name = "payment_ratio", nullable = false, precision = 12, scale = 2)
    private BigDecimal paymentRatio;

    /** 最终实发提成（元） */
    @Column(name = "commission_calculation", precision = 12, scale = 2)
    private BigDecimal commissionCalculation;

    @Column(name = "commission_result", length = 20)
    private String commissionResult;

    @Column(name = "remark", length = 255)
    private String remark;
}
