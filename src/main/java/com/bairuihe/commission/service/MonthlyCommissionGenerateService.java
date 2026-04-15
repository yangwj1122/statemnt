package com.bairuihe.commission.service;

import com.bairuihe.commission.domain.*;
import com.bairuihe.commission.repo.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static com.bairuihe.commission.domain.CommissionConstants.*;

/**
 * 月度业绩提成生成服务。
 * <p>
 * 对应业务流程（图一）：先按订单与配置锁定「应有提成」与比例，再结合回款判断是否达生效门槛、按回款比例折算，
 * 再扣逾期与单价规则不符部分，最后写入提成明细表。调试时可把包日志级别设为 DEBUG，会输出每行明细的中间计算量。
 * </p>
 * <p>
 * UE 对齐：用于匹配 {@code sales_commission_config} 阶梯的「净业绩」为当月含税价税合计之和，并按序排除——
 * ①成交含税单价低于最低价；②老客户订单；③成交含税单价高于市售×(1+阈值%/100)（默认 15，键 {@code excess_price_threshold_percent}）。
 * 未税业绩、单价溢价比例、高价提成与上述门槛以代码及配置为准。
 * </p>
 */
@Service
@RequiredArgsConstructor
public class MonthlyCommissionGenerateService {

    private static final Logger log = LoggerFactory.getLogger(MonthlyCommissionGenerateService.class);

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    /** 金额、比例等中间量与落库口径：统一保留两位小数 */
    private static final int MONEY_SCALE = 2;
    /** 含税÷(1+税率) 等除法中间量精度 */
    private static final int MONEY_CALC_SCALE = 10;

    /** 高价提成相对「锁定阶梯提成」：加 / 扣 / 不调整（与 config_table {@code excess_commission_effect} 一致） */
    private enum ExcessCommissionEffect {
        ADD,
        DEDUCT,
        NONE
    }

    private final MonthlyOrderDetailRepository orderRepo;
    private final MonthlyCollectionDetailRepository collectionRepo;
    private final CommissionKvConfigRepository kvRepo;
    private final CommissionTierRepository tierRepo;
    private final OverdueDeductionRuleRepository overdueRepo;
    private final MonthlyCommissionDetailRepository detailRepo;

    /**
     * 重新生成指定统计年月的提成明细：先物理删除该月旧结果，再全量插入新结果（含奖励行）。
     *
     * @param statYear  统计年，如 2025
     * @param statMonth 统计月，1-12
     * @return 写入明细表的总行数（订单行 + 奖励行）
     */
    @Transactional
    public int regenerate(int statYear, int statMonth) {
        log.info("======== 开始生成提成明细 statYear={} statMonth={} ========", statYear, statMonth);
        String monthLabel = CommissionMonth.label(statYear, statMonth);
        LocalDate monthStart = CommissionMonth.firstDay(statYear, statMonth);
        LocalDate monthEnd = CommissionMonth.lastDay(statYear, statMonth);

        // ---------- 1. config_table KV ----------
        Map<String, String> kv = kvRepo.findAll().stream()
                .filter(r -> r.getConfigKey() != null)
                .collect(Collectors.toMap(
                        CommissionKvConfigEntity::getConfigKey,
                        CommissionKvConfigEntity::getConfigValue,
                        (a, b) -> b));
        log.info("已加载 config_table 条数={} keys样例={}", kv.size(),
                kv.keySet().stream().sorted().limit(12).collect(Collectors.joining(", ")));

        int firstOrderWithinMonths = parseInt(kv, 3,
                CFG_FIRST_ORDER_WITHIN_MONTHS, CFG_NEW_CUSTOMER_WITHIN_MONTHS);
        int reorderAfterYears = parseInt(kv, 1, CFG_REORDER_AFTER_YEARS, CFG_REPURCHASE_WITHIN_YEARS);
        BigDecimal effectiveThresholdRatio = parseBdOne(kv, CFG_COMMISSION_EFFECTIVE_THRESHOLD, "80")
                .divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal excessRate = parseBdOne(kv, CFG_EXCESS_COMMISSION_RATE, "15").divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal excessPriceThresholdPercent = parseBdFirst(kv, "15", CFG_EXCESS_PRICE_THRESHOLD_PERCENT);
        ExcessCommissionEffect excessEffect = parseExcessCommissionEffect(kv);
        BigDecimal discountTh1 = parseBdFirst(kv, "10", CFG_DISCOUNT_THRESHOLD_1, CFG_DEDUCTION_THRESHOLD_1)
                .divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal deduction1 = parseBdOne(kv, CFG_DEDUCTION_RATE_1, "50").divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal discountTh2 = parseBdFirst(kv, "10", CFG_DISCOUNT_THRESHOLD_2, CFG_DEDUCTION_THRESHOLD_2)
                .divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);

        BigDecimal newOrderMin = parseBdFirst(kv, "10000", CFG_NEW_ORDER_MIN_AMOUNT, CFG_NEW_CUSTOMER_AMOUNT);
        BigDecimal newOrderReward = parseBdOne(kv, CFG_NEW_ORDER_REWARD, "100");
        BigDecimal engineerTarget = parseBdOne(kv, CFG_SALES_ENGINEER_MONTHLY_TARGET, "600000");
        BigDecimal engineerReward = parseBdOne(kv, CFG_SALES_ENGINEER_REWARD, "2000");
        BigDecimal managerTarget = parseBdOne(kv, CFG_SALES_MANAGER_MONTHLY_TARGET, "1000000");
        BigDecimal managerReward = parseBdOne(kv, CFG_SALES_MANAGER_REWARD, "3000");

        log.info("解析后的关键参数: 新客户首单后月数={} 唤醒间隔年={} 回款生效比例>={} 高价提成比例(对超额部分)={} "
                        + "高价市售上浮门槛%={} 高价提成作用={} "
                        + "低价阈值1={} 低价扣减比例1={} 低价阈值2={} 开单奖门槛={} 开单奖金额={} "
                        + "工程师突破门槛={} 工程师突破奖={} 总监/经理突破门槛={} 总监/经理突破奖={}",
                firstOrderWithinMonths, reorderAfterYears, effectiveThresholdRatio, excessRate,
                excessPriceThresholdPercent, excessEffect,
                discountTh1, deduction1, discountTh2, newOrderMin, newOrderReward,
                engineerTarget, engineerReward, managerTarget, managerReward);

        // ---------- 2. commission_tier_rule 中逾期行（description 含「逾期」）、sales_commission_config 阶梯 ----------
        List<OverdueDeductionRuleEntity> overdueRules = overdueRepo.findOverdueRules();
        log.info("逾期规则条数(description含逾期)={} 区间样例 range_start={} …",
                overdueRules.size(),
                overdueRules.stream().map(r -> String.valueOf(r.getRangeStart())).limit(6).collect(Collectors.joining(",")));

        List<CommissionTierEntity> allTiers = tierRepo.findAll();
        Map<String, List<CommissionTierEntity>> tiersByPosition = allTiers.stream()
                .collect(Collectors.groupingBy(CommissionTierEntity::getPosition));
        log.info("sales_commission_config 总行数={} 岗位={}", allTiers.size(), tiersByPosition.keySet());

        Map<String, TreeSet<LocalDate>> standardDatesByCustomer = loadStandardOrderDatesByCustomer();
        log.info("全库标准销售订单：已建立客户数={}（用于首单/唤醒新客户判断）", standardDatesByCustomer.size());

        // ---------- 3. sales_order.month 字符串 + sales_collection.actual_date 落在当月 ----------
        List<MonthlyOrderDetailEntity> lines = orderRepo.findByMonthOrderByIdAsc(monthLabel);
        List<MonthlyCollectionDetailEntity> collections =
                collectionRepo.findByActualDateBetween(monthStart, monthEnd);
        Map<String, LocalDate> latestPayDateByOrder = latestCollectionDateByOrder(collections);
        log.info("当月订单 month={} 行数={}；回款 actual_date∈[{},{}] 行数={}",
                monthLabel, lines.size(), monthStart, monthEnd, collections.size());

        Map<String, BigDecimal> orderTotalInMonth = roundMoneyMap(sumOrderAmountsByOrderNo(lines));
        Map<String, BigDecimal> collectedByOrder = roundMoneyMap(sumCollectionsByOrderNo(collections));
        Map<String, Integer> maxOverdueDaysByOrder = maxOverdueDaysByOrderNo(collections);
        log.debug("按订单号汇总：不同订单号数量={} 有回款记录的订单号数量={}",
                orderTotalInMonth.size(), collectedByOrder.size());

        // ---------- 4. 每个销售员当月净业绩（阶梯用，UE：含税合计按序排除低价/老客户/高价行） ----------
        Map<String, BigDecimal> netPerformanceBySales = computeNetPerformanceBySalesForTier(
                lines,
                standardDatesByCustomer,
                firstOrderWithinMonths,
                reorderAfterYears,
                excessPriceThresholdPercent);

        detailRepo.deleteByStatYearAndStatMonth(statYear, statMonth);
        log.info("已删除旧数据 sales_performance_commission statYear={} statMonth={}", statYear, statMonth);

        Set<Long> newOrderBonusLineIds = findNewOrderBonusLineIds(
                lines, standardDatesByCustomer, statYear, statMonth, newOrderMin);

        List<MonthlyCommissionDetailEntity> out = new ArrayList<>();
        int seq = 1;

        for (MonthlyOrderDetailEntity line : lines) {
            MonthlyCommissionDetailEntity row = new MonthlyCommissionDetailEntity();
            row.setStatYear(statYear);
            row.setStatMonth(statMonth);
            row.setSerialNumber(seq);
            row.setSalesman(nzStr(line.getSalesperson()));
            row.setDocumentType(nzStr(line.getDocumentType()));
            row.setDocumentDate(line.getOrderDate() != null ? line.getOrderDate() : monthStart);
            row.setOrderNo(nzStr(line.getOrderNo()));
            row.setCustomerName(nzStr(line.getCustomerName()));
            if (row.getCustomerName().isEmpty()) {
                row.setCustomerName("—");
            }
            row.setMaterialCode(line.getMaterialCode() != null ? line.getMaterialCode() : "#######");
            row.setSpecModel(line.getSpecificationModel() != null ? line.getSpecificationModel() : "#######");
            row.setQuantity(nz(line.getQuantity()).setScale(2, RoundingMode.HALF_UP));
            row.setTaxUnitPrice(line.getUnitPriceTaxIncluded() != null
                    ? line.getUnitPriceTaxIncluded().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                    : null);
            row.setOrderTaxAmount(nz(line.getTotalAmountTaxIncluded()).setScale(2, RoundingMode.HALF_UP));
            row.setRebateAmount(nz(line.getRebateAmount()).setScale(2, RoundingMode.HALF_UP));
            row.setUntaxedPerformance(computeUntaxedPerformanceAmount(line));
            row.setMarketPrice(line.getMarketPrice() != null
                    ? line.getMarketPrice().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                    : null);
            row.setMinimumPrice(line.getMinimumPrice() != null
                    ? line.getMinimumPrice().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                    : null);
            row.setPriceExcessRatio(computePriceExcessRatio(line));

            boolean newCustomer = isNewCustomerOrder(
                    line.getCustomerCode(),
                    line.getOrderDate(),
                    standardDatesByCustomer,
                    firstOrderWithinMonths,
                    reorderAfterYears);
            row.setNewOldCustomer(newCustomer ? "新客户" : "老客户");

            String position = normalizePosition(line.getPosition());
            BigDecimal netPerf = netPerformanceBySales.getOrDefault(line.getSalesperson(), ZERO);
            CommissionTierEntity tier = resolveTier(tiersByPosition.get(position), netPerf);
            BigDecimal ratioPercent = newCustomer ? tier.getNewCustomerRate() : tier.getOldCustomerRate();
            BigDecimal ratio = ratioPercent.divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);

            BigDecimal lineAmount = nz(line.getTotalAmountTaxIncluded()).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
            BigDecimal tierLocked = lineAmount.multiply(ratio).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
            BigDecimal highAdj = highPriceCommissionAdjustment(line, excessRate, excessPriceThresholdPercent, excessEffect);
            BigDecimal locked = tierLocked.add(highAdj).max(ZERO).setScale(MONEY_SCALE, RoundingMode.HALF_UP);

            row.setBaseAmount(tierLocked.setScale(2, RoundingMode.HALF_UP));
            row.setExcessCommissionAmount(highAdj.compareTo(ZERO) != 0 ? highAdj.setScale(2, RoundingMode.HALF_UP) : null);

            String orderNo = line.getOrderNo();
            BigDecimal orderTotal = orderTotalInMonth.getOrDefault(orderNo, ZERO);
            BigDecimal collected = collectedByOrder.getOrDefault(orderNo, ZERO);
            BigDecimal collectionRatio = ZERO;
            if (orderTotal.compareTo(ZERO) != 0) {
                collectionRatio = collected.divide(orderTotal, MONEY_SCALE, RoundingMode.HALF_UP);
            }
            boolean thresholdMet = collectionRatio.compareTo(effectiveThresholdRatio) >= 0;

            BigDecimal afterCollection = thresholdMet
                    ? locked.multiply(collectionRatio).setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                    : ZERO;

            int overdueDays = maxOverdueDaysByOrder.getOrDefault(orderNo, 0);
            BigDecimal overduePct = resolveOverdueDeductionPercent(overdueDays, overdueRules);
            BigDecimal afterOverdue = afterCollection
                    .multiply(BigDecimal.ONE.subtract(overduePct.divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP)))
                    .setScale(MONEY_SCALE, RoundingMode.HALF_UP);

            BigDecimal priceFactor = priceRuleFactor(line, discountTh1, deduction1, discountTh2);
            BigDecimal finalAmt = afterOverdue.multiply(priceFactor).setScale(MONEY_SCALE, RoundingMode.HALF_UP);

            BigDecimal newOrderBonusAmt =
                    line.getId() != null && newOrderBonusLineIds.contains(line.getId()) ? newOrderReward : ZERO;
            if (newOrderBonusAmt.compareTo(ZERO) > 0) {
                row.setNewOrderBonus(newOrderBonusAmt.setScale(2, RoundingMode.HALF_UP));
            } else {
                row.setNewOrderBonus(null);
            }
            BigDecimal totalCommission = finalAmt.add(newOrderBonusAmt).setScale(MONEY_SCALE, RoundingMode.HALF_UP);

            row.setPaymentAmount(collected.setScale(2, RoundingMode.HALF_UP));
            row.setPaymentTime(orderNo != null ? latestPayDateByOrder.get(orderNo) : null);
            row.setPaymentRatio(
                    collectionRatio.multiply(HUNDRED).setScale(2, RoundingMode.HALF_UP));
            row.setCommissionCalculation(totalCommission.setScale(2, RoundingMode.HALF_UP));
            row.setCommissionResult(totalCommission.compareTo(ZERO) > 0 ? "发放" : "不发放");
            row.setRemark(truncateRemark(buildRemark(thresholdMet, overdueDays, overduePct, priceFactor)));

            log.debug(
                    "[行{}] 订单号={} 客户={} 业务员={} 原岗位={}->归一={} 新/老={} 行金额={} 比例%={} 锁定提成={} 高价加提={} "
                            + "订单总额={} 已回款={} 回款率={} 达门槛={} 逾期天={} 逾期扣%={} 单价系数={} 行提成={} 新单奖={} 合计实发={}",
                    seq, orderNo, line.getCustomerCode(), line.getSalesperson(),
                    line.getPosition(), position,
                    newCustomer ? "新" : "老",
                    lineAmount, ratioPercent, tierLocked, highAdj,
                    orderTotal, collected, collectionRatio, thresholdMet,
                    overdueDays, overduePct, priceFactor, finalAmt, newOrderBonusAmt, totalCommission);

            out.add(row);
            seq++;
        }

        int beforeExtraRewards = out.size();
        seq = appendBreakthroughBonuses(
                out, seq, statYear, statMonth, netPerformanceBySales, lines,
                collectedByOrder, orderTotalInMonth, engineerTarget, engineerReward);
        seq = appendManagerBreakthroughBonuses(
                out, seq, statYear, statMonth, netPerformanceBySales, lines,
                collectedByOrder, orderTotalInMonth, managerTarget, managerReward);
        log.info("订单明细行={} 加突破奖后总行数={}（突破类奖励行={}）；新单奖已并入对应订单明细行",
                beforeExtraRewards, out.size(), out.size() - beforeExtraRewards);

        detailRepo.saveAll(out);
        log.info("======== 提成明细已落库 共{}行 statYear={} statMonth={} ========",
                out.size(), statYear, statMonth);
        return out.size();
    }

    private String buildRemark(boolean thresholdMet, int overdueDays, BigDecimal overduePct, BigDecimal priceFactor) {
        StringBuilder sb = new StringBuilder();
        if (!thresholdMet) {
            sb.append("回款未达生效门槛;");
        }
        if (overdueDays > 0) {
            sb.append("逾期").append(overdueDays).append("天,扣").append(overduePct.stripTrailingZeros().toPlainString()).append("%;");
        }
        if (priceFactor.compareTo(BigDecimal.ONE) != 0) {
            sb.append("单价规则系数:").append(priceFactor.stripTrailingZeros().toPlainString()).append(";");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /**
     * 判定新单奖应落在哪条 {@code sales_order} 明细行上（每个客户至多一行：当月首笔标准销售且当日未税合计达标时，
     * 取 {@code monthLines} 遍历顺序中第一条命中的行），用于将新单奖并入该行而非单独插入奖励行。
     */
    private Set<Long> findNewOrderBonusLineIds(
            List<MonthlyOrderDetailEntity> monthLines,
            Map<String, TreeSet<LocalDate>> standardDatesByCustomer,
            int year,
            int month,
            BigDecimal newOrderMin) {

        LocalDate start = LocalDate.of(year, month, 1);
        LocalDate end = start.withDayOfMonth(start.lengthOfMonth());
        Set<String> rewarded = new HashSet<>();
        Set<Long> ids = new HashSet<>();

        for (MonthlyOrderDetailEntity line : monthLines) {
            if (!CommissionConstants.DOC_STANDARD_SALES.equals(line.getDocumentType())) {
                continue;
            }
            String code = line.getCustomerCode();
            if (code == null || rewarded.contains(code)) {
                continue;
            }
            TreeSet<LocalDate> dates = standardDatesByCustomer.get(code);
            if (dates == null || dates.isEmpty()) {
                continue;
            }
            LocalDate first = dates.first();
            if (!first.equals(line.getOrderDate())) {
                continue;
            }
            if (first.isBefore(start) || first.isAfter(end)) {
                continue;
            }
            BigDecimal orderSumUntaxed = monthLines.stream()
                    .filter(l -> code.equals(l.getCustomerCode())
                            && CommissionConstants.DOC_STANDARD_SALES.equals(l.getDocumentType())
                            && first.equals(l.getOrderDate()))
                    .map(MonthlyCommissionGenerateService::computeUntaxedPerformanceAmount)
                    .reduce(ZERO, BigDecimal::add);
            if (orderSumUntaxed.compareTo(newOrderMin) < 0) {
                log.debug("[开单奖] 客户={} 首单日={} 当日未税业绩合计={} 未达门槛={} 跳过",
                        code, first, orderSumUntaxed, newOrderMin);
                continue;
            }
            rewarded.add(code);
            if (line.getId() != null) {
                ids.add(line.getId());
            }
            log.info("[开单奖] 客户={} 首单日={} 当日未税业绩合计={} >= 门槛 业务员={} 奖励并入订单明细行 id={}",
                    code, first, orderSumUntaxed, line.getSalesperson(), line.getId());
        }
        return ids;
    }

    private int appendBreakthroughBonuses(
            List<MonthlyCommissionDetailEntity> out,
            int seq,
            int year,
            int month,
            Map<String, BigDecimal> netPerformanceBySales,
            List<MonthlyOrderDetailEntity> monthLines,
            Map<String, BigDecimal> collectedByOrder,
            Map<String, BigDecimal> orderTotalInMonth,
            BigDecimal engineerTarget,
            BigDecimal engineerReward) {

        Set<String> salespeople = new HashSet<>(netPerformanceBySales.keySet());
        for (String sp : salespeople) {
            BigDecimal net = netPerformanceBySales.getOrDefault(sp, ZERO);
            if (net.compareTo(engineerTarget) < 0) {
                log.debug("[突破奖] 业务员={} 净业绩={} < 目标={} 跳过", sp, net, engineerTarget);
                continue;
            }
            String rawPosition = monthLines.stream()
                    .filter(l -> sp.equals(l.getSalesperson()))
                    .map(MonthlyOrderDetailEntity::getPosition)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            if (!normalizePosition(rawPosition).equals(POS_SALES_ENGINEER)) {
                log.debug("[突破奖] 业务员={} 归一岗位={} 非销售工程师阶梯 跳过", sp, normalizePosition(rawPosition));
                continue;
            }
            if (!salespersonCollectionQualification(sp, monthLines, collectedByOrder, orderTotalInMonth)) {
                log.info("[突破奖] 业务员={} 净业绩达标但回款资格未通过 跳过", sp);
                continue;
            }
            log.info("[突破奖] 业务员={} 净业绩={} 发放突破奖={}", sp, net, engineerReward);
            MonthlyCommissionDetailEntity row = bonusRow(year, month, seq++, sp,
                    "__BONUS_BREAKTHROUGH__" + sp, "销售工程师突破奖", engineerReward, false);
            out.add(row);
        }
        return seq;
    }

    /** 销售总监/经理月度净业绩达标 + 与工程师突破奖相同的回款资格（平均回款率&gt;50%）。 */
    private int appendManagerBreakthroughBonuses(
            List<MonthlyCommissionDetailEntity> out,
            int seq,
            int year,
            int month,
            Map<String, BigDecimal> netPerformanceBySales,
            List<MonthlyOrderDetailEntity> monthLines,
            Map<String, BigDecimal> collectedByOrder,
            Map<String, BigDecimal> orderTotalInMonth,
            BigDecimal managerTarget,
            BigDecimal managerReward) {

        Set<String> salespeople = new HashSet<>(netPerformanceBySales.keySet());
        for (String sp : salespeople) {
            BigDecimal net = netPerformanceBySales.getOrDefault(sp, ZERO);
            if (net.compareTo(managerTarget) < 0) {
                log.debug("[总监经理突破奖] 业务员={} 净业绩={} < 目标={} 跳过", sp, net, managerTarget);
                continue;
            }
            String rawPosition = monthLines.stream()
                    .filter(l -> sp.equals(l.getSalesperson()))
                    .map(MonthlyOrderDetailEntity::getPosition)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null);
            if (!normalizePosition(rawPosition).equals(POS_SALES_DIRECTOR)) {
                log.debug("[总监经理突破奖] 业务员={} 归一岗位={} 非销售总监/经理 跳过", sp, normalizePosition(rawPosition));
                continue;
            }
            if (!salespersonCollectionQualification(sp, monthLines, collectedByOrder, orderTotalInMonth)) {
                log.info("[总监经理突破奖] 业务员={} 净业绩达标但回款资格未通过 跳过", sp);
                continue;
            }
            log.info("[总监经理突破奖] 业务员={} 净业绩={} 发放={}", sp, net, managerReward);
            MonthlyCommissionDetailEntity row = bonusRow(year, month, seq++, sp,
                    "__BONUS_MGR_BREAKTHROUGH__" + sp, "销售总监/经理突破奖", managerReward, false);
            out.add(row);
        }
        return seq;
    }

    private boolean salespersonCollectionQualification(
            String salesperson,
            List<MonthlyOrderDetailEntity> monthLines,
            Map<String, BigDecimal> collectedByOrder,
            Map<String, BigDecimal> orderTotalInMonth) {

        Set<String> orders = monthLines.stream()
                .filter(l -> salesperson.equals(l.getSalesperson()))
                .map(MonthlyOrderDetailEntity::getOrderNo)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (orders.isEmpty()) {
            return false;
        }
        BigDecimal sumRatio = ZERO;
        int n = 0;
        for (String on : orders) {
            BigDecimal tot = orderTotalInMonth.getOrDefault(on, ZERO);
            if (tot.compareTo(ZERO) == 0) {
                continue;
            }
            BigDecimal col = collectedByOrder.getOrDefault(on, ZERO);
            sumRatio = sumRatio.add(col.divide(tot, MONEY_SCALE, RoundingMode.HALF_UP));
            n++;
        }
        if (n == 0) {
            log.debug("[突破奖-回款资格] 业务员={} 无有效订单总额可算比例", salesperson);
            return false;
        }
        BigDecimal avg = sumRatio.divide(BigDecimal.valueOf(n), MONEY_SCALE, RoundingMode.HALF_UP);
        boolean ok = avg.compareTo(new BigDecimal("0.5")) > 0;
        log.debug("[突破奖-回款资格] 业务员={} 参与订单数={} 平均回款率={} 是否>50%={}",
                salesperson, n, avg, ok);
        return ok;
    }

    private MonthlyCommissionDetailEntity bonusRow(
            int year,
            int month,
            int lineNo,
            String salesperson,
            String orderNo,
            String label,
            BigDecimal amount,
            boolean newOrderBonusRow) {
        MonthlyCommissionDetailEntity row = new MonthlyCommissionDetailEntity();
        row.setStatYear(year);
        row.setStatMonth(month);
        row.setSerialNumber(lineNo);
        row.setSalesman(nzStr(salesperson));
        row.setDocumentType(label);
        row.setDocumentDate(LocalDate.of(year, month, 1));
        row.setOrderNo(nzStr(orderNo));
        row.setCustomerName("—");
        row.setNewOldCustomer("系统");
        row.setMaterialCode("#######");
        row.setSpecModel("#######");
        row.setQuantity(ZERO.setScale(2, RoundingMode.HALF_UP));
        row.setTaxUnitPrice(null);
        row.setOrderTaxAmount(ZERO.setScale(2, RoundingMode.HALF_UP));
        row.setBaseAmount(null);
        row.setRebateAmount(ZERO.setScale(2, RoundingMode.HALF_UP));
        row.setUntaxedPerformance(ZERO.setScale(2, RoundingMode.HALF_UP));
        row.setMarketPrice(null);
        row.setMinimumPrice(null);
        row.setPriceExcessRatio(null);
        row.setExcessCommissionAmount(null);
        row.setNewOrderBonus(newOrderBonusRow ? amount.setScale(2, RoundingMode.HALF_UP) : null);
        row.setPaymentAmount(ZERO.setScale(2, RoundingMode.HALF_UP));
        row.setPaymentTime(null);
        row.setPaymentRatio(HUNDRED.setScale(2, RoundingMode.HALF_UP));
        row.setCommissionCalculation(amount.setScale(2, RoundingMode.HALF_UP));
        row.setCommissionResult("发放");
        row.setRemark("系统奖励项");
        return row;
    }

    private static Map<String, LocalDate> latestCollectionDateByOrder(
            List<MonthlyCollectionDetailEntity> collections) {
        Map<String, LocalDate> m = new HashMap<>();
        for (MonthlyCollectionDetailEntity c : collections) {
            if (c.getOrderNo() == null || c.getActualDate() == null) {
                continue;
            }
            m.merge(c.getOrderNo(), c.getActualDate(), (a, b) -> a.isAfter(b) ? a : b);
        }
        return m;
    }

    private static String nzStr(String s) {
        return s == null ? "" : s;
    }

    private static String truncateRemark(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        return s.length() <= 255 ? s : s.substring(0, 252) + "...";
    }

    private static BigDecimal computePriceExcessRatio(MonthlyOrderDetailEntity line) {
        if (line.getMarketPrice() == null || line.getUnitPriceTaxIncluded() == null) {
            return null;
        }
        if (line.getMarketPrice().compareTo(ZERO) <= 0) {
            return null;
        }
        return line.getUnitPriceTaxIncluded()
                .subtract(line.getMarketPrice())
                .divide(line.getMarketPrice(), MONEY_SCALE, RoundingMode.HALF_UP)
                .multiply(HUNDRED)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private Map<String, TreeSet<LocalDate>> loadStandardOrderDatesByCustomer() {
        List<MonthlyOrderDetailEntity> std = orderRepo.findByDocumentTypeOrderByCustomerCodeAscOrderDateAscIdAsc(
                DOC_STANDARD_SALES);
        Map<String, TreeSet<LocalDate>> map = new HashMap<>();
        for (MonthlyOrderDetailEntity o : std) {
            if (o.getCustomerCode() == null || o.getOrderDate() == null) {
                continue;
            }
            map.computeIfAbsent(o.getCustomerCode(), k -> new TreeSet<>()).add(o.getOrderDate());
        }
        log.debug("loadStandardOrderDatesByCustomer: 标准订单行数={} 客户数={}", std.size(), map.size());
        return map;
    }

    private boolean isNewCustomerOrder(
            String customerCode,
            LocalDate orderDate,
            Map<String, TreeSet<LocalDate>> byCustomer,
            int firstOrderWithinMonths,
            int reorderAfterYears) {

        if (customerCode == null || orderDate == null) {
            return false;
        }
        TreeSet<LocalDate> dates = byCustomer.get(customerCode);
        if (dates == null || dates.isEmpty()) {
            return true;
        }
        LocalDate first = dates.first();
        if (orderDate.equals(first)) {
            return true;
        }
        long monthsAfterFirst = ChronoUnit.MONTHS.between(first.withDayOfMonth(1), orderDate.withDayOfMonth(1));
        if (monthsAfterFirst >= 0 && monthsAfterFirst < firstOrderWithinMonths) {
            return true;
        }
        LocalDate prev = dates.lower(orderDate);
        if (prev == null) {
            return true;
        }
        long gapDays = ChronoUnit.DAYS.between(prev, orderDate);
        if (gapDays > (long) reorderAfterYears * 365L) {
            return true;
        }
        return false;
    }

    /**
     * 与 {@code sales_commission_config} 岗位维度对齐：销售员、销售工程师 → 工程师阶梯；
     * 含「总监」「经理」→ 销售总监/经理阶梯（如「销售经理」）。
     */
    private String normalizePosition(String positionName) {
        if (positionName == null || positionName.isBlank()) {
            return POS_SALES_ENGINEER;
        }
        String p = positionName.trim();
        if ("销售员".equals(p) || p.contains("销售工程师")) {
            return POS_SALES_ENGINEER;
        }
        if (p.contains("总监") || p.contains("经理")) {
            return POS_SALES_DIRECTOR;
        }
        if (p.contains("工程师")) {
            return POS_SALES_ENGINEER;
        }
        return POS_SALES_ENGINEER;
    }

    /**
     * 与 {@code sales_commission_config} 一致：base_amount 为起算额（万），range_start/range_end 为盈余区间（万）。
     */
    private CommissionTierEntity resolveTier(List<CommissionTierEntity> tiers, BigDecimal netPerformanceYuan) {
        if (tiers == null || tiers.isEmpty()) {
            log.error("未配置岗位提成阶梯，净业绩={} 无法计算", netPerformanceYuan);
            throw new IllegalStateException("未配置岗位提成阶梯: " + netPerformanceYuan);
        }
        tiers.sort(Comparator.comparing(CommissionTierEntity::getRangeStart));
        BigDecimal startingWan = tiers.get(0).getBaseAmount();
        BigDecimal surplusYuan = netPerformanceYuan
                .subtract(startingWan.multiply(TEN_THOUSAND))
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        if (surplusYuan.compareTo(ZERO) < 0) {
            surplusYuan = ZERO;
        }
        BigDecimal surplusWan = surplusYuan.divide(TEN_THOUSAND, MONEY_SCALE, RoundingMode.HALF_UP);
        for (CommissionTierEntity t : tiers) {
            if (surplusWan.compareTo(t.getRangeStart()) < 0) {
                continue;
            }
            if (t.getRangeEnd() == null || surplusWan.compareTo(t.getRangeEnd()) < 0) {
                log.debug("匹配阶梯: 净业绩={} 起算万={} 盈余万={} -> 区间[{}, {}) 老%={} 新%={}",
                        netPerformanceYuan, startingWan, surplusWan,
                        t.getRangeStart(), t.getRangeEnd(),
                        t.getOldCustomerRate(), t.getNewCustomerRate());
                return t;
            }
        }
        CommissionTierEntity last = tiers.get(tiers.size() - 1);
        log.debug("匹配阶梯(末档): 净业绩={} 盈余万={} 使用最后一档 老%={} 新%={}",
                netPerformanceYuan, surplusWan, last.getOldCustomerRate(), last.getNewCustomerRate());
        return last;
    }

    /**
     * 高价提成调整额（可正可负）：对「成交单价高于市售×(1+阈值%)」部分的含税超额，
     * 按 {@code excess_commission_rate} 比例计算基数，再按 {@code excess_commission_effect} 加/扣/不变作用于锁定阶梯提成。
     */
    private BigDecimal highPriceCommissionAdjustment(
            MonthlyOrderDetailEntity line,
            BigDecimal excessRateOnAmount,
            BigDecimal thresholdPercent,
            ExcessCommissionEffect effect) {
        if (effect == ExcessCommissionEffect.NONE) {
            return ZERO;
        }
        if (line.getMarketPrice() == null || line.getUnitPriceTaxIncluded() == null || line.getQuantity() == null) {
            return ZERO;
        }
        if (line.getMarketPrice().compareTo(ZERO) <= 0) {
            return ZERO;
        }
        BigDecimal thresholdUnit = marketPriceHighThresholdUnit(line.getMarketPrice(), thresholdPercent);
        if (line.getUnitPriceTaxIncluded().compareTo(thresholdUnit) <= 0) {
            return ZERO;
        }
        BigDecimal excessPerUnit = line.getUnitPriceTaxIncluded()
                .subtract(thresholdUnit)
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal excessAmount = excessPerUnit.multiply(line.getQuantity()).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal magnitude = excessAmount.multiply(excessRateOnAmount).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal adj = effect == ExcessCommissionEffect.DEDUCT ? magnitude.negate() : magnitude;
        log.debug("[高价提成] 订单号={} 市售={} 阈值单价={}%={} 成交单价={} effect={} 调整额={}",
                line.getOrderNo(), line.getMarketPrice(), thresholdPercent, thresholdUnit,
                line.getUnitPriceTaxIncluded(), effect, adj);
        return adj;
    }

    private static BigDecimal marketPriceHighThresholdUnit(BigDecimal marketPrice, BigDecimal thresholdPercent) {
        BigDecimal mult = BigDecimal.ONE.add(
                thresholdPercent.divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP));
        return marketPrice.multiply(mult).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * UE 业绩基数：含税价税合计仅汇总「未命中排除规则」的明细行，规则优先级为
     * ①单价（含税）低于最低价 → ②老客户 → ③单价高于市售×(1+阈值%)。
     */
    private Map<String, BigDecimal> computeNetPerformanceBySalesForTier(
            List<MonthlyOrderDetailEntity> lines,
            Map<String, TreeSet<LocalDate>> standardDatesByCustomer,
            int firstOrderWithinMonths,
            int reorderAfterYears,
            BigDecimal excessPriceThresholdPercent) {

        Map<String, BigDecimal> netPerformanceBySales = new HashMap<>();
        for (MonthlyOrderDetailEntity line : lines) {
            if (line.getSalesperson() == null || line.getTotalAmountTaxIncluded() == null) {
                continue;
            }
            boolean newCustomer = isNewCustomerOrder(
                    line.getCustomerCode(),
                    line.getOrderDate(),
                    standardDatesByCustomer,
                    firstOrderWithinMonths,
                    reorderAfterYears);
            if (isLineExcludedFromTierPerformanceBase(line, newCustomer, excessPriceThresholdPercent)) {
                log.debug("[阶梯业绩基数-排除] 订单={} 业务员={} 新客户={} 含税行额={}",
                        line.getOrderNo(), line.getSalesperson(), newCustomer, line.getTotalAmountTaxIncluded());
                continue;
            }
            netPerformanceBySales.merge(line.getSalesperson(), line.getTotalAmountTaxIncluded(), BigDecimal::add);
        }
        netPerformanceBySales.replaceAll((k, v) -> v.setScale(MONEY_SCALE, RoundingMode.HALF_UP));
        log.info("当月销售员净业绩(阶梯用,UE扣减后含税): {}", netPerformanceBySales);
        return netPerformanceBySales;
    }

    private static boolean isLineExcludedFromTierPerformanceBase(
            MonthlyOrderDetailEntity line,
            boolean newCustomer,
            BigDecimal excessPriceThresholdPercent) {
        BigDecimal unit = line.getUnitPriceTaxIncluded();
        BigDecimal minP = line.getMinimumPrice();
        if (minP != null && minP.compareTo(ZERO) > 0 && unit != null && unit.compareTo(minP) < 0) {
            return true;
        }
        if (line.getCustomerCode() != null
                && line.getOrderDate() != null
                && !newCustomer) {
            return true;
        }
        BigDecimal market = line.getMarketPrice();
        if (market != null && market.compareTo(ZERO) > 0 && unit != null) {
            BigDecimal thresholdUnit = marketPriceHighThresholdUnit(market, excessPriceThresholdPercent);
            if (unit.compareTo(thresholdUnit) > 0) {
                return true;
            }
        }
        return false;
    }

    private static ExcessCommissionEffect parseExcessCommissionEffect(Map<String, String> kv) {
        String raw = kv.get(CFG_EXCESS_COMMISSION_EFFECT);
        if (raw == null || raw.isBlank()) {
            return ExcessCommissionEffect.ADD;
        }
        String s = raw.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if ("deduct".equals(lower) || "subtract".equals(lower)) {
            return ExcessCommissionEffect.DEDUCT;
        }
        if ("none".equals(lower) || "neutral".equals(lower) || "zero".equals(lower)) {
            return ExcessCommissionEffect.NONE;
        }
        if ("add".equals(lower)) {
            return ExcessCommissionEffect.ADD;
        }
        if (s.contains("扣") || s.contains("减提")) {
            return ExcessCommissionEffect.DEDUCT;
        }
        if (s.contains("不变") || s.contains("无影响") || s.equals("无")) {
            return ExcessCommissionEffect.NONE;
        }
        if (s.contains("加")) {
            return ExcessCommissionEffect.ADD;
        }
        return ExcessCommissionEffect.ADD;
    }

    private BigDecimal priceRuleFactor(
            MonthlyOrderDetailEntity line, BigDecimal discountTh1, BigDecimal deduction1, BigDecimal discountTh2) {
        if (line.getMinimumPrice() == null || line.getUnitPriceTaxIncluded() == null) {
            return BigDecimal.ONE;
        }
        if (line.getMinimumPrice().compareTo(ZERO) <= 0) {
            return BigDecimal.ONE;
        }
        if (line.getUnitPriceTaxIncluded().compareTo(line.getMinimumPrice()) >= 0) {
            return BigDecimal.ONE;
        }
        BigDecimal gapRatio = line.getMinimumPrice()
                .subtract(line.getUnitPriceTaxIncluded())
                .divide(line.getMinimumPrice(), MONEY_SCALE, RoundingMode.HALF_UP);
        if (gapRatio.compareTo(discountTh1) <= 0) {
            BigDecimal f = BigDecimal.ONE.subtract(deduction1);
            log.debug("[低价规则] 订单号={} 最低价={} 单价={} 差距比={} <=阈值1 系数={}",
                    line.getOrderNo(), line.getMinimumPrice(), line.getUnitPriceTaxIncluded(), gapRatio, f);
            return f;
        }
        if (gapRatio.compareTo(discountTh2) > 0) {
            log.debug("[低价规则] 订单号={} 差距比={} >阈值2 系数=0", line.getOrderNo(), gapRatio);
            return ZERO;
        }
        BigDecimal f = BigDecimal.ONE.subtract(deduction1);
        log.debug("[低价规则] 订单号={} 差距比={} 落在阈值1~2之间 系数={}", line.getOrderNo(), gapRatio, f);
        return f;
    }

    private Map<String, BigDecimal> sumOrderAmountsByOrderNo(List<MonthlyOrderDetailEntity> lines) {
        Map<String, BigDecimal> m = new HashMap<>();
        for (MonthlyOrderDetailEntity l : lines) {
            if (l.getOrderNo() == null || l.getTotalAmountTaxIncluded() == null) {
                continue;
            }
            m.merge(l.getOrderNo(), l.getTotalAmountTaxIncluded(), BigDecimal::add);
        }
        return m;
    }

    private Map<String, BigDecimal> sumCollectionsByOrderNo(List<MonthlyCollectionDetailEntity> collections) {
        Map<String, BigDecimal> m = new HashMap<>();
        for (MonthlyCollectionDetailEntity c : collections) {
            if (c.getOrderNo() == null || c.getCollectionAmount() == null) {
                continue;
            }
            m.merge(c.getOrderNo(), c.getCollectionAmount(), BigDecimal::add);
        }
        return m;
    }

    private Map<String, Integer> maxOverdueDaysByOrderNo(List<MonthlyCollectionDetailEntity> collections) {
        Map<String, Integer> m = new HashMap<>();
        for (MonthlyCollectionDetailEntity c : collections) {
            if (c.getOrderNo() == null || c.getDueDate() == null || c.getActualDate() == null) {
                continue;
            }
            int days = (int) Math.max(0, ChronoUnit.DAYS.between(c.getDueDate(), c.getActualDate()));
            m.merge(c.getOrderNo(), days, Math::max);
        }
        return m;
    }

    /**
     * 使用 {@code commission_tier_rule} 中逾期行：commission_rate 为扣减比例（%），区间 [range_start, range_end] 闭合；
     * range_end 为空时表示 d &gt;= range_start（用于最后一档「超过 70 天」等，库中常存为 71,null 或 70,null+代码判断）。
     */
    private BigDecimal resolveOverdueDeductionPercent(int overdueDays, List<OverdueDeductionRuleEntity> rules) {
        if (rules == null || rules.isEmpty()) {
            log.warn("逾期规则为空，逾期天数={} 按0%扣减", overdueDays);
            return ZERO;
        }
        List<OverdueDeductionRuleEntity> sorted = rules.stream()
                .sorted(Comparator.comparing(r -> nz(r.getRangeStart())))
                .toList();
        for (OverdueDeductionRuleEntity r : sorted) {
            if (r.getRangeStart() == null) {
                continue;
            }
            int lo = r.getRangeStart().intValue();
            if (r.getRangeEnd() == null) {
                // 库中「超过70天」一行：range_end 为空，range_start=70 表示 &gt;70 天
                if (overdueDays > lo) {
                    log.debug("逾期命中(无上界): 天数={} > {} 扣减%={}", overdueDays, lo, r.getCommissionRate());
                    return nz(r.getCommissionRate());
                }
                continue;
            }
            int hi = r.getRangeEnd().intValue();
            if (overdueDays >= lo && overdueDays <= hi) {
                log.debug("逾期命中: 天数={} ∈ [{},{}] 扣减%={}", overdueDays, lo, hi, r.getCommissionRate());
                return nz(r.getCommissionRate());
            }
        }
        log.warn("逾期天数={} 未命中任何区间，按100%扣减兜底", overdueDays);
        return HUNDRED;
    }

    /**
     * 未税业绩金额：含税价税合计 ÷ (1 + 税率)。返利单独在 {@code rebate_amount}，不在此重复扣减。
     * 「新客户开单奖」门槛 {@code new_order_min_amount} 与此口径一致（未税、非四舍五入截断到分）。
     * 税率无法解析时，沿用订单表 {@code untaxed_performance_amount}（若有），否则为 0。
     */
    private static BigDecimal computeUntaxedPerformanceAmount(MonthlyOrderDetailEntity line) {
        BigDecimal taxIncluded = nz(line.getTotalAmountTaxIncluded());
        BigDecimal rateFrac = parseTaxRateToFraction(line.getTaxRate());
        if (rateFrac == null) {
            return nz(line.getUntaxedPerformanceAmount()).setScale(MONEY_SCALE, RoundingMode.DOWN);
        }
        BigDecimal untaxed = taxIncluded
                .divide(BigDecimal.ONE.add(rateFrac), MONEY_CALC_SCALE, RoundingMode.HALF_UP)
                .setScale(MONEY_SCALE, RoundingMode.DOWN);
        return untaxed.compareTo(ZERO) < 0 ? ZERO : untaxed;
    }

    /**
     * 将 {@code tax_rate} 转为小数税率（如 13%、13 → 0.13；0.13 → 0.13）。
     */
    private static BigDecimal parseTaxRateToFraction(String taxRate) {
        if (taxRate == null || taxRate.isBlank()) {
            return null;
        }
        String s = taxRate.trim();
        if (s.endsWith("%")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        try {
            BigDecimal n = new BigDecimal(s);
            if (n.compareTo(ZERO) < 0) {
                return null;
            }
            if (n.compareTo(BigDecimal.ONE) > 0 && n.compareTo(HUNDRED) <= 0) {
                return n.divide(HUNDRED, MONEY_SCALE, RoundingMode.HALF_UP);
            }
            if (n.compareTo(BigDecimal.ONE) <= 0) {
                return n;
            }
            return null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Map<String, BigDecimal> roundMoneyMap(Map<String, BigDecimal> m) {
        Map<String, BigDecimal> out = new HashMap<>();
        m.forEach((k, v) -> out.put(k, v.setScale(MONEY_SCALE, RoundingMode.HALF_UP)));
        return out;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v;
    }

    private static int parseInt(Map<String, String> kv, int def, String... keys) {
        for (String key : keys) {
            String s = kv.get(key);
            if (s != null && !s.isBlank()) {
                try {
                    return Integer.parseInt(s.trim());
                } catch (NumberFormatException e) {
                    LoggerFactory.getLogger(MonthlyCommissionGenerateService.class)
                            .warn("配置项 key={} 解析整数失败", key);
                }
            }
        }
        return def;
    }

    /** 按多个 key 顺序尝试，均缺失或非法时用默认值 def */
    private static BigDecimal parseBdFirst(Map<String, String> kv, String def, String... keys) {
        for (String key : keys) {
            String s = kv.get(key);
            if (s != null && !s.isBlank()) {
                try {
                    return new BigDecimal(s.trim());
                } catch (Exception e) {
                    LoggerFactory.getLogger(MonthlyCommissionGenerateService.class)
                            .warn("配置项 key={} 解析数字失败: {}", key, e.getMessage());
                }
            }
        }
        return new BigDecimal(def);
    }

    private static BigDecimal parseBdOne(Map<String, String> kv, String key, String defVal) {
        String s = kv.get(key);
        if (s == null || s.isBlank()) {
            return new BigDecimal(defVal);
        }
        try {
            return new BigDecimal(s.trim());
        } catch (Exception e) {
            LoggerFactory.getLogger(MonthlyCommissionGenerateService.class)
                    .warn("配置项 key={} 解析失败，使用默认值 {}", key, defVal);
            return new BigDecimal(defVal);
        }
    }
}
