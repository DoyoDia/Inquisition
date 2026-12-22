package moe.dazecake.inquisition.model.dto.notice;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "飞书 Webhook 配置")
public class FeishuConfigDTO {
    @Schema(description = "是否启用飞书推送")
    private Boolean enable = false;

    @Schema(description = "飞书自定义机器人 Webhook 地址")
    private String webhook = "";

    @Schema(description = "可选：飞书自定义机器人签名校验密钥")
    private String secret = "";
}
