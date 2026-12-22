package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import moe.dazecake.inquisition.constant.ResponseCodeConstants;
import moe.dazecake.inquisition.constant.enums.CDKWrapper;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.LogMapper;
import moe.dazecake.inquisition.mapper.ProUserMapper;
import moe.dazecake.inquisition.mapper.mapstruct.AccountConvert;
import moe.dazecake.inquisition.mapper.mapstruct.ProUserConvert;
import moe.dazecake.inquisition.model.dto.account.AccountDTO;
import moe.dazecake.inquisition.model.dto.account.AddAccountDTO;
import moe.dazecake.inquisition.model.dto.cdk.CreateCDKDTO;
import moe.dazecake.inquisition.model.dto.log.LogDTO;
import moe.dazecake.inquisition.model.dto.prouser.CreateProUserDTO;
import moe.dazecake.inquisition.model.dto.prouser.ProUserDTO;
import moe.dazecake.inquisition.model.dto.prouser.ProUserLoginDTO;
import moe.dazecake.inquisition.model.dto.prouser.UpdateProUserPasswordDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.LogEntity;
import moe.dazecake.inquisition.model.entity.ProUserEntity;
import moe.dazecake.inquisition.model.vo.account.AccountWithSanVO;
import moe.dazecake.inquisition.model.vo.cdk.CDKListVO;
import moe.dazecake.inquisition.model.vo.prouser.ProUserLoginVO;
import moe.dazecake.inquisition.model.vo.query.PageQueryVO;
import moe.dazecake.inquisition.service.intf.ProUserService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.Encoder;
import moe.dazecake.inquisition.utils.JWTUtils;
import moe.dazecake.inquisition.utils.Result;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Objects;

@Service
public class ProUserServiceImpl implements ProUserService {

    private static final String SALT = "arklightspro";

    @Resource
    private DynamicInfo dynamicInfo;

    @Resource
    private ProUserMapper proUserMapper;

    @Resource
    private AccountMapper accountMapper;

    @Resource
    private LogMapper logMapper;

    @Resource
    private LogServiceImpl logService;

    @Resource
    private AccountServiceImpl accountService;

    @Resource
    private TaskServiceImpl taskService;

    @Resource
    private CDKServiceImpl cdkService;

    @Value("${inquisition.price.daily:1.0}")
    private Double dailyPrice;

    @Override
    public void CreateProUser(CreateProUserDTO createProUserDTO) {
        var proUserEntity = ProUserConvert.INSTANCE.toProUserEntity(createProUserDTO);
        proUserEntity.setPassword(Encoder.MD5(proUserEntity.getPassword() + SALT));
        proUserMapper.insert(proUserEntity);
    }

    @Override
    public Result<PageQueryVO<ProUserDTO>> getAllProUser(Long current, Long size) {
        var data = proUserMapper.selectPage(new Page<>(current, size), null);
        return Result.success(getProUserVOPageQueryVO(data), "查询成功");
    }

    @Override
    public Result<String> updateProUser(ProUserDTO proUserDTO) {
        var existing = proUserMapper.selectById(proUserDTO.getId());
        if (existing == null) {
            return Result.notFound("用户不存在");
        }
        var proUserEntity = ProUserConvert.INSTANCE.toProUserEntity(proUserDTO);
        // 避免重复哈希未修改的密码
        if (proUserDTO.getPassword() == null || proUserDTO.getPassword().isBlank()
                || Objects.equals(proUserDTO.getPassword(), existing.getPassword())) {
            proUserEntity.setPassword(existing.getPassword());
        } else {
            proUserEntity.setPassword(Encoder.MD5(proUserDTO.getPassword() + SALT));
        }
        proUserMapper.updateById(proUserEntity);
        return Result.success("修改成功");
    }

    @Override
    public Result<ProUserLoginVO> loginProUser(ProUserLoginDTO proUserLoginDTO) {
        if (proUserLoginDTO.getUsername() == null || proUserLoginDTO.getPassword() == null) {
            return Result.paramError("用户名或密码不能为空");
        }
        var account = proUserMapper.selectOne(
                Wrappers.<ProUserEntity>lambdaQuery()
                        .eq(ProUserEntity::getUsername, proUserLoginDTO.getUsername())
                        .eq(ProUserEntity::getPassword, Encoder.MD5(proUserLoginDTO.getPassword() + SALT))
        );
        if (account != null) {
            return Result.success(new ProUserLoginVO(JWTUtils.generateTokenForProUser(account)), "登录成功");
        }
        return Result.unauthorized("用户名或密码错误");
    }

    @Override
    public Result<ProUserDTO> getProUserInfo(Long id) {
        var proUserEntity = proUserMapper.selectById(id);
        if (proUserEntity != null) {
            return Result.success(ProUserConvert.INSTANCE.toProUserDTO(proUserEntity), "获取成功");
        }
        return Result.notFound("用户不存在");
    }

    @Override
    public Result<String> updateProUserPassword(Long id, UpdateProUserPasswordDTO updateProUserPasswordDTO) {
        var old = proUserMapper.selectById(id);
        if (old == null) {
            return Result.notFound("用户不存在");
        }
        if (Encoder.MD5(updateProUserPasswordDTO.getOldPassword() + SALT).equals(old.getPassword())) {
            old.setPassword(Encoder.MD5(updateProUserPasswordDTO.getNewPassword() + SALT));
            proUserMapper.updateById(old);
            return Result.success("修改成功");
        }
        return Result.forbidden("旧密码错误");
    }

    @Override
    public Result<PageQueryVO<AccountWithSanVO>> queryAllSubUser(Long id, String type, Integer current, Integer size) {
        var wrapper = Wrappers.<AccountEntity>lambdaQuery().eq(AccountEntity::getAgent, id);
        switch (type) {
            case "all" -> {
            }
            case "active" -> wrapper.gt(AccountEntity::getExpireTime, LocalDateTime.now())
                    .eq(AccountEntity::getDelete, 0);
            case "expired" -> wrapper.lt(AccountEntity::getExpireTime, LocalDateTime.now())
                    .eq(AccountEntity::getDelete, 0);
            case "frozen" -> wrapper.eq(AccountEntity::getFreeze, 1)
                    .eq(AccountEntity::getDelete, 0);
            case "deleted" -> wrapper.eq(AccountEntity::getDelete, 1);
            default -> {
                return Result.paramError("参数错误");
            }
        }
        var data = accountMapper.selectPage(new Page<>(current, size), wrapper);
        return Result.success(accountService.getAccountWithSanVOPageQueryVO(data), "查询成功");
    }

    @Override
    public Result<PageQueryVO<AccountWithSanVO>> querySubUserByAccount(Long id, Integer current, Integer size, String keyword) {
        var data = accountMapper.selectPage(
                new Page<>(current, size),
                Wrappers.<AccountEntity>lambdaQuery()
                        .eq(AccountEntity::getAgent, id)
                        .eq(AccountEntity::getAccount, keyword)
        );
        return Result.success(accountService.getAccountWithSanVOPageQueryVO(data), "查询成功");
    }

    @Override
    public void updateSubAccount(Long id, AccountDTO accountDTO) {
        var oldSubAccountEntity = accountMapper.selectById(accountDTO.getId());
        if (oldSubAccountEntity != null && Objects.equals(oldSubAccountEntity.getAgent(), id)) {
            var newSubAccountEntity = AccountConvert.INSTANCE.toAccountEntity(accountDTO);
            // 保护核心权限与计费字段，防止越权修改
            newSubAccountEntity.setAgent(oldSubAccountEntity.getAgent());
            newSubAccountEntity.setDelete(oldSubAccountEntity.getDelete());
            newSubAccountEntity.setExpireTime(oldSubAccountEntity.getExpireTime());
            newSubAccountEntity.setRefresh(oldSubAccountEntity.getRefresh());
            newSubAccountEntity.setTaskType(oldSubAccountEntity.getTaskType());
            if (newSubAccountEntity.getConfig() != null && newSubAccountEntity.getConfig().getRogue() == null
                    && oldSubAccountEntity.getConfig() != null) {
                newSubAccountEntity.getConfig().setRogue(oldSubAccountEntity.getConfig().getRogue());
            }
            TaskServiceImpl.ensureProtocolSafeConfig(newSubAccountEntity);
            accountMapper.updateById(newSubAccountEntity);
        }
    }

    @Override
    public Result<PageQueryVO<LogDTO>> querySubUserLogByAccount(Long id, Long userID, Integer current, Integer size) {
        var subUser = accountMapper.selectById(userID);
        if (subUser == null) {
            return Result.notFound("未找到该用户");
        }
        if (!Objects.equals(subUser.getAgent(), id)) {
            return Result.forbidden("无权查看");
        }
        var data = logMapper.selectPage(
                new Page<>(current, size),
                Wrappers.<LogEntity>lambdaQuery()
                        .eq(LogEntity::getAccount, subUser.getAccount())
                        .orderByDesc(LogEntity::getId)
        );
        return Result.success(logService.getLogPageQueryVO(data), "查询成功");
    }

    @Override
    public Result<String> forceFightSubUser(Long id, Long userID) {
        var preCheckResult = preCheckSubUser(id, userID);
        if (preCheckResult.getCode() != ResponseCodeConstants.SUCCESS) {
            return preCheckResult;
        }
        if (dynamicInfo.getWorkUserList().contains(userID)) {
            return Result.success("该用户已经在作战中");
        }
        if (dynamicInfo.getWaitUserList().contains(userID)) {
            dynamicInfo.moveWaitUserToFront(userID);
            return Result.success("插队成功");
        }
        dynamicInfo.moveWaitUserToFront(userID);
        dynamicInfo.setUserSanZero(userID);
        return Result.success("立即作战成功");
    }

    @Override
    public Result<String> forceStopSubUser(Long id, Long userID) {
        var preCheckResult = preCheckSubUser(id, userID);
        if (preCheckResult.getCode() != ResponseCodeConstants.SUCCESS) {
            return preCheckResult;
        }
        taskService.forceHaltTask(userID);
        return Result.success("强停成功");
    }

    @Override
    public Result<String> activateSubUserCdk(Long userID, String cdk) {
        return cdkService.activateCDK(userID, cdk);
    }

    public Result<String> activateSubUserCdk(Long proUserId, Long userID, String cdk) {
        var subUser = accountMapper.selectById(userID);
        if (subUser == null) {
            return Result.notFound("未找到该用户");
        }
        if (!Objects.equals(subUser.getAgent(), proUserId)) {
            return Result.forbidden("无权操作该账号");
        }
        return cdkService.activateCDK(userID, cdk);
    }

    @Override
    public Result<CDKListVO> queryProUserCDKList(Long id) {
        return cdkService.queryCDKList(CDKWrapper.AGENT, id.toString());
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public Result<String> createCdkByProUser(Long id, CreateCDKDTO createCDKDTO) {
        if (createCDKDTO == null || createCDKDTO.getCount() == null || createCDKDTO.getCount() <= 0
                || createCDKDTO.getParam() == null || createCDKDTO.getParam() <= 0) {
            return Result.paramError("创建数量和天数必须大于0");
        }
        var proUser = proUserMapper.selectById(id);
        if (proUser == null) {
            return Result.notFound("未找到该用户");
        }

        BigDecimal cost = BigDecimal.valueOf(createCDKDTO.getCount())
                .multiply(BigDecimal.valueOf(dailyPrice))
                .multiply(BigDecimal.valueOf(createCDKDTO.getParam()))
                .multiply(BigDecimal.valueOf(proUser.getDiscount()))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal balance = BigDecimal.valueOf(proUser.getBalance() != null ? proUser.getBalance() : 0.0);

        if (balance.compareTo(cost) < 0) {
            return Result.forbidden("余额不足");
        }

        proUser.setBalance(balance.subtract(cost).doubleValue());
        proUserMapper.updateById(proUser);

        createCDKDTO.setAgent(id);
        createCDKDTO.setIsAgent(true);
        cdkService.createCDK(createCDKDTO);
        return Result.success("创建成功");
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public Result<String> renewSubUserDaily(Long id, Long userID, Integer mo) {
        if (mo == null || mo <= 0) {
            return Result.paramError("续费月数必须大于0");
        }
        var proUser = proUserMapper.selectById(id);
        var subUser = accountMapper.selectById(userID);

        if (subUser == null || proUser == null) {
            return Result.notFound("未找到该用户");
        }
        if (!Objects.equals(subUser.getAgent(), id)) {
            return Result.forbidden("无权操作非名下账号");
        }

        BigDecimal cost = BigDecimal.valueOf(mo)
                .multiply(BigDecimal.valueOf(30))
                .multiply(BigDecimal.valueOf(dailyPrice))
                .multiply(BigDecimal.valueOf(proUser.getDiscount()))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal balance = BigDecimal.valueOf(proUser.getBalance() != null ? proUser.getBalance() : 0.0);

        if (balance.compareTo(cost) < 0) {
            return Result.forbidden("余额不足");
        }

        proUser.setBalance(balance.subtract(cost).doubleValue());
        proUserMapper.updateById(proUser);

        LocalDateTime baseTime = (subUser.getExpireTime() != null && subUser.getExpireTime().isAfter(LocalDateTime.now()))
                ? subUser.getExpireTime()
                : LocalDateTime.now();
        subUser.setExpireTime(baseTime.plusDays((long) mo * 30));
        accountMapper.updateById(subUser);
        return Result.success("续费成功");
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public Result<String> createSubUserByProUser(Long id, String name, String account, String password, Long server, Integer days) {
        if (days == null || days <= 0) {
            return Result.paramError("创建天数必须大于0");
        }
        var proUser = proUserMapper.selectById(id);
        if (proUser == null) {
            return Result.notFound("未找到该代理用户");
        }

        BigDecimal cost = BigDecimal.valueOf(days)
                .multiply(BigDecimal.valueOf(dailyPrice))
                .multiply(BigDecimal.valueOf(proUser.getDiscount()))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal balance = BigDecimal.valueOf(proUser.getBalance() != null ? proUser.getBalance() : 0.0);

        if (balance.compareTo(cost) < 0) {
            return Result.forbidden("余额不足");
        }

        if (accountMapper.selectCount(Wrappers.<AccountEntity>lambdaQuery().eq(AccountEntity::getAccount, account)) > 0) {
            return Result.forbidden("该账号已存在，不允许重复创建");
        }

        proUser.setBalance(balance.subtract(cost).doubleValue());
        proUserMapper.updateById(proUser);

        AddAccountDTO addAccountDTO = new AddAccountDTO();
        addAccountDTO.setName(name);
        addAccountDTO.setAccount(account);
        addAccountDTO.setPassword(password);
        addAccountDTO.setServer(server);
        addAccountDTO.setExpireTime(LocalDateTime.now().plusDays(days));
        addAccountDTO.setAgent(id);
        accountService.addAccount(addAccountDTO);
        var created = accountMapper.selectOne(Wrappers.<AccountEntity>lambdaQuery().eq(AccountEntity::getAccount, account));
        if (created != null) {
            accountService.forceFightAccount(created.getId(), true);
        }
        return Result.success("创建成功");
    }

    @Override
    public Result<ArrayList<AccountDTO>> getRecentlyExpiredUsers(Long id) {
        var proUser = proUserMapper.selectById(id);
        if (proUser == null) {
            return Result.notFound("未找到该用户");
        }
        var result = new ArrayList<AccountDTO>();
        var list = accountMapper.selectList(
                Wrappers.<AccountEntity>lambdaQuery()
                        .eq(AccountEntity::getAgent, id)
                        .lt(AccountEntity::getExpireTime, LocalDateTime.now().plusDays(7))
                        .gt(AccountEntity::getExpireTime, LocalDateTime.now())
                        .orderByAsc(AccountEntity::getExpireTime)
        );
        for (AccountEntity accountEntity : list) {
            result.add(AccountConvert.INSTANCE.toAccountDTO(accountEntity));
        }
        return Result.success(result, "查询成功");
    }

    @NonNull
    private Result<String> preCheckSubUser(Long id, Long userID) {
        var subUser = accountMapper.selectById(userID);
        if (subUser == null) {
            return Result.notFound("未找到该用户");
        }
        if (!Objects.equals(subUser.getAgent(), id)) {
            return Result.forbidden("无权操作");
        }
        if (subUser.getExpireTime() != null && subUser.getExpireTime().isBefore(LocalDateTime.now())) {
            return Result.forbidden("该用户已过期");
        }
        return Result.success("检查通过");
    }

    @NonNull
    public PageQueryVO<ProUserDTO> getProUserVOPageQueryVO(Page<ProUserEntity> data) {
        var result = new PageQueryVO<ProUserDTO>();
        result.setCurrent(data.getCurrent());
        result.setPage(data.getPages());
        result.setTotal(data.getTotal());

        for (ProUserEntity user : data.getRecords()) {
            result.getRecords().add(ProUserConvert.INSTANCE.toProUserDTO(user));
        }
        return result;
    }
}
