package moe.dazecake.inquisition.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@TableName("pro_user")
public class ProUserEntity {

    @TableId(type = IdType.AUTO)
    @Schema(description = "id")
    Long id;

    @Schema(description = "账号")
    String username;

    @Schema(description = "密码")
    String password;

    @Schema(description = "权限")
    String permission;

    @Schema(description = "余额")
    Double balance;

    @Schema(description = "折扣系数")
    Double discount;

    @Schema(description = "授权码")
    String authorization;

    @Schema(description = "到期时间")
    LocalDateTime expireTime;

    @Schema(description = "逻辑删除")
    @TableField(value = "`delete`")
    Integer delete;
}
