package moe.dazecake.inquisition.utils;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.local.UserSan;
import moe.dazecake.inquisition.model.local.WorkUser;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MemoryInfo {

    //======================
    // 队列 仅存储用户ID
    //======================
    public List<Long> waitUserList = new CopyOnWriteArrayList<>();
    public List<Long> workUserList = new CopyOnWriteArrayList<>();
    public List<String> haltList = new CopyOnWriteArrayList<>();

    //======================
    // 队列关系映射表 用于映射队列关系信息
    //======================
    public Map<Long, UserSan> userSanInfoMap = new ConcurrentHashMap<>();
    public Map<Long, WorkUser> workUserInfoMap = new ConcurrentHashMap<>();
    public Map<Long, LocalDateTime> freezeUserInfoMap = new ConcurrentHashMap<>();

    //======================
    // 额外映射表 用于映射其他信息
    //======================
    public Map<String, Integer> deviceStatusMap = new ConcurrentHashMap<>();
    public Map<String, Integer> deviceCounterMap = new ConcurrentHashMap<>();
    public Map<String, String> announcement = new ConcurrentHashMap<>();

    // 管理员飞书 Webhook 运行时配置（持久化于 data.json）
    public FeishuConfigDTO adminFeishuConfig = new FeishuConfigDTO();
}
