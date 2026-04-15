package com.bairuihe.commission.repo;

import com.bairuihe.commission.domain.OverdueDeductionRuleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface OverdueDeductionRuleRepository extends JpaRepository<OverdueDeductionRuleEntity, Long> {

    /** 仅逾期天数扣减规则（与部门负责人/小组负责人阶梯区分） */
    @Query("SELECT r FROM OverdueDeductionRuleEntity r WHERE r.description LIKE '%逾期%' ORDER BY r.id ASC")
    List<OverdueDeductionRuleEntity> findOverdueRules();
}
