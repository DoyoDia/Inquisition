package moe.dazecake.inquisition.service.intf;

import moe.dazecake.inquisition.utils.Result;

public interface FeishuService {

    /**
     * 发送飞书自定义机器人卡片消息
     *
     * @param webhookUrl Webhook 地址
     * @param secret     可选签名校验密钥（为空则不签名）
     * @param title      标题
     * @param content    Markdown 内容
     * @param imageUrl   可选截图链接
     * @param level      状态等级：INFO / SUCCESS / WARN / ERROR
     * @return 发送结果
     */
    Result<String> sendCard(String webhookUrl, String secret, String title, String content, String imageUrl, String level);

    /**
     * 校验 Webhook URL 是否合法
     */
    boolean isValidWebhookUrl(String webhookUrl);
}
