package moe.dazecake.inquisition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.DeviceMapper;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.DeviceEntity;
import moe.dazecake.inquisition.service.impl.FeishuServiceImpl;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.JWTUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class InquisitionApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DeviceMapper deviceMapper;

    @Autowired
    private AccountMapper accountMapper;

    @Autowired
    private DynamicInfo dynamicInfo;

    @Autowired
    private FeishuServiceImpl feishuService;

    private String adminToken;

    @BeforeEach
    void setUp() throws Exception {
        dynamicInfo.getWaitUserList().clear();
        dynamicInfo.getWorkUserList().clear();
        dynamicInfo.getWorkUserInfoMap().clear();
        dynamicInfo.getHaltList().clear();
        dynamicInfo.getFreezeUserInfoMap().clear();
        dynamicInfo.getUserSanInfoMap().clear();

        // Login as default admin root / 123456
        var loginResult = mockMvc.perform(post("/adminLogin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"root\",\"password\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode root = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        adminToken = root.path("data").path("token").asText();
        assertThat(adminToken).isNotBlank();
    }

    @Test
    void arkLightsProtocolCompatibilityTest() throws Exception {
        String deviceToken = "TESTDEVICE123456";
        deviceMapper.delete(null);
        accountMapper.delete(null);

        deviceMapper.insert(new DeviceEntity()
                .setDeviceName("测试云机")
                .setDeviceToken(deviceToken)
                .setChinac(0)
                .setDelete(0)
                .setExpireTime(LocalDateTime.now().plusDays(30)));

        // 1. Heartbeat when idle -> code 200
        mockMvc.perform(post("/heartBeat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":1,\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 2. getTask when empty -> MUST return data: null (critical for ArkLightsPlus Lua check!)
        mockMvc.perform(get("/getTask").param("deviceToken", deviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").doesNotExist());

        // 3. getTask with unauthorized device -> code 401
        mockMvc.perform(get("/getTask").param("deviceToken", "UNKNOWN_DEVICE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));

        // 4. Create account with null rogue config to prove protocol-safe guard populates numeric fields
        AccountEntity acc = new AccountEntity();
        acc.setName("罗德岛博士")
                .setAccount("13800138000")
                .setPassword("secret123")
                .setServer(0L)
                .setTaskType("daily")
                .setFreeze(0)
                .setDelete(0)
                .setExpireTime(LocalDateTime.now().plusDays(30));
        acc.getConfig().setRogue(null); // intentionally null!
        accountMapper.insert(acc);

        dynamicInfo.getWaitUserList().add(acc.getId());

        // 5. Heartbeat when task waiting -> code 201
        mockMvc.perform(post("/heartBeat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":1,\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201));

        // 6. getTask returns valid ArkLightsPlus task with integer server & non-null config.rogue integers
        mockMvc.perform(get("/getTask").param("deviceToken", deviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.account").value("13800138000"))
                .andExpect(jsonPath("$.data.server").value(0))
                .andExpect(jsonPath("$.data.taskType").value("daily"))
                .andExpect(jsonPath("$.data.config.rogue.coin").isNumber())
                .andExpect(jsonPath("$.data.config.rogue.level").isNumber())
                .andExpect(jsonPath("$.data.config.rogue.operator.index").isNumber())
                .andExpect(jsonPath("$.data.config.rogue.operator.num").isNumber())
                .andExpect(jsonPath("$.data.config.rogue.operator.skill").isNumber());

        // 7. Repeat getTask by same device -> code 201
        mockMvc.perform(get("/getTask").param("deviceToken", deviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(201));

        // 8. sanReport updates sanity & handles unknown token safely without NPE
        mockMvc.perform(post("/sanReport")
                        .param("san", "42")
                        .param("maxSan", "135")
                        .param("deviceToken", deviceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertThat(dynamicInfo.getUserSanInfoMap().get(acc.getId()).getSan()).isEqualTo(42);

        mockMvc.perform(post("/sanReport")
                        .param("san", "10")
                        .param("maxSan", "135")
                        .param("deviceToken", "NON_EXISTENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 9. Force halt triggers heartbeat code=500, haltComplete clears it
        dynamicInfo.getHaltList().add(deviceToken);
        mockMvc.perform(post("/heartBeat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":1001,\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));

        mockMvc.perform(post("/haltComplete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":1001,\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/heartBeat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":1,\"deviceToken\":\"" + deviceToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 10. completeTask unlocks device
        mockMvc.perform(post("/completeTask")
                        .param("deviceToken", deviceToken)
                        .param("imageUrl", "https://example.com/screen.png"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertThat(dynamicInfo.getUserIdByDeviceToken(deviceToken)).isNull();
    }

    @Test
    void feishuWebhookValidationSignAndAdminConfigTest() throws Exception {
        // URL validation
        assertThat(feishuService.isValidWebhookUrl("https://open.feishu.cn/open-apis/bot/v2/hook/abc-123")).isTrue();
        assertThat(feishuService.isValidWebhookUrl("https://open.larksuite.com/open-apis/bot/v2/hook/xyz-789")).isTrue();
        assertThat(feishuService.isValidWebhookUrl("http://127.0.0.1:8080/internal")).isFalse();
        assertThat(feishuService.isValidWebhookUrl("https://evil.example.com/hook")).isFalse();

        // HMAC-SHA256 signing & card payload structure
        Map<String, Object> payload = feishuService.buildCardPayload(
                "my-secret-key",
                "任务完成",
                "关卡 1-7 已完成",
                "https://example.com/shot.png",
                "SUCCESS"
        );
        assertThat(payload).containsKeys("timestamp", "sign", "msg_type", "card");
        assertThat(payload.get("msg_type")).isEqualTo("interactive");
        assertThat(feishuService.computeSign(1700000000L, "test-secret")).isNotBlank();

        // Admin Feishu Config endpoints
        FeishuConfigDTO cfg = new FeishuConfigDTO(
                true,
                "https://open.feishu.cn/open-apis/bot/v2/hook/00000000-0000-0000-0000-000000000000",
                "test-sign-secret"
        );
        mockMvc.perform(post("/updateAdminFeishuConfig")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cfg)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/getAdminFeishuConfig")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enable").value(true))
                .andExpect(jsonPath("$.data.webhook").value(cfg.getWebhook()));

        // Reject invalid URL when enabled
        FeishuConfigDTO badCfg = new FeishuConfigDTO(true, "http://169.254.169.254/latest/meta-data", "");
        mockMvc.perform(post("/updateAdminFeishuConfig")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badCfg)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        // User Feishu test endpoint rejects missing webhook cleanly
        AccountEntity user = new AccountEntity();
        user.setName("测试博士").setAccount("feishu_user_1").setPassword("pass123456").setServer(1L).setDelete(0);
        user.getBLimitDevice().add("SECRET_DEVICE_TOKEN_XYZ");
        accountMapper.insert(user);
        String userToken = JWTUtils.generateTokenForUser(user);

        // Ensure showMyAccount NEVER leaks bLimitDevice deviceToken
        mockMvc.perform(get("/showMyAccount")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.blimitDevice").isEmpty());

        // Ensure showMyLog NEVER leaks deviceToken in "from"
        mockMvc.perform(post("/addLog")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":\"INFO\",\"taskType\":\"daily\",\"title\":\"测试\",\"detail\":\"详情\",\"from\":\"SECRET_DEVICE_TOKEN_XYZ\",\"account\":\"feishu_user_1\",\"name\":\"测试博士\",\"server\":1}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/showMyLog")
                        .header("Authorization", "Bearer " + userToken)
                        .param("current", "1")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records[0].from").value("CLOUD"));

        mockMvc.perform(post("/testMyFeishuWebhook")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"webhook\":\"http://localhost:9999/bad\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }
}
