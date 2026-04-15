package com.bairuihe.commission.domain;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * 与 {@code sales_order.month} 字段格式一致：{@code 2025年12月}（月份不补零）。
 */
public final class CommissionMonth {

    private CommissionMonth() {}

    public static String label(int year, int month) {
        return year + "年" + month + "月";
    }

    public static LocalDate firstDay(int year, int month) {
        return YearMonth.of(year, month).atDay(1);
    }

    public static LocalDate lastDay(int year, int month) {
        return YearMonth.of(year, month).atEndOfMonth();
    }
}
