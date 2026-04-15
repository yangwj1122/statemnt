package com.bairuihe.commission.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 表 {@code commission_tier_rule} 中多类规则共用一行结构：逾期天数区间、部门/小组超额提成等。
 * <p>业务员提成里的「逾期扣减」只取 {@link #description} 含「逾期」字样的行（与负责人阶梯区分）。</p>
 */
@Entity
@Table(name = "commission_tier_rule")
@Getter
@Setter
public class OverdueDeductionRuleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 区间起点（逾期天数，或超额销售额，依业务行含义） */
    @Column(name = "range_start", precision = 19, scale = 4)
    private BigDecimal rangeStart;

    @Column(name = "range_end", precision = 19, scale = 4)
    private BigDecimal rangeEnd;

    /** 逾期场景：表示扣减提成比例（%）；负责人场景：表示提成比例 */
    @Column(name = "commission_rate", precision = 19, scale = 4)
    private BigDecimal commissionRate;

    @Column(name = "quick_deduction", precision = 19, scale = 4)
    private BigDecimal quickDeduction;

    @Column(name = "description", length = 512)
    private String description;
}
