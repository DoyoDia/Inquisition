package moe.dazecake.inquisition.model.entity.NoticeEntitySet;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class NoticeEntity {
    private WXUID wxUID = new WXUID();
    private QQ qq = new QQ();
    private Mail mail = new Mail();
    private Feishu feishu = new Feishu();

    public WXUID getWxUID() {
        if (wxUID == null) {
            wxUID = new WXUID();
        }
        return wxUID;
    }

    public QQ getQq() {
        if (qq == null) {
            qq = new QQ();
        }
        return qq;
    }

    public Mail getMail() {
        if (mail == null) {
            mail = new Mail();
        }
        return mail;
    }

    public Feishu getFeishu() {
        if (feishu == null) {
            feishu = new Feishu();
        }
        return feishu;
    }
}
