package com.bairuihe.commission.repo;

import com.bairuihe.commission.domain.MonthlyCollectionDetailEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface MonthlyCollectionDetailRepository extends JpaRepository<MonthlyCollectionDetailEntity, Long> {

    /** 按实际回款日落在 [start, end] 闭区间内筛选当月回款记录 */
    @Query("SELECT c FROM MonthlyCollectionDetailEntity c WHERE c.actualDate IS NOT NULL "
            + "AND c.actualDate >= :start AND c.actualDate <= :end ORDER BY c.id ASC")
    List<MonthlyCollectionDetailEntity> findByActualDateBetween(
            @Param("start") LocalDate start, @Param("end") LocalDate end);
}
