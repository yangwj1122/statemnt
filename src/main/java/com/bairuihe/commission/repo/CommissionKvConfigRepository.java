package com.bairuihe.commission.repo;

import com.bairuihe.commission.domain.CommissionKvConfigEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CommissionKvConfigRepository extends JpaRepository<CommissionKvConfigEntity, Long> {

    List<CommissionKvConfigEntity> findAll();
}
