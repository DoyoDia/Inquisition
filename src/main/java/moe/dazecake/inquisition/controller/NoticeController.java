package moe.dazecake.inquisition.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import moe.dazecake.inquisition.annotation.Login;
import moe.dazecake.inquisition.model.dto.notice.CreateAnnounceDTO;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.service.impl.NoticeServiceImpl;
import moe.dazecake.inquisition.service.intf.FeishuService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.Result;
import moe.dazecake.inquisition.utils.RunScript;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Objects;

@Tag(name = "公告与推送接口")
@ResponseBody
@RestController
public class NoticeController {

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    NoticeServiceImpl noticeService;

    @Resource
    FeishuService feishuService;

    @Resource
    RunScript runScript;

    @Login
    @Operation(summary = "创建一条公告")
    @PostMapping("/createAnnouncement")
    public Result<String> createAnnouncement(@RequestBody CreateAnnounceDTO createAnnounceDTO) {
        noticeService.createAnnouncement(createAnnounceDTO);
        runScript.persistSnapshot();
        return Result.success("创建成功");
    }

    @Operation(summary = "健康探针")
    @GetMapping("/")
    public Result<String> rootHealth() {
        return Result.success("Inquisition v2.0.0 running");
    }

    @Operation(summary = "获取公告")
    @GetMapping("/getAnnouncement")
    public Result<HashMap<String, String>> getAnnouncement() {
        return Result.success(new HashMap<>(dynamicInfo.getAnnouncement()), "获取成功");
    }

    @Login
    @Operation(summary = "获取管理员飞书 Webhook 配置")
    @GetMapping("/getAdminFeishuConfig")
    public Result<FeishuConfigDTO> getAdminFeishuConfig() {
        FeishuConfigDTO config = dynamicInfo.getAdminFeishuConfig();
        if (config == null) {
            config = new FeishuConfigDTO(false, "", "");
        }
        return Result.success(config, "获取成功");
    }

    @Login
    @Operation(summary = "更新管理员飞书 Webhook 配置")
    @PostMapping("/updateAdminFeishuConfig")
    public Result<String> updateAdminFeishuConfig(@RequestBody FeishuConfigDTO configDTO) {
        if (configDTO == null) {
            return Result.paramError("配置不能为空");
        }
        String webhook = Objects.requireNonNullElse(configDTO.getWebhook(), "").trim();
        String secret = Objects.requireNonNullElse(configDTO.getSecret(), "").trim();
        boolean enable = Boolean.TRUE.equals(configDTO.getEnable());

        if (enable && !feishuService.isValidWebhookUrl(webhook)) {
            return Result.paramError("无效的飞书 Webhook 地址，请填写飞书/Lark 官方自定义机器人 Webhook URL");
        }

        dynamicInfo.setAdminFeishuConfig(new FeishuConfigDTO(enable, webhook, secret));
        runScript.persistSnapshot();
        return Result.success("管理员飞书推送配置已保存");
    }

    @Login
    @Operation(summary = "测试管理员飞书 Webhook 推送")
    @PostMapping("/testAdminFeishuWebhook")
    public Result<String> testAdminFeishuWebhook(@RequestBody(required = false) FeishuConfigDTO configDTO) {
        FeishuConfigDTO effective = (configDTO != null && configDTO.getWebhook() != null && !configDTO.getWebhook().isBlank())
                ? configDTO
                : dynamicInfo.getAdminFeishuConfig();

        if (effective == null || effective.getWebhook() == null || effective.getWebhook().isBlank()) {
            return Result.paramError("请先填写管理员飞书 Webhook 地址");
        }

        return feishuService.sendCard(
                effective.getWebhook().trim(),
                Objects.requireNonNullElse(effective.getSecret(), "").trim(),
                "管理员飞书推送测试",
                "管理端飞书 Webhook 通道连接正常。后续设备离线告警、设备自动扩缩容及特殊任务完成战报将推送至此。",
                null,
                "SUCCESS"
        );
    }
}
