package moe.dazecake.inquisition.service.intf;

import moe.dazecake.inquisition.model.dto.account.AccountDTO;
import moe.dazecake.inquisition.model.dto.log.LogDTO;
import moe.dazecake.inquisition.model.dto.notice.FeishuConfigDTO;
import moe.dazecake.inquisition.model.dto.user.CreateUserByPayDTO;
import moe.dazecake.inquisition.model.dto.user.UserStatusSTO;
import moe.dazecake.inquisition.model.vo.UserLoginVO;
import moe.dazecake.inquisition.model.vo.query.PageQueryVO;
import moe.dazecake.inquisition.utils.Result;

public interface UserService {

    Result<String> createUserByCDK(String cdk, String username, String account, String password, Integer server);

    Result<String> createUserByPay(CreateUserByPayDTO createUserByPayDTO, String username, String account, String password, Integer server);

    Result<UserLoginVO> userLogin(String account, String password);

    Result<AccountDTO> showMyAccount(Long id);

    Result<String> updateMyAccount(Long id, AccountDTO accountDTO);

    Result<String> updateAccountAndPassword(Long id, String account, String password, Long server);

    Result<String> freezeMyAccount(Long id);

    Result<String> unfreezeMyAccount(Long id);

    Result<PageQueryVO<LogDTO>> showMyLog(String account, Long current, Long size);

    Result<UserStatusSTO> showMyStatus(Long id);

    Result<String> showMySan(Long id);

    Result<String> useCDK(Long id, String cdk);

    Result<String> getWechatQRCode(Long id);

    Result<String> forceHalt(Long id);

    Result<String> startNow(Long id);

    Result<Integer> getRefresh(Long id);

    Result<String> testMyFeishuWebhook(Long id, FeishuConfigDTO customConfig);

    Result<String> resetMyDynamicInfo(Long id);
}
