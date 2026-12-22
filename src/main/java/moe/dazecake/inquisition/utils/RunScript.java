package moe.dazecake.inquisition.utils;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.AdminMapper;
import moe.dazecake.inquisition.mapper.DeviceMapper;
import moe.dazecake.inquisition.model.dto.chinac.ChinacPhoneEntity;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.AdminEntity;
import moe.dazecake.inquisition.model.entity.DeviceEntity;
import moe.dazecake.inquisition.service.impl.ChinacServiceImpl;
import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static moe.dazecake.inquisition.utils.JWTUtils.SECRET;

@Component
@Slf4j
public class RunScript implements ApplicationRunner {

    private static final Gson DATA_GSON = new GsonBuilder()
            .registerTypeAdapter(LocalDateTime.class,
                    (JsonSerializer<LocalDateTime>) (src, typeOfSrc, context) ->
                            new JsonPrimitive(src.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)))
            .registerTypeAdapter(LocalDateTime.class,
                    (JsonDeserializer<LocalDateTime>) (json, typeOfT, context) -> {
                        if (json.isJsonPrimitive()) {
                            return LocalDateTime.parse(json.getAsString(), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
                        }
                        // Backward-compatible with legacy Gson reflective LocalDateTime format
                        if (json.isJsonObject()) {
                            var obj = json.getAsJsonObject();
                            var date = obj.getAsJsonObject("date");
                            var time = obj.getAsJsonObject("time");
                            if (date != null && time != null) {
                                return LocalDateTime.of(
                                        date.get("year").getAsInt(),
                                        date.get("month").getAsInt(),
                                        date.get("day").getAsInt(),
                                        time.get("hour").getAsInt(),
                                        time.get("minute").getAsInt(),
                                        time.get("second").getAsInt(),
                                        time.has("nano") ? time.get("nano").getAsInt() : 0
                                );
                            }
                        }
                        return LocalDateTime.now();
                    })
            .create();

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    AccountMapper accountMapper;

    @Resource
    DeviceMapper deviceMapper;

    @Resource
    AdminMapper adminMapper;

    @Resource
    ChinacServiceImpl chinacService;

    @Value("${inquisition.secret:}")
    String secret;

    @Value("${inquisition.chinac.enableAutoDeviceManage:false}")
    boolean enableAutoDeviceManage;

    @Value("${inquisition.feishu.enable:false}")
    boolean defaultFeishuEnable;

    @Value("${inquisition.feishu.webhook:}")
    String defaultFeishuWebhook;

    @Value("${inquisition.feishu.secret:}")
    String defaultFeishuSecret;

    private Path getDataFilePath() {
        return Path.of(System.getProperty("user.dir"), "config", "data.json");
    }

    @Override
    public void run(ApplicationArguments args) {
        log.info("【审判庭初始化】 执行中...");
        ensureDefaultAdminExists();

        Path dataFile = getDataFilePath();
        if (Files.exists(dataFile)) {
            log.info("【审判庭初始化】 检测到数据文件，正在读取...");
            try {
                String json = Files.readString(dataFile, StandardCharsets.UTF_8);
                MemoryInfo loaded = DATA_GSON.fromJson(json, MemoryInfo.class);
                dynamicInfo.load(loaded);
                log.info("【审判庭初始化】 读取完成");
            } catch (Exception e) {
                log.error("【审判庭初始化】 读取 data.json 失败，将回退至数据库重新初始化", e);
                initFromDatabase();
            }
        } else {
            log.info("【审判庭初始化】 未检测到数据文件，正在初始化...");
            initFromDatabase();
        }

        // 若 data.json 中尚未配置管理员飞书 Webhook，则从 application.yml 继承默认配置
        FeishuConfigDTO currentFeishu = dynamicInfo.getAdminFeishuConfig();
        if (currentFeishu == null || (currentFeishu.getWebhook() == null || currentFeishu.getWebhook().isBlank())) {
            if (defaultFeishuWebhook != null && !defaultFeishuWebhook.isBlank()) {
                dynamicInfo.setAdminFeishuConfig(new FeishuConfigDTO(
                        defaultFeishuEnable,
                        defaultFeishuWebhook.trim(),
                        defaultFeishuSecret != null ? defaultFeishuSecret.trim() : ""
                ));
            }
        }

        if (secret != null && !secret.isBlank()) {
            SECRET = secret;
        } else {
            SECRET = RandomStringUtils.secure().nextAlphanumeric(32);
            log.info("【审判庭初始化】 已生成随机 secret，建议将其写入配置文件以保持重启后 Token 有效");
        }

        log.info("【审判庭初始化】 初始化完成");
    }

    private void ensureDefaultAdminExists() {
        List<AdminEntity> adminEntities = adminMapper.selectList(null);
        if (adminEntities.isEmpty()) {
            AdminEntity adminEntity = new AdminEntity();
            adminEntity.setUsername("root");
            adminEntity.setPassword("7966fd2201810e386e8407feaf09b4ea");
            adminEntity.setPermission("root");
            adminEntity.setDelete(0);
            adminMapper.insert(adminEntity);
            log.info("【审判庭初始化】 初始化管理员账号: root (默认密码 123456，请登录后立即修改)");
        }
    }

    private void initFromDatabase() {
        var devices = deviceMapper.selectList(
                Wrappers.<DeviceEntity>lambdaQuery()
                        .eq(DeviceEntity::getDelete, 0)
        );
        devices.forEach(device -> {
            if (device.getDeviceToken() != null) {
                dynamicInfo.getDeviceStatusMap().put(device.getDeviceToken(), 0);
                dynamicInfo.getDeviceCounterMap().put(device.getDeviceToken(), 1);
            }
        });

        if (enableAutoDeviceManage) {
            log.info("【审判庭初始化】 同步Chinac设备");
            var chinacDeviceList = chinacService.queryAllDeviceList();
            if (chinacDeviceList != null) {
                for (ChinacPhoneEntity chinacPhone : chinacDeviceList) {
                    if (!"PREPAID".equals(chinacPhone.getPayType())) {
                        continue;
                    }
                    if (deviceMapper.selectOne(Wrappers.<DeviceEntity>lambdaQuery()
                            .eq(DeviceEntity::getDeviceToken, chinacPhone.getId())) == null) {
                        var newDevice = new DeviceEntity();
                        Instant instant = Instant.ofEpochMilli(chinacPhone.getDueTime());
                        newDevice.setDeviceName(chinacPhone.getName())
                                .setDeviceToken(chinacPhone.getId())
                                .setRegion(chinacPhone.getRegion())
                                .setExpireTime(LocalDateTime.ofInstant(instant, ZoneId.systemDefault()))
                                .setDelete(0)
                                .setChinac(1);
                        deviceMapper.insert(newDevice);
                        log.info("【审判庭初始化】 同步设备 {}", newDevice.getDeviceToken());
                        dynamicInfo.getDeviceStatusMap().put(newDevice.getDeviceToken(), 0);
                        dynamicInfo.getDeviceCounterMap().put(newDevice.getDeviceToken(), 1);
                    }
                }
            }
        }

        for (AccountEntity account : accountMapper.selectList(Wrappers.<AccountEntity>lambdaQuery()
                .eq(AccountEntity::getDelete, 0)
                .eq(AccountEntity::getFreeze, 0)
                .eq(AccountEntity::getTaskType, "daily")
                .ge(AccountEntity::getExpireTime, LocalDateTime.now())
        )) {
            dynamicInfo.setUserSanZero(account.getId());
        }
    }

    public synchronized void persistSnapshot() {
        Path dataFile = getDataFilePath();
        try {
            Path parent = dataFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmpFile = dataFile.resolveSibling("data.json.tmp");
            String json = DATA_GSON.toJson(dynamicInfo.dump());
            Files.writeString(tmpFile, json, StandardCharsets.UTF_8);
            Files.move(tmpFile, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Path tmpFile = dataFile.resolveSibling("data.json.tmp");
                String json = DATA_GSON.toJson(dynamicInfo.dump());
                Files.writeString(tmpFile, json, StandardCharsets.UTF_8);
                Files.move(tmpFile, dataFile, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                log.error("【审判庭持久化】 保存 data.json 失败", ex);
            }
        }
    }

    @PreDestroy
    public void destroy() {
        log.info("【审判庭关闭】 正在保存数据...");
        persistSnapshot();
        log.info("【审判庭关闭】 数据保存完毕，服务端已正常关闭");
    }
}
