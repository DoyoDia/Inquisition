package moe.dazecake.inquisition.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.GsonTypeHandler;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import moe.dazecake.inquisition.model.entity.ActivationDateSet.ActivationDate;
import moe.dazecake.inquisition.model.entity.ConfigEntitySet.ConfigEntity;
import moe.dazecake.inquisition.model.entity.NoticeEntitySet.NoticeEntity;

import java.time.LocalDateTime;
import java.util.ArrayList;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@TableName(value = "account", autoResultMap = true)
@Schema(description = "账户配置")
public class AccountEntity {

    @TableId(type = IdType.AUTO)
    @Schema(description = "id")
    Long id;

    @Schema(description = "名称")
    String name;

    @Schema(description = "账号")
    String account;

    @Schema(description = "密码")
    String password;

    @Schema(description = "冻结")
    Integer freeze = 0;

    @Schema(description = "服务器类型")
    Long server = 0L;

    @Schema(description = "任务类型")
    String taskType = "daily";

    @Schema(description = "配置")
    @TableField(typeHandler = GsonTypeHandler.class)
    ConfigEntity config = new ConfigEntity();

    @Schema(description = "激活时间")
    @TableField(typeHandler = GsonTypeHandler.class)
    ActivationDate active = new ActivationDate();

    @Schema(description = "通知")
    @TableField(typeHandler = GsonTypeHandler.class)
    NoticeEntity notice = new NoticeEntity();

    @Schema(description = "B服限制设备")
    @TableField(typeHandler = GsonTypeHandler.class)
    ArrayList<String> bLimitDevice = new ArrayList<>();

    @Schema(description = "剩余刷新次数")
    Integer refresh = 1;

    @Schema(description = "代理商")
    Long agent;

    @Schema(description = "创建时间")
    LocalDateTime createTime = LocalDateTime.now();

    @Schema(description = "更新时间")
    LocalDateTime updateTime = LocalDateTime.now();

    @Schema(description = "过期时间")
    LocalDateTime expireTime = LocalDateTime.now().plusDays(30);

    @Schema(description = "逻辑删除")
    @TableField(value = "`delete`")
    Integer delete = 0;
}
