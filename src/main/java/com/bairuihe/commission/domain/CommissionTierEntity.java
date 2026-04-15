package com.bairuihe.commission.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 岗位提成阶梯（起算额万 + 业绩区间万 + 新老客户比例），表 {@code sales_commission_config}。
 */
@Entity
@Table(name = "sales_commission_config")
@Getter
@Setter
public class CommissionTierEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "position", length = 64, nullable = false)
    private String position;

    /** 个人业绩起算基数（万） */
    @Column(name = "base_amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal baseAmount;

    /** 剔除起算额后的盈余区间起点（万），含该点 */
    @Column(name = "range_start", precision = 19, scale = 4, nullable = false)
    private BigDecimal rangeStart;

    /** 区间终点（万），null 表示无上界 */
    @Column(name = "range_end", precision = 19, scale = 4)
    private BigDecimal rangeEnd;

    @Column(name = "old_customer_rate", precision = 19, scale = 4, nullable = false)
    private BigDecimal oldCustomerRate;

    @Column(name = "new_customer_rate", precision = 19, scale = 4, nullable = false)
    private BigDecimal newCustomerRate;
}
