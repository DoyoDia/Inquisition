package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.BillMapper;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.BillEntity;
import moe.dazecake.inquisition.service.intf.StatisticsService;
import moe.dazecake.inquisition.utils.Result;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;

@Service
public class StatisticsServiceImpl implements StatisticsService {

    @Resource
    AccountMapper accountMapper;

    @Resource
    BillMapper billMapper;

    @Override
    public Result<HashMap<String, Object>> getStatistics() {
        Result<HashMap<String, Object>> result = new Result<>();
        result.setData(new HashMap<>());

        LocalDateTime now = LocalDateTime.now();
        LocalDate today = LocalDate.now();

        Long payedUserNum = accountMapper.selectCount(Wrappers.<AccountEntity>lambdaQuery()
                .ge(AccountEntity::getExpireTime, now)
                .eq(AccountEntity::getDelete, 0));

        Long newUserNum = accountMapper.selectCount(Wrappers.<AccountEntity>lambdaQuery()
                .ge(AccountEntity::getCreateTime, LocalDateTime.of(today, LocalTime.MIN))
                .le(AccountEntity::getCreateTime, LocalDateTime.of(today, LocalTime.MAX))
                .ge(AccountEntity::getExpireTime, now)
                .eq(AccountEntity::getDelete, 0));

        LocalDateTime monthStart = today.withDayOfMonth(1).atStartOfDay();
        LocalDateTime monthEnd = monthStart.plusMonths(1);

        var monthBills = billMapper.selectList(Wrappers.<BillEntity>lambdaQuery()
                .ge(BillEntity::getUpdateTime, monthStart)
                .lt(BillEntity::getUpdateTime, monthEnd)
                .eq(BillEntity::getState, 1));

        var dayBills = billMapper.selectList(Wrappers.<BillEntity>lambdaQuery()
                .ge(BillEntity::getUpdateTime, LocalDateTime.of(today, LocalTime.MIN))
                .le(BillEntity::getUpdateTime, LocalDateTime.of(today, LocalTime.MAX))
                .eq(BillEntity::getState, 1));

        result.getData().put("payedUserNum", payedUserNum);
        result.getData().put("newUserNum", newUserNum);
        result.getData().put("monthIncome", statisticsOfBillIncome(monthBills));
        result.getData().put("dayIncome", statisticsOfBillIncome(dayBills));

        return result.setCode(200).setMsg("success");
    }

    @Override
    public Double statisticsOfBillIncome(List<BillEntity> bills) {
        BigDecimal income = BigDecimal.ZERO;
        if (bills != null) {
            for (BillEntity bill : bills) {
                if (bill.getActualPayAmount() != null) {
                    income = income.add(BigDecimal.valueOf(bill.getActualPayAmount()));
                }
            }
        }
        return income.setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
