package moe.dazecake.inquisition.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Accessors(chain = true)
@TableName("bill")
@Schema(description = "账单流水")
public class BillEntity {

    @TableId(type = IdType.AUTO)
    @Schema(description = "id")
    Long id;

    @Schema(description = "订单号")
    String orderNo;

    @Schema(description = "平台订单号")
    String platformOrderNo;

    @Schema(description = "支付方式")
    String payType;

    @Schema(description = "支付地址")
    String payUrl;

    @Schema(description = "类型")
    String type;

    @Schema(description = "参数")
    String param;

    @Schema(description = "作用用户")
    Long userId;

    @Schema(description = "金额")
    Double amount;

    @Schema(description = "实际支付金额")
    Double actualPayAmount;

    @Schema(description = "付款状态")
    Integer state;

    @Schema(description = "更新时间")
    LocalDateTime updateTime;
}
