package com.bairuihe.commission.web;

import com.bairuihe.commission.domain.MonthlyCommissionDetailEntity;
import com.bairuihe.commission.repo.MonthlyCommissionDetailRepository;
import com.bairuihe.commission.service.MonthlyCommissionGenerateService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 提成明细 HTTP 接口：触发重算与查询结果表。
 */
@RestController
@RequestMapping("/api/commission")
@RequiredArgsConstructor
@Validated
public class CommissionController {

    private static final Logger log = LoggerFactory.getLogger(CommissionController.class);

    private final MonthlyCommissionGenerateService generateService;
    private final MonthlyCommissionDetailRepository detailRepository;

    /**
     * 重新生成指定年月的提成明细（对应页面「重新生成提成明细」）。
     * 内部会删旧插新，耗时与订单行数成正比。
     */
    @PostMapping("/regenerate")
    public RegenerateResponse regenerate(
            @RequestParam @Min(2000) @Max(2100) int year,
            @RequestParam @Min(1) @Max(12) int month) {
        log.info("API 请求重新生成提成明细 year={} month={}", year, month);
        long t0 = System.currentTimeMillis();
        int rows = generateService.regenerate(year, month);
        log.info("API 提成明细生成完成 year={} month={} 写入行数={} 耗时={}ms",
                year, month, rows, System.currentTimeMillis() - t0);
        return new RegenerateResponse(year, month, rows);
    }

    /**
     * 按年月查询已落库的提成明细（只读）。
     */
    @GetMapping("/details")
    public List<MonthlyCommissionDetailEntity> list(
            @RequestParam @Min(2000) @Max(2100) int year,
            @RequestParam @Min(1) @Max(12) int month) {
        log.debug("API 查询提成明细 year={} month={}", year, month);
        List<MonthlyCommissionDetailEntity> list =
                detailRepository.findByStatYearAndStatMonthOrderBySerialNumberAsc(year, month);
        log.info("API 查询提成明细 year={} month={} 返回条数={}", year, month, list.size());
        return list;
    }

    public record RegenerateResponse(int year, int month, int rowsWritten) {}
}
