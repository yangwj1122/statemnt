package com.bairuihe.commission.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 销售回款表 {@code sales_collection}。
 * <p>筛选「当月」数据时按 {@code actual_date} 的年月过滤（与业务统计月一致）。</p>
 */
@Entity
@Table(name = "sales_collection")
@Getter
@Setter
public class MonthlyCollectionDetailEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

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

    /** 应收（含税） */
    @Column(name = "amount_due", precision = 19, scale = 4)
    private BigDecimal amountDue;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "actual_date")
    private LocalDate actualDate;

    @Column(name = "collection_amount", precision = 19, scale = 4)
    private BigDecimal collectionAmount;
}
