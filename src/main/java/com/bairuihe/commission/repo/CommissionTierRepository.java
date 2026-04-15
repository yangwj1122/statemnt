package com.bairuihe.commission.repo;

import com.bairuihe.commission.domain.CommissionTierEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CommissionTierRepository extends JpaRepository<CommissionTierEntity, Long> {

    List<CommissionTierEntity> findByPositionOrderByRangeStartAsc(String position);
}
