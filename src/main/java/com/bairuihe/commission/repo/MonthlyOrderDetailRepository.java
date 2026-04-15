package com.bairuihe.commission.repo;

import com.bairuihe.commission.domain.MonthlyOrderDetailEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface MonthlyOrderDetailRepository extends JpaRepository<MonthlyOrderDetailEntity, Long> {

    /** 与库字段 {@code month} 一致，例如 2025年12月 */
    List<MonthlyOrderDetailEntity> findByMonthOrderByIdAsc(String month);

    List<MonthlyOrderDetailEntity> findByDocumentTypeOrderByCustomerCodeAscOrderDateAscIdAsc(String documentType);

    @Query("select distinct o.customerCode from MonthlyOrderDetailEntity o where o.month = :month")
    List<String> findDistinctCustomerCodes(@Param("month") String month);
}
