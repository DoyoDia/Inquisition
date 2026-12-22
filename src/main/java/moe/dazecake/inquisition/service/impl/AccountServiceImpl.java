package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.mapstruct.AccountConvert;
import moe.dazecake.inquisition.model.dto.account.AccountDTO;
import moe.dazecake.inquisition.model.dto.account.AddAccountDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.vo.account.AccountWithSanVO;
import moe.dazecake.inquisition.model.vo.query.PageQueryVO;
import moe.dazecake.inquisition.service.intf.AccountService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;

@Service
public class AccountServiceImpl implements AccountService {

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    AccountMapper accountMapper;

    @Resource
    TaskServiceImpl taskService;

    @Override
    public void addAccount(AddAccountDTO addAccountDTO) {
        var accountEntity = new AccountEntity();
        accountEntity.setName(addAccountDTO.getName())
                .setAccount(addAccountDTO.getAccount())
                .setPassword(addAccountDTO.getPassword())
                .setServer(addAccountDTO.getServer() != null ? addAccountDTO.getServer() : 0L)
                .setExpireTime(addAccountDTO.getExpireTime() != null
                        ? addAccountDTO.getExpireTime()
                        : LocalDateTime.now().plusDays(30));
        if (addAccountDTO.getAgent() != null) {
            accountEntity.setAgent(addAccountDTO.getAgent());
        }
        TaskServiceImpl.ensureProtocolSafeConfig(accountEntity);
        accountMapper.insert(accountEntity);
        if (accountEntity.getId() != null) {
            dynamicInfo.setUserSan(accountEntity.getId(), 135, 135);
        }
    }

    @Override
    public int transferAccount(HashMap<String, String> accountJson) {
        var num = 0;
        if (accountJson == null) {
            return 0;
        }
        for (int i = 1; i <= 30; i++) {
            if (accountJson.containsKey("username" + i) && accountJson.containsKey("password" + i)) {
                var account = new AccountEntity();
                String rawUsername = accountJson.get("username" + i);
                if (rawUsername.contains("#")) {
                    var parts = rawUsername.split("#", 2);
                    account.setName(parts[1]);
                    account.setAccount(parts[0]);
                } else {
                    account.setName(rawUsername);
                    account.setAccount(rawUsername);
                }
                account.setPassword(accountJson.get("password" + i));
                if (accountJson.containsKey("server" + i)) {
                    account.setServer(Long.valueOf(accountJson.get("server" + i)));
                } else {
                    account.setServer(0L);
                }
                TaskServiceImpl.ensureProtocolSafeConfig(account);
                accountMapper.insert(account);
                num++;
            }
        }
        return num;
    }

    @Override
    public void deleteAccount(Long id) {
        var account = accountMapper.selectById(id);
        if (account != null) {
            account.setDelete(1);
            accountMapper.updateById(account);
            dynamicInfo.getUserSanInfoMap().remove(id);
            taskService.forceHaltTask(id);
        }
    }

    @Override
    public void updateAccount(AccountDTO accountDTO) {
        var existing = accountMapper.selectById(accountDTO.getId());
        if (existing != null) {
            var updated = AccountConvert.INSTANCE.toAccountEntity(accountDTO);
            // 保护速通协议字段：若前端未提交 rogue 配置则保留原有配置或默认非空配置
            if (updated.getConfig() != null && updated.getConfig().getRogue() == null && existing.getConfig() != null) {
                updated.getConfig().setRogue(existing.getConfig().getRogue());
            }
            if (updated.getBLimitDevice() == null) {
                updated.setBLimitDevice(existing.getBLimitDevice());
            }
            updated.setUpdateTime(LocalDateTime.now());
            TaskServiceImpl.ensureProtocolSafeConfig(updated);
            accountMapper.updateById(updated);
        }
    }

    @Override
    public PageQueryVO<AccountWithSanVO> queryAllAccount(Long current, Long size) {
        long safeCurrent = (current != null && current > 0) ? current : 1L;
        long safeSize = (size != null && size > 0 && size <= 100) ? size : 10L;
        var data = accountMapper.selectPage(new Page<>(safeCurrent, safeSize), null);
        return getAccountWithSanVOPageQueryVO(data);
    }

    @Override
    public PageQueryVO<AccountWithSanVO> queryAccount(Long current, Long size, String keyword) {
        long safeCurrent = (current != null && current > 0) ? current : 1L;
        long safeSize = (size != null && size > 0 && size <= 100) ? size : 10L;
        if (keyword == null || keyword.isBlank()) {
            return queryAllAccount(safeCurrent, safeSize);
        }

        String trimmed = keyword.trim();
        Page<AccountEntity> data = null;
        if (trimmed.matches("^\\d+$")) {
            try {
                Long idVal = Long.parseLong(trimmed);
                data = accountMapper.selectPage(new Page<>(safeCurrent, safeSize), Wrappers.<AccountEntity>lambdaQuery()
                        .eq(AccountEntity::getId, idVal));
            } catch (NumberFormatException ignored) {
                // fallback to account/name search
            }
        }
        if (data == null || data.getRecords().isEmpty()) {
            data = accountMapper.selectPage(new Page<>(safeCurrent, safeSize), Wrappers.<AccountEntity>lambdaQuery()
                    .like(AccountEntity::getAccount, trimmed)
                    .or()
                    .like(AccountEntity::getName, trimmed));
        }

        return getAccountWithSanVOPageQueryVO(data);
    }

    @Override
    public void resetAccountRefresh(Long id, Integer num) {
        var account = accountMapper.selectById(id);
        if (account != null) {
            account.setRefresh(num);
            accountMapper.updateById(account);
        }
    }

    @Override
    public String forceFightAccount(Long id, boolean isAdmin) {
        var account = accountMapper.selectById(id);
        if (account == null) {
            return "账号不存在";
        }
        if (!isAdmin) {
            if (Integer.valueOf(1).equals(account.getDelete())
                    || (account.getExpireTime() != null && account.getExpireTime().isBefore(LocalDateTime.now()))) {
                return "账号已到期或失效";
            }
            if (Integer.valueOf(1).equals(account.getFreeze())) {
                return "请先解冻再执行操作";
            }
        } else {
            if (Integer.valueOf(1).equals(account.getFreeze())) {
                account.setFreeze(0);
                accountMapper.updateById(account);
            }
        }

        // 上锁检查
        if (dynamicInfo.getWorkUserList().contains(id)) {
            return "已经在作战中";
        }

        // 插队检查（线程安全）
        if (dynamicInfo.getWaitUserList().contains(id)) {
            dynamicInfo.moveWaitUserToFront(id);
            return "插队成功";
        }

        // 资格检查
        if (!isAdmin) {
            if (account.getRefresh() == null || account.getRefresh() < 1) {
                return "今日刷新次数已达上限，每天零点刷新，明天再来看看吧";
            }
        }

        // 执行
        dynamicInfo.moveWaitUserToFront(account.getId());
        dynamicInfo.setUserSanZero(account.getId());
        if (!isAdmin) {
            account.setRefresh(account.getRefresh() - 1);
            accountMapper.updateById(account);
        }
        return "立即开始作战成功，等待分配作战服务器";
    }

    @Override
    public String resetAccountDynamicInfo(Long id) {
        var account = accountMapper.selectById(id);
        if (account == null || Integer.valueOf(1).equals(account.getDelete())
                || (account.getExpireTime() != null && account.getExpireTime().isBefore(LocalDateTime.now()))) {
            return "不在激活状态，无需修复";
        }

        taskService.forceHaltTask(id);
        dynamicInfo.setUserSan(id, 135, 135);
        return "重置成功";
    }

    @NonNull
    public PageQueryVO<AccountWithSanVO> getAccountWithSanVOPageQueryVO(Page<AccountEntity> data) {
        var result = new PageQueryVO<AccountWithSanVO>();
        result.setCurrent(data.getCurrent());
        result.setPage(data.getPages());
        result.setTotal(data.getTotal());

        for (AccountEntity user : data.getRecords()) {
            var userSan = dynamicInfo.getUserSanInfoMap().get(user.getId());
            if (userSan != null) {
                result.getRecords().add(AccountConvert.INSTANCE.toAccountWithSanVO(
                        user,
                        userSan.getSan() + "/" + userSan.getMaxSan()));
            } else {
                result.getRecords().add(AccountConvert.INSTANCE.toAccountWithSanVO(user, ""));
            }
        }
        return result;
    }
}
