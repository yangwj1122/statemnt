package com.bairuihe.commission.domain;

import java.math.BigDecimal;

public final class CommissionConstants {

    private CommissionConstants() {}

    public static final String DOC_STANDARD_SALES = "标准销售订单";
    public static final String DOC_RETURN = "退货订单";

    public static final String POS_SALES_DIRECTOR = "销售总监/经理";
    public static final String POS_SALES_ENGINEER = "销售工程师";

    public static final String CFG_FIRST_ORDER_WITHIN_MONTHS = "first_order_within_months";
    /** config_table 中可能出现的别名 */
    public static final String CFG_NEW_CUSTOMER_WITHIN_MONTHS = "new_customer_within_months";

    public static final String CFG_REORDER_AFTER_YEARS = "reorder_after_years";
    public static final String CFG_REPURCHASE_WITHIN_YEARS = "repurchase_within_years";
    public static final String CFG_COMMISSION_EFFECTIVE_THRESHOLD = "commission_effective_threshold";
    public static final String CFG_EXCESS_COMMISSION_RATE = "excess_commission_rate";
    /** 单价相对市售「高价」门槛：市售×(1+本项/100)，默认 15 即高于市售 15% 部分参与高价提成/基数扣减第 3 步 */
    public static final String CFG_EXCESS_PRICE_THRESHOLD_PERCENT = "excess_price_threshold_percent";
    /**
     * 高价提成对锁定阶梯提成的影响：add/加（默认）、deduct/扣、none/不变。
     * 可与 excess_commission_rate 搭配；具体语义见 MonthlyCommissionGenerateService。
     */
    public static final String CFG_EXCESS_COMMISSION_EFFECT = "excess_commission_effect";
    public static final String CFG_DISCOUNT_THRESHOLD_1 = "discount_threshold_1";
    public static final String CFG_DEDUCTION_THRESHOLD_1 = "deduction_threshold_1";

    public static final String CFG_DEDUCTION_RATE_1 = "deduction_rate_1";
    public static final String CFG_DISCOUNT_THRESHOLD_2 = "discount_threshold_2";
    public static final String CFG_DEDUCTION_THRESHOLD_2 = "deduction_threshold_2";
    public static final String CFG_NEW_ORDER_MIN_AMOUNT = "new_order_min_amount";
    public static final String CFG_NEW_CUSTOMER_AMOUNT = "new_customer_amount";
    public static final String CFG_NEW_ORDER_REWARD = "new_order_reward_per_customer";
    public static final String CFG_SALES_ENGINEER_MONTHLY_TARGET = "sales_engineer_monthly_target";
    public static final String CFG_SALES_ENGINEER_REWARD = "sales_engineer_reward";
    public static final String CFG_SALES_MANAGER_MONTHLY_TARGET = "sales_manager_monthly_target";
    public static final String CFG_SALES_MANAGER_REWARD = "sales_manager_reward";

    public static final BigDecimal HUNDRED = new BigDecimal("100");
    public static final BigDecimal TEN_THOUSAND = new BigDecimal("10000");
}
