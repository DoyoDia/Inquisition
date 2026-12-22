package moe.dazecake.inquisition.model.entity.NoticeEntitySet;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class Feishu {
    private String text = "";
    private String secret = "";
    private Boolean enable = false;
}
