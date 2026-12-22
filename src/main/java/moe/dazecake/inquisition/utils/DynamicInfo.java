package moe.dazecake.inquisition.utils;

import jakarta.annotation.Resource;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.TaskDateSet.LockTask;
import moe.dazecake.inquisition.model.local.UserSan;
import moe.dazecake.inquisition.model.local.WorkUser;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
@Component
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
public class DynamicInfo extends MemoryInfo {

    @Resource
    AccountMapper accountMapper;

    public void load(MemoryInfo memoryInfo) {
        if (memoryInfo == null) {
            return;
        }
        this.waitUserList = memoryInfo.getWaitUserList() != null
                ? new CopyOnWriteArrayList<>(memoryInfo.getWaitUserList())
                : new CopyOnWriteArrayList<>();
        this.workUserList = memoryInfo.getWorkUserList() != null
                ? new CopyOnWriteArrayList<>(memoryInfo.getWorkUserList())
                : new CopyOnWriteArrayList<>();
        this.haltList = memoryInfo.getHaltList() != null
                ? new CopyOnWriteArrayList<>(memoryInfo.getHaltList())
                : new CopyOnWriteArrayList<>();
        this.userSanInfoMap = copyNonNullMap(memoryInfo.getUserSanInfoMap());
        this.workUserInfoMap = copyNonNullMap(memoryInfo.getWorkUserInfoMap());
        this.freezeUserInfoMap = copyNonNullMap(memoryInfo.getFreezeUserInfoMap());
        this.deviceStatusMap = copyNonNullMap(memoryInfo.getDeviceStatusMap());
        this.deviceCounterMap = copyNonNullMap(memoryInfo.getDeviceCounterMap());
        this.announcement = copyNonNullMap(memoryInfo.getAnnouncement());
        if (memoryInfo.getAdminFeishuConfig() != null) {
            this.adminFeishuConfig = new FeishuConfigDTO(
                    Boolean.TRUE.equals(memoryInfo.getAdminFeishuConfig().getEnable()),
                    Objects.requireNonNullElse(memoryInfo.getAdminFeishuConfig().getWebhook(), ""),
                    Objects.requireNonNullElse(memoryInfo.getAdminFeishuConfig().getSecret(), "")
            );
        }
    }

    private <K, V> ConcurrentHashMap<K, V> copyNonNullMap(Map<K, V> source) {
        ConcurrentHashMap<K, V> target = new ConcurrentHashMap<>();
        if (source != null) {
            source.forEach((k, v) -> {
                if (k != null && v != null) {
                    target.put(k, v);
                }
            });
        }
        return target;
    }

    public MemoryInfo dump() {
        return new MemoryInfo(
                new ArrayList<>(this.waitUserList),
                new ArrayList<>(this.workUserList),
                new ArrayList<>(this.haltList),
                new HashMap<>(this.userSanInfoMap),
                new HashMap<>(this.workUserInfoMap),
                new HashMap<>(this.freezeUserInfoMap),
                new HashMap<>(this.deviceStatusMap),
                new HashMap<>(this.deviceCounterMap),
                new HashMap<>(this.announcement),
                this.adminFeishuConfig != null
                        ? new FeishuConfigDTO(
                        Boolean.TRUE.equals(this.adminFeishuConfig.getEnable()),
                        Objects.requireNonNullElse(this.adminFeishuConfig.getWebhook(), ""),
                        Objects.requireNonNullElse(this.adminFeishuConfig.getSecret(), ""))
                        : new FeishuConfigDTO()
        );
    }

    public void deduplicateWaitUserList() {
        List<Long> unique = new ArrayList<>(new LinkedHashSet<>(this.waitUserList));
        this.waitUserList.clear();
        this.waitUserList.addAll(unique);
    }

    public void moveWaitUserToFront(Long userId) {
        if (userId == null) {
            return;
        }
        this.waitUserList.removeIf(id -> Objects.equals(id, userId));
        this.waitUserList.add(0, userId);
    }

    public ArrayList<AccountEntity> getAllWaitUserInfo() {
        List<Long> ids = new ArrayList<>(this.waitUserList);
        if (!ids.isEmpty()) {
            return new ArrayList<>(accountMapper.selectBatchIds(ids));
        }
        return new ArrayList<>();
    }

    public ArrayList<LockTask> getAllWorkUserInfo() {
        List<Long> ids = new ArrayList<>(this.workUserList);
        if (ids.isEmpty()) {
            return new ArrayList<>();
        }
        var workers = accountMapper.selectBatchIds(ids);
        var lockTasks = new ArrayList<LockTask>();
        for (var worker : workers) {
            WorkUser workUser = workUserInfoMap.get(worker.getId());
            if (workUser != null) {
                lockTasks.add(new LockTask(
                        workUser.getDeviceToken(),
                        worker,
                        workUser.getExpirationTime()));
            }
        }
        return lockTasks;
    }

    public void addWorkUser(Long userId, String deviceToken, LocalDateTime expireTime) {
        if (userId == null || deviceToken == null) {
            return;
        }
        if (!workUserList.contains(userId)) {
            workUserList.add(userId);
        }
        workUserInfoMap.put(userId, new WorkUser(deviceToken, expireTime));
    }

    public void removeWorkUser(Long userId) {
        if (userId == null) {
            return;
        }
        workUserList.removeIf(id -> Objects.equals(id, userId));
        workUserInfoMap.remove(userId);
    }

    public LocalDateTime getWorkUserExpireTime(Long userId) {
        WorkUser workUser = workUserInfoMap.get(userId);
        return workUser != null ? workUser.getExpirationTime() : null;
    }

    public Long getUserIdByDeviceToken(String deviceToken) {
        if (deviceToken == null) {
            return null;
        }
        for (Long id : workUserList) {
            WorkUser workUser = workUserInfoMap.get(id);
            if (workUser != null && deviceToken.equals(workUser.getDeviceToken())) {
                return id;
            }
        }
        return null;
    }

    public void setUserSan(Long userId, Integer san, Integer maxSan) {
        if (userId == null) {
            return;
        }
        int safeSan = san != null ? san : 0;
        int safeMaxSan = (maxSan != null && maxSan > 0) ? maxSan : 135;
        userSanInfoMap.put(userId, new UserSan(safeSan, safeMaxSan));
    }

    public void setUserSanZero(Long userId) {
        if (userId == null) {
            return;
        }
        userSanInfoMap.compute(userId, (k, existing) -> {
            if (existing == null) {
                return new UserSan(0, 135);
            }
            existing.setSan(0);
            return existing;
        });
    }

    public void addUserSan(Long userId, Integer san) {
        if (userId == null || san == null) {
            return;
        }
        userSanInfoMap.compute(userId, (k, existing) -> {
            if (existing == null) {
                log.warn("【审判庭】 存在未知用户的理智增加请求，用户ID：{}", userId);
                return new UserSan(0, 135);
            }
            existing.setSan(existing.getSan() + san);
            return existing;
        });
    }
}
