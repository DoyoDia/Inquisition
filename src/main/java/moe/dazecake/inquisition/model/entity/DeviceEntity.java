package moe.dazecake.inquisition.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@TableName("device")
@Schema(description = "设备配置")
public class DeviceEntity {

    @TableId(type = IdType.AUTO)
    @Schema(description = "id")
    Long id;

    @Schema(description = "设备名称")
    String deviceName;

    @Schema(description = "设备token")
    String deviceToken;

    @Schema(description = "华云设备")
    Integer chinac;

    @Schema(description = "华云设备地域")
    String region;

    @Schema(description = "过期时间")
    LocalDateTime expireTime;

    @Schema(description = "逻辑删除")
    @TableField(value = "`delete`")
    Integer delete;
}
