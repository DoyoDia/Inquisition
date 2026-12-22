package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.google.gson.Gson;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.BillMapper;
import moe.dazecake.inquisition.mapper.ProUserMapper;
import moe.dazecake.inquisition.model.dto.fmpay.CreateOrderResultEntity;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.BillEntity;
import moe.dazecake.inquisition.service.intf.PayService;
import moe.dazecake.inquisition.utils.Encoder;
import moe.dazecake.inquisition.utils.JWTUtils;
import moe.dazecake.inquisition.utils.Result;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
public class PayServiceImpl implements PayService {

    private static final Gson GSON = new Gson();
    private static final RequestBody EMPTY_BODY = RequestBody.create(new byte[0], null);

    @Value("${inquisition.pay.enablePay:false}")
    boolean enablePay;

    @Value("${inquisition.pay.merchantNum:}")
    String merchantNum;

    @Value("${inquisition.backUrl:}")
    String backUrl;

    @Value("${inquisition.frontUrl:}")
    String frontUrl;

    @Value("${inquisition.pay.payToken:}")
    String payToken;

    @Value("${inquisition.pay.startOrderUrl:}")
    String startOrderUrl;

    @Value("${inquisition.price.daily:1.0}")
    private Double dailyPrice;

    @Resource
    OkHttpClient okHttpClient;

    @Resource
    AccountMapper accountMapper;

    @Resource
    ProUserMapper proUserMapper;

    @Resource
    BillMapper billMapper;

    @Resource
    MessageServiceImpl messageService;

    @Resource
    AccountServiceImpl accountService;

    @Override
    public BillEntity createOrder(Double amount, String payType, String returnPath) {
        if (!enablePay || merchantNum.isBlank() || backUrl.isBlank() || payToken.isBlank()) {
            return null;
        }

        String orderNo = String.valueOf(LocalDateTime.now().toInstant(ZoneOffset.ofHours(8)).toEpochMilli());
        String sign = Encoder.MD5(merchantNum + orderNo + amount + backUrl + "/payResultCallBack" + payToken);

        HttpUrl.Builder parameter = Objects.requireNonNull(HttpUrl.parse(startOrderUrl)).newBuilder()
                .addQueryParameter("merchantNum", merchantNum)
                .addQueryParameter("orderNo", orderNo)
                .addQueryParameter("amount", amount.toString())
                .addQueryParameter("notifyUrl", backUrl + "/payResultCallBack")
                .addQueryParameter("payType", payType)
                .addQueryParameter("sign", sign);
        if (returnPath != null) {
            parameter.addQueryParameter("returnUrl", frontUrl + returnPath);
        }

        Request request = new Request.Builder().url(parameter.build()).post(EMPTY_BODY).build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                CreateOrderResultEntity result = GSON.fromJson(response.body().string(), CreateOrderResultEntity.class);
                BillEntity bill = new BillEntity();
                bill.setOrderNo(orderNo)
                        .setPlatformOrderNo(result.getData().get("id"))
                        .setPayType(payType)
                        .setPayUrl(result.getData().get("payUrl"))
                        .setAmount(amount)
                        .setState(0)
                        .setUpdateTime(LocalDateTime.now());
                billMapper.insert(bill);
                return billMapper.selectOne(Wrappers.<BillEntity>lambdaQuery()
                        .eq(BillEntity::getPlatformOrderNo, result.getData().get("id")));
            }
            return null;
        } catch (IOException e) {
            log.error("【支付创建订单异常】", e);
            return null;
        }
    }

    @Override
    public boolean billCallBackSolver(BillEntity bill) {
        if ("daily".equals(bill.getType())) {
            var user = accountMapper.selectById(bill.getUserId());
            if (user == null) {
                return false;
            }
            if (user.getExpireTime() == null || user.getExpireTime().isBefore(LocalDateTime.now())) {
                user.setExpireTime(LocalDateTime.now());
            }
            user.setUpdateTime(LocalDateTime.now());
            user.setExpireTime(user.getExpireTime().plusDays(Integer.parseInt(bill.getParam())));

            if (user.getAgent() != null && user.getAgent() != 0) {
                calculateCommission(user.getAgent(), dailyPrice * Integer.parseInt(bill.getParam()));
            } else if (user.getAgent() == null) {
                user.setAgent(0L);
            }

            accountMapper.updateById(user);
            return true;
        } else if ("register".equals(bill.getType())) {
            String[] parts = bill.getParam().split("\\|");
            if (parts.length < 5) {
                return false;
            }
            var newUser = new AccountEntity();
            newUser.setName(parts[0]);
            newUser.setAccount(parts[1]);
            newUser.setPassword(parts[2]);
            newUser.setServer(Long.valueOf(parts[3]));
            newUser.setAgent(Long.valueOf(parts[4]));
            newUser.setExpireTime(LocalDateTime.now().plusDays(3));
            TaskServiceImpl.ensureProtocolSafeConfig(newUser);
            accountMapper.insert(newUser);
            var created = accountMapper.selectOne(
                    Wrappers.<AccountEntity>lambdaQuery()
                            .eq(AccountEntity::getAccount, newUser.getAccount()));
            if (created != null) {
                accountService.forceFightAccount(created.getId(), true);
            }
            if (newUser.getAgent() != null && newUser.getAgent() != 0) {
                calculateCommission(newUser.getAgent(), 1.0);
            }
            return true;
        }
        return false;
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public String payResultCallBack(Map<String, String> map) {
        if (map == null || map.get("sign") == null) {
            return "sign error";
        }
        String expectedSign = Encoder.MD5(
                Objects.requireNonNullElse(map.get("state"), "")
                        + Objects.requireNonNullElse(map.get("merchantNum"), "")
                        + Objects.requireNonNullElse(map.get("orderNo"), "")
                        + Objects.requireNonNullElse(map.get("amount"), "")
                        + payToken
        );
        if (!Objects.equals(map.get("sign"), expectedSign)) {
            log.warn("【支付回调】 签名错误");
            return "sign error";
        }

        var bill = billMapper.selectOne(Wrappers.<BillEntity>lambdaQuery()
                .eq(BillEntity::getPlatformOrderNo, map.get("platformOrderNo")));
        if (bill == null) {
            log.warn("【支付回调】 前置账单获取出错");
            return "500";
        }

        // 幂等防护：已处理账单直接返回 success，防止回调重放刷时长和佣金
        if (Integer.valueOf(1).equals(bill.getState())) {
            log.info("【支付回调】 重复回调忽略, platformOrderNo={}", bill.getPlatformOrderNo());
            return "success";
        }

        if ("1".equals(map.get("state"))) {
            // 原子条件更新 state=0 -> 1
            int updated = billMapper.update(null, Wrappers.<BillEntity>lambdaUpdate()
                    .set(BillEntity::getActualPayAmount, Double.valueOf(map.get("actualPayAmount")))
                    .set(BillEntity::getState, 1)
                    .set(BillEntity::getUpdateTime, LocalDateTime.now())
                    .eq(BillEntity::getId, bill.getId())
                    .eq(BillEntity::getState, 0));
            if (updated == 0) {
                return "success";
            }

            if (billCallBackSolver(bill)) {
                log.info("【支付回调】 支付成功");
            } else {
                log.warn("【支付回调】 支付成功, 解决失败");
                messageService.pushAdmin("支付成功, 但是解决失败", "订单号: " + bill.getOrderNo());
            }
            return "success";
        }

        log.warn("【支付回调】 状态错误");
        return "state error";
    }

    @Override
    public Result<String> getAccountRenewalUrl(String token, String payType, Integer mo) {
        var id = JWTUtils.getId(token);
        if (mo == null || mo < 1) {
            return Result.failed("不允许购买小于1个月的套餐");
        }

        var bill = createOrder(mo * 30 * dailyPrice, payType, "/user/home/");
        if (bill == null) {
            return Result.failed("支付服务未开启或创建订单失败");
        }
        bill.setUserId(id)
                .setType("daily")
                .setParam(String.valueOf(30 * mo));
        billMapper.updateById(bill);
        return Result.success(bill.getPayUrl(), "获取成功");
    }

    private void calculateCommission(Long id, Double rawAmount) {
        var proUser = proUserMapper.selectById(id);
        if (proUser == null) {
            return;
        }
        BigDecimal commission = BigDecimal.valueOf(rawAmount)
                .multiply(BigDecimal.ONE.subtract(BigDecimal.valueOf(proUser.getDiscount())))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal newBalance = BigDecimal.valueOf(proUser.getBalance() != null ? proUser.getBalance() : 0.0)
                .add(commission);
        proUser.setBalance(newBalance.doubleValue());
        proUserMapper.updateById(proUser);

        var newBill = new BillEntity();
        newBill.setOrderNo(String.valueOf(LocalDateTime.now().toInstant(ZoneOffset.ofHours(8)).toEpochMilli()))
                .setType("commission")
                .setUserId(proUser.getId())
                .setActualPayAmount(commission.negate().doubleValue())
                .setState(1)
                .setUpdateTime(LocalDateTime.now());
        billMapper.insert(newBill);
    }
}
