package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.DeviceMapper;
import moe.dazecake.inquisition.mapper.mapstruct.AccountConvert;
import moe.dazecake.inquisition.model.dto.account.AccountDTO;
import moe.dazecake.inquisition.model.dto.log.AddLogDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.ActivationDateSet.ActivateConfig;
import moe.dazecake.inquisition.model.entity.ActivationDateSet.ActivationDate;
import moe.dazecake.inquisition.model.entity.ConfigEntitySet.ConfigEntity;
import moe.dazecake.inquisition.model.entity.ConfigEntitySet.Daily;
import moe.dazecake.inquisition.model.entity.ConfigEntitySet.Operator;
import moe.dazecake.inquisition.model.entity.ConfigEntitySet.Rogue;
import moe.dazecake.inquisition.model.entity.ConfigEntitySet.Skip;
import moe.dazecake.inquisition.model.entity.DeviceEntity;
import moe.dazecake.inquisition.model.local.UserSan;
import moe.dazecake.inquisition.model.local.WorkUser;
import moe.dazecake.inquisition.service.intf.TaskService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.Result;
import moe.dazecake.inquisition.utils.TimeUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

@Slf4j
@Service
public class TaskServiceImpl implements TaskService {

    private final ReentrantLock dispatchLock = new ReentrantLock();

    @Resource
    DeviceMapper deviceMapper;

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    LogServiceImpl logService;

    @Resource
    MessageServiceImpl messageService;

    @Resource
    HttpServiceImpl httpService;

    @Resource
    AccountMapper accountMapper;

    @Resource
    EmailServiceImpl emailService;

    @Value("${spring.mail.enable:false}")
    boolean enableMail;

    @Value("${spring.mail.to:}")
    String to;

    /**
     * 保证下发给 ArkLightsPlus (速通) 的 config 结构完整无空值，
     * 防止 cloud.lua 在 str2int(config.rogue.*) 处触发 Lua 崩溃。
     */
    public static void ensureProtocolSafeConfig(AccountEntity account) {
        if (account == null) {
            return;
        }
        if (account.getConfig() == null) {
            account.setConfig(new ConfigEntity());
        }
        if (account.getConfig().getDaily() == null) {
            account.getConfig().setDaily(new Daily());
        }
        if (account.getConfig().getRogue() == null) {
            account.getConfig().setRogue(new Rogue());
        }
        Rogue rogue = account.getConfig().getRogue();
        if (rogue.getOperator() == null) {
            rogue.setOperator(new Operator(-1, 99, 1));
        }
        if (rogue.getSkip() == null) {
            rogue.setSkip(new Skip(false, true, false, true, true, true));
        }
        if (account.getServer() == null) {
            account.setServer(0L);
        }
        if (account.getTaskType() == null || account.getTaskType().isBlank()) {
            account.setTaskType("daily");
        }
    }

    @Override
    public Result<AccountDTO> getTask(String deviceToken) {
        // 设备合法性检查（过滤已逻辑删除的设备）
        if (deviceToken == null || deviceToken.isBlank() || deviceMapper.selectOne(Wrappers.<DeviceEntity>lambdaQuery()
                .eq(DeviceEntity::getDeviceToken, deviceToken)
                .eq(DeviceEntity::getDelete, 0)) == null) {
            return Result.unauthorized("设备未授权");
        }

        dispatchLock.lock();
        try {
            // 重复请求检查
            Long existingWorker = dynamicInfo.getUserIdByDeviceToken(deviceToken);
            if (existingWorker != null) {
                AccountEntity workerAccount = accountMapper.selectById(existingWorker);
                if (workerAccount != null) {
                    ensureProtocolSafeConfig(workerAccount);
                    return Result.repeatSuccess(AccountConvert.INSTANCE.toAccountDTO(workerAccount), "重复获取");
                }
                dynamicInfo.removeWorkUser(existingWorker);
            }

            if (dynamicInfo.getWaitUserList().isEmpty()) {
                return Result.success("待分配队列为空");
            }

            AccountEntity selected = null;
            List<Long> waitSnapshot = new ArrayList<>(dynamicInfo.getWaitUserList());
            for (Long accountId : waitSnapshot) {
                AccountEntity account = accountMapper.selectById(accountId);
                if (account == null || Integer.valueOf(1).equals(account.getDelete())
                        || Integer.valueOf(1).equals(account.getFreeze())) {
                    dynamicInfo.getWaitUserList().removeIf(id -> Objects.equals(id, accountId));
                    continue;
                }

                // 时间检查，不在激活区间则移出等待队列
                if (!checkActivationTime(account)) {
                    dynamicInfo.getWaitUserList().removeIf(id -> Objects.equals(id, accountId));
                    continue;
                }

                // B服限制检查
                if (Long.valueOf(1L).equals(account.getServer())
                        && account.getBLimitDevice() != null && !account.getBLimitDevice().isEmpty()) {
                    String usedDeviceToken = account.getBLimitDevice().get(0);
                    if (!Objects.equals(usedDeviceToken, deviceToken)) {
                        if (dynamicInfo.getDeviceStatusMap().containsKey(usedDeviceToken)) {
                            continue;
                        } else {
                            account.getBLimitDevice().clear();
                            accountMapper.updateById(account);
                        }
                    }
                }

                // 重复分配任务检查
                if (dynamicInfo.getWorkUserList().contains(account.getId())) {
                    dynamicInfo.getWaitUserList().removeIf(id -> Objects.equals(id, accountId));
                    continue;
                }

                // 冷却判断，不处于冷却状态则命中
                if (!checkFreeze(account)) {
                    selected = account;
                    break;
                }
            }

            if (selected == null) {
                return Result.success("没有可用的任务");
            }

            ensureProtocolSafeConfig(selected);

            // 任务上锁，同时分配强制超时期限
            lockTask(deviceToken, selected);

            // 移出等待队列
            Long selectedId = selected.getId();
            dynamicInfo.getWaitUserList().removeIf(id -> Objects.equals(id, selectedId));

            // 理智归零
            dynamicInfo.setUserSanZero(selectedId);

            // 记录日志 & 异步推送消息
            log(deviceToken, selected, "INFO", "任务开始", "任务开始", null);
            messageService.push(selected, "任务开始", "请勿强行顶号，强行顶号将导致轮空");

            return Result.success(AccountConvert.INSTANCE.toAccountDTO(selected), "获取成功");
        } finally {
            dispatchLock.unlock();
        }
    }

    @Override
    public Result<String> completeTask(String deviceToken, String imageUrl) {
        var id = dynamicInfo.getUserIdByDeviceToken(deviceToken);
        if (id == null) {
            return Result.success("任务不存在");
        }

        var account = accountMapper.selectById(id);
        if (account == null) {
            dynamicInfo.removeWorkUser(id);
            return Result.success("任务不存在");
        }

        // 检查B服限制新增设备
        if (Long.valueOf(1L).equals(account.getServer())) {
            if (account.getBLimitDevice() == null) {
                account.setBLimitDevice(new ArrayList<>());
            }
            if (account.getBLimitDevice().isEmpty()) {
                account.getBLimitDevice().add(deviceToken);
                accountMapper.updateById(account);
            }
        }

        // 记录日志
        log(deviceToken, account, "INFO", "任务完成", "请查看上一条日志以查看状态", imageUrl);

        // 异步推送用户通知（含截图链接）
        messageService.push(account, "任务完成", "任务完成，可登陆面板查看作战结果", imageUrl);

        // 管理员推送（修复 || 与 && 优先级 Bug，同时推送邮件与飞书 Webhook）
        String taskType = account.getTaskType();
        if ("rogue".equals(taskType) || "rogue2".equals(taskType)) {
            if (enableMail && to != null && !to.isBlank()) {
                String msg = buildSafeHtmlNotice("肉鸽任务已完成", account, imageUrl);
                emailService.sendHtmlMail(to, "肉鸽任务完成", msg);
            }
            messageService.pushAdmin("肉鸽任务完成",
                    "用户名称: " + account.getName() + "\n用户账号: " + account.getAccount() + "\n服务器: " + account.getServer(),
                    imageUrl);
        }

        if ("sand_fire".equals(taskType)) {
            if (enableMail && to != null && !to.isBlank()) {
                String msg = buildSafeHtmlNotice("生息演算任务已完成", account, imageUrl);
                emailService.sendHtmlMail(to, "生息演算任务完成", msg);
            }
            messageService.pushAdmin("生息演算任务完成",
                    "用户名称: " + account.getName() + "\n用户账号: " + account.getAccount() + "\n服务器: " + account.getServer(),
                    imageUrl);
        }

        // 移除队列
        dynamicInfo.removeWorkUser(account.getId());

        return Result.success("success");
    }

    private String buildSafeHtmlNotice(String heading, AccountEntity account, String imageUrl) {
        String safeName = HtmlUtils.htmlEscape(Objects.requireNonNullElse(account.getName(), ""));
        String safeAcc = HtmlUtils.htmlEscape(Objects.requireNonNullElse(account.getAccount(), ""));
        String safeImg = HtmlUtils.htmlEscape(Objects.requireNonNullElse(imageUrl, ""));
        return "<p>" + heading + "</p>\n"
                + "<p>用户名称: " + safeName + "</p>\n"
                + "<p>用户账号: " + safeAcc + "</p>\n"
                + "<p>服务器: " + account.getServer() + "</p>\n"
                + (safeImg.startsWith("http") ? "<img src=\"" + safeImg + "\" alt=\"screenshots\">" : "");
    }

    @Override
    public Result<String> failTask(String deviceToken, String type, String imageUrl) {
        var id = dynamicInfo.getUserIdByDeviceToken(deviceToken);
        if (id == null) {
            return Result.success("任务不存在");
        }

        var account = accountMapper.selectById(id);
        if (account == null) {
            dynamicInfo.removeWorkUser(id);
            return Result.success("任务不存在");
        }

        String safeType = Objects.requireNonNullElse(type, "");

        // 记录日志
        log(deviceToken, account, "WARN", "任务失败", "任务失败,请查看上一条日志检查原因: " + safeType, imageUrl);

        // 移除队列
        dynamicInfo.removeWorkUser(account.getId());

        // 异常处理
        errorHandle(account, deviceToken, safeType);

        // 推送消息（含截图链接）
        messageService.push(account, "任务失败", "任务失败，请登陆面板查看失败原因" + (safeType.isBlank() ? "" : "（" + safeType + "）"), imageUrl);

        return Result.success("success");
    }

    @Override
    public Result<String> tempInsertTask(Long id) {
        if (id == null) {
            return Result.paramError("账号ID不能为空");
        }
        if (dynamicInfo.getWaitUserList().contains(id)) {
            dynamicInfo.moveWaitUserToFront(id);
        }
        return Result.success("插队成功");
    }

    @Override
    public Result<String> tempRemoveTask(Long id) {
        if (id != null && dynamicInfo.getWaitUserList().contains(id)) {
            forceHaltTask(id);
            return Result.success("成功移出队列");
        }
        return Result.notFound("未找到该账号");
    }

    @Override
    public Result<String> forceLoadAllTask() {
        dispatchLock.lock();
        try {
            List<Long> ids = accountMapper.selectList(
                    Wrappers.<AccountEntity>lambdaQuery()
                            .eq(AccountEntity::getDelete, 0)
                            .eq(AccountEntity::getFreeze, 0)
                            .eq(AccountEntity::getTaskType, "daily")
                            .ge(AccountEntity::getExpireTime, LocalDateTime.now())
            ).stream().map(AccountEntity::getId).toList();

            dynamicInfo.getWaitUserList().clear();
            dynamicInfo.getWaitUserList().addAll(ids);
        } finally {
            dispatchLock.unlock();
        }

        logService.logInfo("任务列表刷新", "管理员强制刷新了任务队列");
        return Result.success("载入成功");
    }

    @Override
    public Result<String> forceUnlockOneTask(String deviceToken) {
        Long userId = dynamicInfo.getUserIdByDeviceToken(deviceToken);
        if (userId != null) {
            forceHaltTask(userId);
        }
        return Result.success("解锁成功");
    }

    @Override
    public Result<String> forceUnlockTaskList() {
        dispatchLock.lock();
        try {
            for (WorkUser workUser : dynamicInfo.getWorkUserInfoMap().values()) {
                if (workUser.getDeviceToken() != null && !dynamicInfo.getHaltList().contains(workUser.getDeviceToken())) {
                    dynamicInfo.getHaltList().add(workUser.getDeviceToken());
                }
            }
            dynamicInfo.getWorkUserList().clear();
            dynamicInfo.getWorkUserInfoMap().clear();
        } finally {
            dispatchLock.unlock();
        }

        logService.logInfo("强制解锁", "管理员强制解锁释放整个上锁队列");
        return Result.success("强制解锁成功");
    }

    @Override
    public boolean checkActivationTime(AccountEntity account) {
        if (account == null || account.getActive() == null) {
            return true;
        }
        ActivationDate active = account.getActive();
        DayOfWeek dayOfWeek = LocalDate.now().getDayOfWeek();
        ActivateConfig config = switch (dayOfWeek) {
            case MONDAY -> active.getMonday();
            case TUESDAY -> active.getTuesday();
            case WEDNESDAY -> active.getWednesday();
            case THURSDAY -> active.getThursday();
            case FRIDAY -> active.getFriday();
            case SATURDAY -> active.getSaturday();
            case SUNDAY -> active.getSunday();
        };
        if (config == null) {
            return true;
        }
        if (!config.isEnable()) {
            return false;
        }
        if (config.getDetail() != null && !config.getDetail().isEmpty()) {
            for (String range : config.getDetail()) {
                if (range == null || !range.contains("-")) {
                    continue;
                }
                String[] time = range.split("-");
                if (time.length == 2 && TimeUtil.isInTime(time[0].trim(), time[1].trim())) {
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public boolean checkFreeze(AccountEntity account) {
        LocalDateTime until = dynamicInfo.getFreezeUserInfoMap().get(account.getId());
        if (until != null) {
            if (until.isBefore(LocalDateTime.now())) {
                dynamicInfo.getFreezeUserInfoMap().remove(account.getId());
                return false;
            }
            return true;
        }
        return false;
    }

    @Override
    public void lockTask(String deviceToken, AccountEntity account) {
        LocalDateTime now = LocalDateTime.now();
        String taskType = Objects.requireNonNullElse(account.getTaskType(), "daily");
        LocalDateTime expireAt = switch (taskType) {
            case "rogue", "rogue2" -> now.plusHours(72);
            case "sand_fire" -> now.plusHours(24);
            default -> now.plusHours(2);
        };
        dynamicInfo.addWorkUser(account.getId(), deviceToken, expireAt);
    }

    @Override
    public void log(String deviceToken, AccountEntity account, String level, String title,
                    String content, String imgUrl) {
        var addLogDTO = new AddLogDTO();
        String type = switch (Objects.requireNonNullElse(account.getTaskType(), "daily")) {
            case "daily" -> "每日";
            case "rogue", "rogue2" -> "肉鸽";
            case "sand_fire" -> "生息演算";
            default -> "";
        };

        String detail = "[" + type + "] [" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) + "] "
                + type + content;

        addLogDTO.setLevel(level)
                .setTaskType(account.getTaskType())
                .setTitle(title)
                .setDetail(detail)
                .setImageUrl(imgUrl)
                .setFrom(deviceToken)
                .setServer(account.getServer())
                .setName(account.getName())
                .setAccount(account.getAccount());

        logService.addLog(addLogDTO, false);
    }

    @Override
    public void errorHandle(AccountEntity account, String deviceToken, String type) {
        String safeType = Objects.requireNonNullElse(type, "");
        switch (safeType) {
            case "lineBusy" -> {
                dynamicInfo.getFreezeUserInfoMap().put(account.getId(), LocalDateTime.now().plusHours(1));
                if (!dynamicInfo.getWaitUserList().contains(account.getId())) {
                    dynamicInfo.getWaitUserList().add(account.getId());
                }
            }
            case "accountError" -> {
                if (Long.valueOf(0L).equals(account.getServer())) {
                    if (httpService.isOfficialAccountWork(account.getAccount(), account.getPassword())) {
                        dynamicInfo.getFreezeUserInfoMap().put(account.getId(), LocalDateTime.now().plusHours(1));
                        if (!dynamicInfo.getWaitUserList().contains(account.getId())) {
                            dynamicInfo.getWaitUserList().add(account.getId());
                        }
                    } else {
                        account.setFreeze(1);
                        accountMapper.updateById(account);
                        dynamicInfo.getUserSanInfoMap().remove(account.getId());
                        messageService.push(account, "账号异常", "您的账号密码有误，请在面板更新正确的账号密码，否则托管将无法继续进行");
                    }
                } else if (Long.valueOf(1L).equals(account.getServer())) {
                    if (httpService.isBiliAccountWork(account.getAccount(), account.getPassword())) {
                        messageService.push(account, "账号异常", "您近期登陆的设备较多，已被B服限制登陆，请立即修改密码并于面板更新密码,否则托管可能将无法继续进行");
                    } else {
                        account.setFreeze(1);
                        accountMapper.updateById(account);
                        dynamicInfo.getUserSanInfoMap().remove(account.getId());
                        messageService.push(account, "账号异常", "您的账号密码有误，请在面板更新正确的账号密码，否则托管将无法继续进行");
                    }
                }
            }
            default -> {
                dynamicInfo.getFreezeUserInfoMap().put(account.getId(), LocalDateTime.now().plusMinutes(10));
                if (!dynamicInfo.getWaitUserList().contains(account.getId())) {
                    dynamicInfo.getWaitUserList().add(account.getId());
                }
            }
        }
    }

    @Override
    public void forceHaltTask(Long id) {
        if (id == null) {
            return;
        }
        dispatchLock.lock();
        try {
            dynamicInfo.getWaitUserList().removeIf(waiter -> Objects.equals(waiter, id));
            WorkUser workUser = dynamicInfo.getWorkUserInfoMap().get(id);
            if (workUser != null || dynamicInfo.getWorkUserList().contains(id)) {
                String waitHaltDevice = workUser != null ? workUser.getDeviceToken() : null;
                dynamicInfo.removeWorkUser(id);
                if (waitHaltDevice != null && !dynamicInfo.getHaltList().contains(waitHaltDevice)) {
                    dynamicInfo.getHaltList().add(waitHaltDevice);
                }
            }
            dynamicInfo.getFreezeUserInfoMap().remove(id);
        } finally {
            dispatchLock.unlock();
        }
    }

    @Override
    public void calculatingSan() {
        List<Long> userIds = new ArrayList<>(dynamicInfo.getUserSanInfoMap().keySet());
        LocalDateTime now = LocalDateTime.now();

        for (Long id : userIds) {
            var account = accountMapper.selectById(id);
            if (account == null || Integer.valueOf(1).equals(account.getDelete())
                    || Integer.valueOf(1).equals(account.getFreeze())) {
                dynamicInfo.getUserSanInfoMap().remove(id);
                continue;
            }

            if (account.getExpireTime() != null && account.getExpireTime().isBefore(now)) {
                dynamicInfo.getUserSanInfoMap().remove(id);
                messageService.push(account, "到期提醒", "您的账号已到期，作战已暂停，若仍需托管请及时续费");
                continue;
            }

            dynamicInfo.addUserSan(id, 1);

            UserSan userSan = dynamicInfo.getUserSanInfoMap().get(id);
            if (userSan == null) {
                continue;
            }
            int san = userSan.getSan();
            int maxSan = userSan.getMaxSan();

            if (san >= maxSan - 40) {
                dynamicInfo.getWaitUserList().removeIf(waiter -> Objects.equals(waiter, account.getId()));
                dynamicInfo.getWaitUserList().add(account.getId());

                messageService.push(account, "等待分配作战服务器", "您的理智已达到 " + san
                        + "，等待分配作战服务器中，分配完成后将会自动开始作战");

                dynamicInfo.setUserSanZero(id);
            }

            if (san == maxSan - 45) {
                messageService.push(account, "作战预告", "您的账号最快将在30分钟后开始作战，若您当前仍在线，请注意合理把握时间，避免被强制下线\n\n"
                        + "若您需要轮空本次作战，请前往面板-->冻结账号来进行轮空\n\n"
                        + "当前理智: " + san + "/" + maxSan + "\n\n"
                        + "(可能存在误差，仅供参考)");
            }
        }
    }
}
