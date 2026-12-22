package moe.dazecake.inquisition.service.impl;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.service.intf.FeishuService;
import moe.dazecake.inquisition.utils.Result;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class FeishuServiceImpl implements FeishuService {

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Gson GSON = new Gson();

    @Resource
    private OkHttpClient okHttpClient;

    @Value("${inquisition.feishu.allow-custom-host:false}")
    private boolean allowCustomHost;

    @Override
    public boolean isValidWebhookUrl(String webhookUrl) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(webhookUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return false;
            }
            if (!"https".equalsIgnoreCase(scheme) && !(allowCustomHost && "http".equalsIgnoreCase(scheme))) {
                return false;
            }
            if (allowCustomHost) {
                return true;
            }
            String lowerHost = host.toLowerCase();
            return (lowerHost.equals("open.feishu.cn") || lowerHost.equals("open.larksuite.com")
                    || lowerHost.endsWith(".feishu.cn") || lowerHost.endsWith(".larksuite.com"))
                    && uri.getPath() != null && uri.getPath().contains("/open-apis/bot/v2/hook/");
        } catch (Exception e) {
            return false;
        }
    }

    public String computeSign(long timestampSeconds, String secret) throws Exception {
        String stringToSign = timestampSeconds + "\n" + secret;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(stringToSign.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signData = mac.doFinal(new byte[]{});
        return Base64.getEncoder().encodeToString(signData);
    }

    @Override
    public Result<String> sendCard(String webhookUrl, String secret, String title, String content, String imageUrl, String level) {
        if (!isValidWebhookUrl(webhookUrl)) {
            return Result.paramError("无效的飞书 Webhook 地址，请填写飞书/Lark 官方自定义机器人 Webhook URL");
        }

        try {
            Map<String, Object> payload = buildCardPayload(secret, title, content, imageUrl, level);
            String jsonBody = GSON.toJson(payload);

            Request request = new Request.Builder()
                    .url(webhookUrl.trim())
                    .post(RequestBody.create(jsonBody, JSON_MEDIA))
                    .build();

            try (Response response = okHttpClient.newCall(request).execute()) {
                String respBody = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    log.warn("【飞书推送】 HTTP 请求失败: code={}, body={}", response.code(), respBody);
                    return Result.failed("飞书 Webhook 请求失败: HTTP " + response.code());
                }
                if (!respBody.isBlank()) {
                    JsonObject obj = GSON.fromJson(respBody, JsonObject.class);
                    int code = obj.has("code") ? obj.get("code").getAsInt()
                            : (obj.has("StatusCode") ? obj.get("StatusCode").getAsInt() : 0);
                    if (code != 0) {
                        String msg = obj.has("msg") ? obj.get("msg").getAsString()
                                : (obj.has("StatusMessage") ? obj.get("StatusMessage").getAsString() : respBody);
                        log.warn("【飞书推送】 飞书返回错误: code={}, msg={}", code, msg);
                        return Result.failed("飞书返回错误(" + code + "): " + msg);
                    }
                }
                return Result.success("飞书推送成功");
            }
        } catch (Exception e) {
            log.warn("【飞书推送】 发送异常: {}", e.getMessage());
            return Result.failed("飞书推送异常: " + e.getMessage());
        }
    }

    public Map<String, Object> buildCardPayload(String secret, String title, String content, String imageUrl, String level) throws Exception {
        Map<String, Object> root = new LinkedHashMap<>();

        if (secret != null && !secret.isBlank()) {
            long timestamp = System.currentTimeMillis() / 1000L;
            root.put("timestamp", String.valueOf(timestamp));
            root.put("sign", computeSign(timestamp, secret.trim()));
        }

        String template = resolveTemplate(level, title);
        String safeTitle = (title == null || title.isBlank()) ? "PRTS // 审判庭通知" : title;
        String safeContent = (content == null || content.isBlank()) ? "（无详细内容）" : content;

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("template", template);
        header.put("title", Map.of("tag", "plain_text", "content", "PRTS // " + safeTitle));

        List<Map<String, Object>> elements = new ArrayList<>();
        elements.add(Map.of(
                "tag", "div",
                "text", Map.of("tag", "lark_md", "content", safeContent)
        ));

        if (imageUrl != null && !imageUrl.isBlank() && imageUrl.startsWith("http")) {
            elements.add(Map.of("tag", "hr"));
            elements.add(Map.of(
                    "tag", "action",
                    "actions", List.of(Map.of(
                            "tag", "button",
                            "text", Map.of("tag", "plain_text", "content", "查看作战截图"),
                            "type", "primary",
                            "url", imageUrl
                    ))
            ));
        }

        elements.add(Map.of("tag", "hr"));
        elements.add(Map.of(
                "tag", "note",
                "elements", List.of(Map.of(
                        "tag", "plain_text",
                        "content", "IBERIA INQUISITION // " + LocalDateTime.now().format(TIME_FMT)
                ))
        ));

        Map<String, Object> card = new LinkedHashMap<>();
        card.put("config", Map.of("wide_screen_mode", true));
        card.put("header", header);
        card.put("elements", elements);

        root.put("msg_type", "interactive");
        root.put("card", card);
        return root;
    }

    private String resolveTemplate(String level, String title) {
        if ("SUCCESS".equalsIgnoreCase(level)) {
            return "green";
        }
        if ("WARN".equalsIgnoreCase(level)) {
            return "orange";
        }
        if ("ERROR".equalsIgnoreCase(level)) {
            return "red";
        }
        if (title != null) {
            if (title.contains("失败") || title.contains("异常") || title.contains("离线") || title.contains("移除")) {
                return "red";
            }
            if (title.contains("完成") || title.contains("高级资深干员") || title.contains("成功") || title.contains("测试")) {
                return "green";
            }
            if (title.contains("冻结") || title.contains("过期") || title.contains("到期") || title.contains("预告") || title.contains("超时")) {
                return "orange";
            }
        }
        return "blue";
    }
}
