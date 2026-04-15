package com.bairuihe.commission.repo;

import com.bairuihe.commission.domain.MonthlyCommissionDetailEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MonthlyCommissionDetailRepository extends JpaRepository<MonthlyCommissionDetailEntity, Long> {

    void deleteByStatYearAndStatMonth(int statYear, int statMonth);

    List<MonthlyCommissionDetailEntity> findByStatYearAndStatMonthOrderBySerialNumberAsc(int statYear, int statMonth);
}
