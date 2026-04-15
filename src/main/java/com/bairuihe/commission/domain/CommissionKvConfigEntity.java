package com.bairuihe.commission.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/**
 * 通用键值配置表 {@code config_table}（新客户定义、单价维度、新单奖、突破奖等）。
 */
@Entity
@Table(name = "config_table")
@Getter
@Setter
public class CommissionKvConfigEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "type", length = 128)
    private String type;

    @Column(name = "config_key", length = 128, nullable = false)
    private String configKey;

    @Column(name = "config_value", length = 1024)
    private String configValue;

    @Column(name = "description", length = 512)
    private String description;
}
