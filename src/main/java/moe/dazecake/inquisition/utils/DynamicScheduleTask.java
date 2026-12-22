package moe.dazecake.inquisition.utils;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.DeviceMapper;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.DeviceEntity;
import moe.dazecake.inquisition.service.impl.ChinacServiceImpl;
import moe.dazecake.inquisition.service.impl.LogServiceImpl;
import moe.dazecake.inquisition.service.impl.MessageServiceImpl;
import moe.dazecake.inquisition.service.impl.TaskServiceImpl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronTrigger;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Slf4j
@Configuration
public class DynamicScheduleTask implements SchedulingConfigurer {

    private static final int DEVICE_OFFLINE_WARN_TICKS = -60;     // 5 min (60 * 5s)
    private static final int DEVICE_OFFLINE_REMOVE_TICKS = -17280; // 24 hours (17280 * 5s)

    @Resource
    ThreadPoolTaskScheduler taskScheduler;

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    RunScript runScript;

    @Resource
    AccountMapper accountMapper;

    @Resource
    DeviceMapper deviceMapper;

    @Resource
    LogServiceImpl logService;

    @Resource
    MessageServiceImpl messageService;

    @Resource
    TaskServiceImpl taskService;

    @Resource
    ChinacServiceImpl chinacService;

    @Value("${inquisition.chinac.enableAutoDeviceManage:false}")
    boolean enableAutoDeviceManage;

    @Value("${inquisition.chinac.maxPlayerInDevice:25}")
    Integer maxPlayerInDevice;

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        taskRegistrar.setTaskScheduler(taskScheduler);

        // 1. 队列巡检去重（每1分钟）
        taskRegistrar.addTriggerTask(
                () -> dynamicInfo.deduplicateWaitUserList(),
                triggerContext -> new CronTrigger("0 */1 * * * *").nextExecution(triggerContext)
        );

        // 2. 理智刷新（每6分钟）
        taskRegistrar.addTriggerTask(
                () -> taskService.calculatingSan(),
                triggerContext -> new CronTrigger("0 */6 * * * *").nextExecution(triggerContext)
        );

        // 3. 设备离线监控（每5秒）
        taskRegistrar.addTriggerTask(
                this::monitorDeviceHeartbeats,
                triggerContext -> new CronTrigger("0/5 * * * * ?").nextExecution(triggerContext)
        );

        // 4. 任务超时检测（每5分钟）
        taskRegistrar.addTriggerTask(
                this::checkExpiredTasks,
                triggerContext -> new CronTrigger("0 0/5 * * * ?").nextExecution(triggerContext)
        );

        // 5. 账号过期提醒（每日20:00）
        taskRegistrar.addTriggerTask(
                this::notifyExpiringAccounts,
                triggerContext -> new CronTrigger("0 0 20 * * ?").nextExecution(triggerContext)
        );

        // 6. 账号冻结提醒（每日20:00）
        taskRegistrar.addTriggerTask(
                this::notifyFrozenAccounts,
                triggerContext -> new CronTrigger("0 0 20 * * ?").nextExecution(triggerContext)
        );

        // 7. 每日刷新次数重置（每日00:00）
        taskRegistrar.addTriggerTask(
                this::resetDailyRefreshQuota,
                triggerContext -> new CronTrigger("0 0 0 * * ?").nextExecution(triggerContext)
        );

        // 8. 动态设备管理（每日20:00）
        taskRegistrar.addTriggerTask(
                this::manageChinacDevices,
                triggerContext -> new CronTrigger("0 0 20 * * ?").nextExecution(triggerContext)
        );

        // 9. 异常账号理智检修（每日04:00）
        taskRegistrar.addTriggerTask(
                this::repairAbnormalAccounts,
                triggerContext -> new CronTrigger("0 0 4 * * ?").nextExecution(triggerContext)
        );

        // 10. 运行时内存状态定期快照（每10分钟，防止意外断电/SIGKILL丢状态）
        taskRegistrar.addTriggerTask(
                () -> runScript.persistSnapshot(),
                triggerContext -> new CronTrigger("0 */10 * * * *").nextExecution(triggerContext)
        );
    }

    private void monitorDeviceHeartbeats() {
        List<String> tokens = new ArrayList<>(dynamicInfo.getDeviceCounterMap().keySet());
        for (String token : tokens) {
            Integer current = dynamicInfo.getDeviceCounterMap().computeIfPresent(token, (k, v) -> v - 1);
            if (current == null) {
                continue;
            }
            if (current == 0) {
                dynamicInfo.getDeviceStatusMap().put(token, 0);
            } else if (current == DEVICE_OFFLINE_WARN_TICKS) {
                var device = deviceMapper.selectOne(
                        Wrappers.<DeviceEntity>lambdaQuery()
                                .eq(DeviceEntity::getDeviceToken, token)
                                .eq(DeviceEntity::getDelete, 0)
                );
                if (device == null) {
                    continue;
                }
                String detail = "设备名称: " + device.getDeviceName() + "\n"
                        + "设备Token: " + device.getDeviceToken() + "\n"
                        + "时间: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
                logService.logWarn("设备离线", detail);
                messageService.pushAdmin("[审判庭] 设备离线", detail);
            } else if (current <= DEVICE_OFFLINE_REMOVE_TICKS) {
                dynamicInfo.getDeviceStatusMap().remove(token);
                dynamicInfo.getDeviceCounterMap().remove(token);

                var device = deviceMapper.selectOne(
                        Wrappers.<DeviceEntity>lambdaQuery()
                                .eq(DeviceEntity::getDeviceToken, token)
                );
                if (device != null) {
                    device.setDelete(1);
                    deviceMapper.updateById(device);
                    String detail = "设备名称: " + device.getDeviceName() + "\n"
                            + "设备Token: " + device.getDeviceToken() + "\n"
                            + "时间: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
                    logService.logWarn("设备移除", detail);
                    messageService.pushAdmin("[审判庭] 设备离线超24小时已自动移除", detail);
                }
            }
        }
    }

    private void checkExpiredTasks() {
        LocalDateTime nowTime = LocalDateTime.now();
        int count = 0;
        List<Long> workersSnapshot = new ArrayList<>(dynamicInfo.getWorkUserList());
        for (Long worker : workersSnapshot) {
            LocalDateTime expireTime = dynamicInfo.getWorkUserExpireTime(worker);
            if (expireTime != null && expireTime.isBefore(nowTime)) {
                logService.logWarn("任务超时", "账号ID: " + worker + " 超过执行时限，触发强制停机释放");
                taskService.forceHaltTask(worker);
                count++;
            }
        }
        if (count > 0) {
            log.info("【审判庭】 已处理超时任务数: {}", count);
        }
    }

    private void notifyExpiringAccounts() {
        log.info("【审判庭】 账号过期检测");
        var now = LocalDateTime.now();
        var accountList = accountMapper.selectList(Wrappers.<AccountEntity>lambdaQuery()
                .lt(AccountEntity::getExpireTime, now.plusDays(7))
                .gt(AccountEntity::getExpireTime, now)
                .eq(AccountEntity::getDelete, 0));
        for (AccountEntity account : accountList) {
            var msg = "您的托管账号将于 " + account.getExpireTime()
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) + " 过期，记得及时续费哦。";
            messageService.push(account, "【明日方舟】托管续费提醒", msg);
        }
    }

    private void notifyFrozenAccounts() {
        log.info("【审判庭】 账号冻结检测");
        var accountList = accountMapper.selectList(Wrappers.<AccountEntity>lambdaQuery()
                .gt(AccountEntity::getExpireTime, LocalDateTime.now())
                .eq(AccountEntity::getFreeze, 1)
                .eq(AccountEntity::getDelete, 0));
        for (AccountEntity account : accountList) {
            var msg = "您的账号仍处于冻结状态，若非手动冻结请及时检查账号状态，避免浪费账号托管时长";
            messageService.push(account, "【明日方舟】账号冻结提醒", msg);
        }
    }

    private void resetDailyRefreshQuota() {
        log.info("【审判庭】 每日刷新次数更新");
        accountMapper.update(null, Wrappers.<AccountEntity>lambdaUpdate()
                .set(AccountEntity::getRefresh, 1)
                .le(AccountEntity::getRefresh, 0)
                .eq(AccountEntity::getDelete, 0)
                .ge(AccountEntity::getExpireTime, LocalDateTime.now()));
    }

    private void manageChinacDevices() {
        if (!enableAutoDeviceManage) {
            return;
        }
        log.info("【审判庭】 动态设备管理检查");
        int maxPerDevice = (maxPlayerInDevice != null && maxPlayerInDevice > 0) ? maxPlayerInDevice : 25;
        long payedUserCount = accountMapper.selectCount(Wrappers.<AccountEntity>lambdaQuery()
                .ge(AccountEntity::getExpireTime, LocalDateTime.now())
                .eq(AccountEntity::getDelete, 0));
        var deviceList = deviceMapper.selectList(Wrappers.<DeviceEntity>lambdaQuery()
                .eq(DeviceEntity::getDelete, 0));

        if (deviceList.size() < payedUserCount / maxPerDevice) {
            var newDevice = chinacService.createDevice(
                    "cn-jsha-cloudphone-3", "805321", "PREPAID", 0, 1, null, null, null);
            if (newDevice == null || newDevice.isEmpty()) {
                messageService.pushAdmin("[审判庭] 设备增加失败提醒", "设备增加失败，请检查平台余额是否充足");
                return;
            }
            String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM_dd"));
            deviceMapper.insert(new DeviceEntity()
                    .setDeviceName("审判庭_" + time)
                    .setRegion("")
                    .setDeviceToken(newDevice.get(0))
                    .setChinac(1)
                    .setDelete(0));
            String text = "激活用户数量: " + payedUserCount + "\n"
                    + "设备数量: " + deviceList.size() + "\n"
                    + "已为您自动增添新设备，请留意扣费信息";
            messageService.pushAdmin("[审判庭] 设备增加提醒", text);
        }

        // 修复原反向冗余计算公式：多余设备数 = (总容量 - 付费用户数) / 单机容量
        long redundantDevices = ((long) deviceList.size() * maxPerDevice - payedUserCount) / maxPerDevice;
        deviceList.removeIf(device -> device.getChinac() == null || device.getChinac() != 1 || device.getExpireTime() == null);
        if (redundantDevices > 2) {
            deviceList.sort(Comparator.comparing(DeviceEntity::getExpireTime).reversed());
            int toSkip = (int) Math.min(redundantDevices - 2, deviceList.size());
            deviceList.subList(0, toSkip).clear();
        }

        for (DeviceEntity device : deviceList) {
            if (device.getExpireTime().isBefore(LocalDateTime.now().plusDays(7))) {
                if (chinacService.renewDevice(device.getRegion(), device.getDeviceToken(), 1)) {
                    messageService.pushAdmin("[审判庭] 设备续费提醒",
                            "续费设备: " + device.getDeviceName() + "\n已为您自动续费，请留意扣费信息");
                } else {
                    messageService.pushAdmin("[审判庭] 设备续费失败提醒",
                            "设备 " + device.getDeviceName() + " 自动续费失败，请检查平台余额是否充足");
                }
                break;
            }
        }
    }

    private void repairAbnormalAccounts() {
        log.info("【异常账号检测】 检测开始");
        var accountList = accountMapper.selectList(Wrappers.<AccountEntity>lambdaQuery()
                .eq(AccountEntity::getFreeze, 0)
                .eq(AccountEntity::getDelete, 0)
                .ge(AccountEntity::getExpireTime, LocalDateTime.now())
        );
        for (AccountEntity account : accountList) {
            if (!dynamicInfo.getUserSanInfoMap().containsKey(account.getId())) {
                log.info("【异常账号检测】 恢复异常账号理智状态: {} ({})", account.getName(), account.getAccount());
                dynamicInfo.setUserSan(account.getId(), 135, 135);
            }
        }
        log.info("【异常账号检测】 已完成所有异常账号自动检修");
    }
}
