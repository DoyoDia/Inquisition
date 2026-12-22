package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zjiecode.wxpusher.client.WxPusher;
import com.zjiecode.wxpusher.client.bean.CreateQrcodeReq;
import jakarta.annotation.Resource;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.BillMapper;
import moe.dazecake.inquisition.mapper.ProUserMapper;
import moe.dazecake.inquisition.mapper.mapstruct.AccountConvert;
import moe.dazecake.inquisition.model.dto.account.AccountDTO;
import moe.dazecake.inquisition.model.dto.log.LogDTO;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.dto.user.CreateUserByPayDTO;
import moe.dazecake.inquisition.model.dto.user.UserStatusSTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.NoticeEntitySet.Feishu;
import moe.dazecake.inquisition.model.vo.UserLoginVO;
import moe.dazecake.inquisition.model.vo.query.PageQueryVO;
import moe.dazecake.inquisition.service.intf.FeishuService;
import moe.dazecake.inquisition.service.intf.UserService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.JWTUtils;
import moe.dazecake.inquisition.utils.Result;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

@Service
public class UserServiceImpl implements UserService {

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    AccountMapper accountMapper;

    @Resource
    LogServiceImpl logService;

    @Resource
    HttpServiceImpl httpService;

    @Resource
    CDKServiceImpl cdkService;

    @Resource
    PayServiceImpl payService;

    @Resource
    TaskServiceImpl taskService;

    @Resource
    AccountServiceImpl accountService;

    @Resource
    FeishuService feishuService;

    @Resource
    BillMapper billMapper;

    @Resource
    ProUserMapper proUserMapper;

    @Value("${wx-pusher.app-token:}")
    String appToken;

    @Value("${wx-pusher.enable:false}")
    boolean enableWxPusher;

    @Override
    public Result<String> createUserByCDK(String cdk, String username, String account, String password, Integer server) {
        if (accountMapper.selectCount(Wrappers.<AccountEntity>lambdaQuery()
                .eq(AccountEntity::getAccount, account)) > 0) {
            return Result.forbidden("账号已存在，请直接登录");
        }

        var newAccount = new AccountEntity();
        newAccount.setName(username)
                .setAccount(account)
                .setPassword(password)
                .setServer(server != null ? server.longValue() : 0L);
        TaskServiceImpl.ensureProtocolSafeConfig(newAccount);
        return cdkService.createUserByCDK(newAccount, cdk);
    }

    @Override
    public Result<String> createUserByPay(CreateUserByPayDTO createUserByPayDTO, String username, String account, String password, Integer server) {
        if (username == null || account == null || password == null
                || username.contains("|") || account.contains("|") || password.contains("|")) {
            return Result.paramError("用户名，账号，密码不能为空且不能包含 | 字符");
        }
        if (createUserByPayDTO.getAgent() != null && createUserByPayDTO.getAgent() != 0) {
            var proUser = proUserMapper.selectById(createUserByPayDTO.getAgent());
            if (proUser == null) {
                return Result.notFound("代理商不存在");
            }
        }

        if (accountMapper.selectCount(Wrappers.<AccountEntity>lambdaQuery()
                .eq(AccountEntity::getAccount, account)) > 0) {
            return Result.forbidden("账号已存在，请直接登录");
        }

        var bill = payService.createOrder(1.0, createUserByPayDTO.getPayType(), "/auth/user/");
        if (bill == null) {
            return Result.failed("支付服务未开启或创建订单失败");
        }
        long agentId = createUserByPayDTO.getAgent() != null ? createUserByPayDTO.getAgent() : 0L;
        bill.setType("register")
                .setParam(username + "|" + account + "|" + password + "|" + (server != null ? server : 0) + "|" + agentId);
        billMapper.updateById(bill);

        return Result.success(bill.getPayUrl(), "请在支付成功后直接登录");
    }

    @Override
    public Result<UserLoginVO> userLogin(String account, String password) {
        if (account == null || password == null || account.isBlank() || password.isBlank()) {
            return Result.unauthorized("请输入账号密码");
        }

        var user = accountMapper.selectOne(
                Wrappers.<AccountEntity>lambdaQuery()
                        .eq(AccountEntity::getAccount, account)
                        .eq(AccountEntity::getPassword, password)
        );

        if (user != null) {
            if (Integer.valueOf(1).equals(user.getDelete())) {
                return Result.forbidden("账号已被删除，请联系管理员解除");
            }
            return Result.success(new UserLoginVO(JWTUtils.generateTokenForUser(user)), "登录成功");
        } else {
            return Result.unauthorized("账号或密码错误");
        }
    }

    @Override
    public Result<AccountDTO> showMyAccount(Long id) {
        var account = accountMapper.selectById(id);
        if (account == null) {
            return Result.notFound("不存在的账号");
        }
        TaskServiceImpl.ensureProtocolSafeConfig(account);
        if (account.getNotice() != null) {
            account.getNotice().getFeishu();
        }
        AccountDTO dto = AccountConvert.INSTANCE.toAccountDTO(account);
        // 脱敏：不向用户端暴露 B 服绑定的真实设备 Token
        dto.setBLimitDevice(new java.util.ArrayList<>());
        return Result.success(dto, "获取成功");
    }

    @Override
    public Result<String> updateMyAccount(Long id, AccountDTO accountDTO) {
        var newAccount = AccountConvert.INSTANCE.toAccountEntity(accountDTO);
        var oldAccount = accountMapper.selectById(id);
        if (oldAccount == null) {
            return Result.notFound("不存在的账号");
        }

        if (newAccount.getName() != null && !newAccount.getName().isBlank()) {
            oldAccount.setName(newAccount.getName());
        }
        if (newAccount.getConfig() != null) {
            // 保留原有 rogue 配置避免覆盖为 null 导致速通崩溃
            if (newAccount.getConfig().getRogue() == null && oldAccount.getConfig() != null) {
                newAccount.getConfig().setRogue(oldAccount.getConfig().getRogue());
            }
            oldAccount.setConfig(newAccount.getConfig());
        }
        if (newAccount.getActive() != null) {
            oldAccount.setActive(newAccount.getActive());
        }
        if (newAccount.getNotice() != null) {
            oldAccount.setNotice(newAccount.getNotice());
        }
        oldAccount.setUpdateTime(LocalDateTime.now());
        TaskServiceImpl.ensureProtocolSafeConfig(oldAccount);
        accountMapper.updateById(oldAccount);

        return Result.success("更新成功");
    }

    @Override
    public Result<String> updateAccountAndPassword(Long id, String account, String password, Long server) {
        if (account == null || account.isBlank() || password == null || password.isBlank() || server == null) {
            return Result.paramError("不允许为空");
        }

        var existingList = accountMapper.selectList(
                Wrappers.<AccountEntity>lambdaQuery()
                        .eq(AccountEntity::getAccount, account)
        );
        boolean usedByOther = existingList.stream().anyMatch(a -> !Objects.equals(a.getId(), id));
        if (usedByOther) {
            return Result.forbidden("此账号已经被使用");
        }

        var accountEntity = accountMapper.selectById(id);
        if (accountEntity == null) {
            return Result.notFound("不存在的账号");
        }

        if (server == 0L) {
            if (httpService.isOfficialAccountWork(account, password)) {
                accountEntity.setAccount(account);
                accountEntity.setPassword(password);
                accountEntity.setServer(server);
                accountEntity.setUpdateTime(LocalDateTime.now());
                accountMapper.updateById(accountEntity);
            } else {
                return Result.unauthorized("验证失败，账号或密码错误");
            }
        } else if (server == 1L) {
            if (httpService.isBiliAccountWork(account, password)) {
                accountEntity.setAccount(account);
                accountEntity.setPassword(password);
                accountEntity.setServer(server);
                accountEntity.setFreeze(0);
                if (accountEntity.getBLimitDevice() != null) {
                    accountEntity.getBLimitDevice().clear();
                }
                accountEntity.setUpdateTime(LocalDateTime.now());
                accountMapper.updateById(accountEntity);
            } else {
                return Result.unauthorized("验证失败，账号或密码错误");
            }
        } else {
            return Result.paramError("不支持的服务器类型");
        }

        return Result.success("更新成功");
    }

    @Override
    public Result<String> freezeMyAccount(Long id) {
        var account = accountMapper.selectById(id);
        if (account != null) {
            account.setFreeze(1);
            accountMapper.updateById(account);
            dynamicInfo.getUserSanInfoMap().remove(account.getId());
            taskService.forceHaltTask(account.getId());
            return Result.success("冻结成功");
        }
        return Result.notFound("不存在的账号");
    }

    @Override
    public Result<String> unfreezeMyAccount(Long id) {
        var account = accountMapper.selectById(id);
        if (account != null) {
            account.setFreeze(0);
            accountMapper.updateById(account);
            if (dynamicInfo.getUserSanInfoMap().containsKey(account.getId())) {
                dynamicInfo.setUserSanZero(account.getId());
            } else {
                dynamicInfo.setUserSan(account.getId(), 0, 135);
            }
            return Result.success("解冻成功");
        }
        return Result.notFound("不存在的账号");
    }

    @Override
    public Result<PageQueryVO<LogDTO>> showMyLog(String account, Long current, Long size) {
        PageQueryVO<LogDTO> page = logService.queryLogByAccount(account, current, size);
        if (page != null && page.getRecords() != null) {
            for (LogDTO record : page.getRecords()) {
                // 源头脱敏：用户日志禁止透出真实设备 Token 与密码
                if (record.getFrom() != null && !"SYSTEM".equalsIgnoreCase(record.getFrom())) {
                    record.setFrom("CLOUD");
                }
                record.setPassword("");
            }
        }
        return Result.success(page, "获取成功");
    }

    @Override
    public Result<UserStatusSTO> showMyStatus(Long id) {
        var user = accountMapper.selectById(id);
        if (user == null) {
            return Result.notFound("不存在的账号");
        }
        if (Integer.valueOf(1).equals(user.getFreeze())) {
            return Result.success(new UserStatusSTO("账号已被冻结，若需继续托管请先解冻"), "获取成功");
        }

        if (dynamicInfo.getFreezeUserInfoMap().containsKey(id)) {
            return Result.success(new UserStatusSTO("发生冲突，账号强制冷却，稍后将自动重试作战"), "获取成功");
        }

        int index = 0;
        for (Long waiter : dynamicInfo.getWaitUserList()) {
            if (Objects.equals(waiter, id)) {
                if (index != 0) {
                    return Result.success(new UserStatusSTO("前方还有" + index + "个账号，请耐心等待"), "获取成功");
                }
                return Result.success(new UserStatusSTO("等待空闲设备响应，即将作战，请勿顶号"), "获取成功");
            }
            index++;
        }

        if (dynamicInfo.getWorkUserList().contains(id)) {
            return Result.success(new UserStatusSTO("正在作战中，请勿顶号"), "获取成功");
        }

        var userSan = dynamicInfo.getUserSanInfoMap().get(id);
        if (userSan == null) {
            return Result.success(new UserStatusSTO("无法获取理智状态，请尝试使用立即作战重新校准理智"), "获取成功");
        }
        int remaining = Math.max(0, userSan.getMaxSan() - userSan.getSan());
        LocalDateTime nextTime = LocalDateTime.now().plusMinutes(remaining * 6L);
        String nextTimeStr = nextTime.format(DateTimeFormatter.ofPattern("HH:mm"));
        return Result.success(new UserStatusSTO("下一轮作战最迟将于" + nextTimeStr + "开始"), "获取成功");
    }

    @Override
    public Result<String> showMySan(Long id) {
        String ans;
        if (dynamicInfo.getFreezeUserInfoMap().containsKey(id)) {
            ans = "账号冻结中";
        } else if (dynamicInfo.getWorkUserList().contains(id)) {
            ans = "等待作战结束以校准理智";
        } else if (!dynamicInfo.getUserSanInfoMap().containsKey(id)) {
            ans = "出现严重错误，请立即使用立即作战以校准";
        } else {
            var userSan = dynamicInfo.getUserSanInfoMap().get(id);
            ans = userSan.getSan() + "/" + userSan.getMaxSan();
        }
        return Result.success(ans, "获取成功");
    }

    @Override
    public Result<String> useCDK(Long id, String cdk) {
        return cdkService.activateCDK(id, cdk);
    }

    @Override
    public Result<String> getWechatQRCode(Long id) {
        Result<String> result = new Result<>();
        if (enableWxPusher) {
            var account = accountMapper.selectById(id);
            if (account == null) {
                return result.setCode(403).setMsg("账号不存在");
            }
            CreateQrcodeReq createQrcodeReq = new CreateQrcodeReq();
            createQrcodeReq.setAppToken(appToken);
            createQrcodeReq.setExtra(String.valueOf(id));
            createQrcodeReq.setValidTime(3600);
            var qrcode = WxPusher.createAppTempQrcode(createQrcodeReq);
            if (qrcode.isSuccess()) {
                return result.setCode(200).setMsg("success").setData(qrcode.getData().getUrl());
            }
            return result.setCode(403).setMsg("获取二维码失败");
        }
        return result.setCode(403).setMsg("未开启微信推送");
    }

    @Override
    public Result<String> forceHalt(Long id) {
        taskService.forceHaltTask(id);
        return Result.success("执行成功");
    }

    @Override
    public Result<String> startNow(Long id) {
        return Result.success(accountService.forceFightAccount(id, false));
    }

    @Override
    public Result<Integer> getRefresh(Long id) {
        var account = accountMapper.selectById(id);
        if (account == null) {
            return Result.notFound("账号不存在");
        }
        return Result.success(account.getRefresh(), "获取成功");
    }

    @Override
    public Result<String> testMyFeishuWebhook(Long id, FeishuConfigDTO customConfig) {
        var account = accountMapper.selectById(id);
        if (account == null) {
            return Result.notFound("不存在的账号");
        }

        String webhook = null;
        String secret = null;
        if (customConfig != null && customConfig.getWebhook() != null && !customConfig.getWebhook().isBlank()) {
            webhook = customConfig.getWebhook().trim();
            secret = customConfig.getSecret() != null ? customConfig.getSecret().trim() : "";
        } else if (account.getNotice() != null && account.getNotice().getFeishu() != null) {
            Feishu saved = account.getNotice().getFeishu();
            webhook = saved.getText();
            secret = saved.getSecret();
        }

        if (webhook == null || webhook.isBlank()) {
            return Result.paramError("请先填写飞书自定义机器人 Webhook 地址");
        }

        String content = String.format(
                "**博士**: %s (`%s`)\n\n飞书 Webhook 通道连接正常。后续任务开始、作战完成、异常告警与高级资深干员提示将实时推送至此。",
                account.getName() != null ? account.getName() : account.getAccount(),
                account.getAccount()
        );
        return feishuService.sendCard(webhook, secret, "用户飞书推送测试", content, null, "SUCCESS");
    }

    @Override
    public Result<String> resetMyDynamicInfo(Long id) {
        return Result.success(accountService.resetAccountDynamicInfo(id));
    }
}
