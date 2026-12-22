package moe.dazecake.inquisition.service.impl;

import com.zjiecode.wxpusher.client.bean.Message;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.NoticeEntitySet.Feishu;
import moe.dazecake.inquisition.model.entity.NoticeEntitySet.NoticeEntity;
import moe.dazecake.inquisition.service.intf.FeishuService;
import moe.dazecake.inquisition.service.intf.MessageService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class MessageServiceImpl implements MessageService {

    @Value("${spring.mail.enable:false}")
    boolean enableMail;

    @Value("${wx-pusher.enable:false}")
    boolean enableWxPusher;

    @Value("${spring.mail.to:}")
    String adminMail;

    @Resource
    EmailServiceImpl emailService;

    @Resource
    WXPusherServiceImpl wxPusherService;

    @Resource
    FeishuService feishuService;

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    AccountMapper accountMapper;

    @Async("notificationExecutor")
    @Override
    public void push(AccountEntity account, String title, String content) {
        pushInternal(account, title, content, null);
    }

    @Async("notificationExecutor")
    @Override
    public void push(AccountEntity account, String title, String content, String imageUrl) {
        pushInternal(account, title, content, imageUrl);
    }

    private void pushInternal(AccountEntity account, String title, String content, String imageUrl) {
        if (account == null || account.getNotice() == null) {
            return;
        }
        NoticeEntity notice = account.getNotice();

        // 微信推送
        if (enableWxPusher && notice.getWxUID() != null && Boolean.TRUE.equals(notice.getWxUID().getEnable())) {
            try {
                wxPusherService.push(Message.CONTENT_TYPE_MD,
                        "# " + title + "\n\n" + content,
                        notice.getWxUID().getText(),
                        null);
            } catch (Exception e) {
                log.warn("【审判庭】 微信推送失败 {}: {}", account.getAccount(), e.getMessage());
            }
        }

        // 邮件推送
        if (enableMail && notice.getMail() != null && Boolean.TRUE.equals(notice.getMail().getEnable())) {
            String mailText = notice.getMail().getText();
            try {
                emailService.sendSimpleMail(mailText, title, content);
            } catch (Exception e) {
                if (mailText == null || !mailText.matches("^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")) {
                    log.info("【审判庭】 邮件推送失败 {}: {} 不是一个有效的邮箱地址", account.getAccount(), mailText);
                    notice.getMail().setEnable(false);
                    accountMapper.updateById(account);
                } else {
                    log.warn("【审判庭】 邮件推送失败 {}: {}", account.getAccount(), e.getMessage());
                }
            }
        }

        // 飞书 Webhook 推送
        Feishu feishu = notice.getFeishu();
        if (feishu != null && Boolean.TRUE.equals(feishu.getEnable()) && feishu.getText() != null && !feishu.getText().isBlank()) {
            String serverLabel = Long.valueOf(1L).equals(account.getServer()) ? "B服" : "官服";
            String accountHeader = String.format("**博士**: %s (`%s` · %s)\n\n%s",
                    account.getName() != null ? account.getName() : account.getAccount(),
                    account.getAccount(),
                    serverLabel,
                    content);
            var res = feishuService.sendCard(feishu.getText(), feishu.getSecret(), title, accountHeader, imageUrl, null);
            if (res.getCode() != 200) {
                log.warn("【审判庭】 用户飞书推送失败 {}: {}", account.getAccount(), res.getMsg());
            }
        }
    }

    @Async("notificationExecutor")
    @Override
    public void pushAdmin(String title, String content) {
        pushAdminInternal(title, content, null);
    }

    @Async("notificationExecutor")
    @Override
    public void pushAdmin(String title, String content, String imageUrl) {
        pushAdminInternal(title, content, imageUrl);
    }

    private void pushAdminInternal(String title, String content, String imageUrl) {
        if (enableMail && adminMail != null && !adminMail.isBlank()) {
            try {
                emailService.sendSimpleMail(adminMail, title, content);
            } catch (Exception e) {
                log.warn("【审判庭】 管理员邮件推送失败: {}", e.getMessage());
            }
        }

        FeishuConfigDTO adminFeishu = dynamicInfo.getAdminFeishuConfig();
        if (adminFeishu != null && Boolean.TRUE.equals(adminFeishu.getEnable())
                && adminFeishu.getWebhook() != null && !adminFeishu.getWebhook().isBlank()) {
            var res = feishuService.sendCard(
                    adminFeishu.getWebhook(),
                    adminFeishu.getSecret(),
                    title,
                    content,
                    imageUrl,
                    null
            );
            if (res.getCode() != 200) {
                log.warn("【审判庭】 管理员飞书推送失败: {}", res.getMsg());
            }
        }
    }
}
