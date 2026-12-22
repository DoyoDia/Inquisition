package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.constant.enums.CDKWrapper;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.CDKMapper;
import moe.dazecake.inquisition.mapper.mapstruct.CDKConvert;
import moe.dazecake.inquisition.model.dto.cdk.CDKDTO;
import moe.dazecake.inquisition.model.dto.cdk.CreateCDKDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.CDKEntity;
import moe.dazecake.inquisition.model.vo.cdk.CDKListVO;
import moe.dazecake.inquisition.service.intf.CDKService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.Result;
import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class CDKServiceImpl implements CDKService {

    @Resource
    AccountMapper accountMapper;

    @Resource
    CDKMapper cdkMapper;

    @Resource
    LogServiceImpl logService;

    @Resource
    DynamicInfo dynamicInfo;

    @Resource
    AccountServiceImpl accountService;

    @Transactional(rollbackFor = Exception.class)
    @Override
    public Result<String> activateCDK(Long id, String cdk) {
        var accountEntity = accountMapper.selectById(id);
        var cdkEntity = cdkMapper.selectOne(
                Wrappers.<CDKEntity>lambdaQuery()
                        .eq(CDKEntity::getCdk, cdk)
                        .eq(CDKEntity::getUsed, 0)
        );

        if (accountEntity == null) {
            return Result.notFound("账号不存在");
        }
        if (cdkEntity == null) {
            return Result.notFound("激活码不存在或已使用");
        }

        // 原子消费 CDK，防止并发双花
        int updated = cdkMapper.update(null, Wrappers.<CDKEntity>lambdaUpdate()
                .set(CDKEntity::getUsed, 1)
                .eq(CDKEntity::getId, cdkEntity.getId())
                .eq(CDKEntity::getUsed, 0));
        if (updated == 0) {
            return Result.notFound("激活码不存在或已使用");
        }

        if (accountEntity.getExpireTime() == null || accountEntity.getExpireTime().isBefore(LocalDateTime.now())) {
            accountEntity.setExpireTime(LocalDateTime.now());
        }

        if ("daily".equals(cdkEntity.getType())) {
            accountEntity.setExpireTime(accountEntity.getExpireTime().plusDays(cdkEntity.getParam()));
        } else {
            throw new IllegalStateException("Unexpected value: " + cdkEntity.getType());
        }

        if (Integer.valueOf(1).equals(cdkEntity.getIsAgent())) {
            accountEntity.setAgent(cdkEntity.getAgent());
        }
        accountEntity.setFreeze(0);
        accountEntity.setUpdateTime(LocalDateTime.now());
        accountMapper.updateById(accountEntity);

        dynamicInfo.setUserSan(accountEntity.getId(), 135, 135);
        return Result.success("激活成功");
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public Result<String> createUserByCDK(AccountEntity accountEntity, String cdk) {
        var cdkEntity = cdkMapper.selectOne(
                Wrappers.<CDKEntity>lambdaQuery()
                        .eq(CDKEntity::getCdk, cdk)
                        .eq(CDKEntity::getUsed, 0)
        );
        if (cdkEntity == null) {
            return Result.notFound("激活码不存在或已使用");
        }

        int updated = cdkMapper.update(null, Wrappers.<CDKEntity>lambdaUpdate()
                .set(CDKEntity::getUsed, 1)
                .eq(CDKEntity::getId, cdkEntity.getId())
                .eq(CDKEntity::getUsed, 0));
        if (updated == 0) {
            return Result.notFound("激活码不存在或已使用");
        }

        if ("daily".equals(cdkEntity.getType())) {
            accountEntity.setExpireTime(LocalDateTime.now().plusDays(cdkEntity.getParam()));
        } else {
            throw new IllegalStateException("Unexpected value: " + cdkEntity.getType());
        }

        if (Integer.valueOf(1).equals(cdkEntity.getIsAgent())) {
            accountEntity.setAgent(cdkEntity.getAgent());
        } else {
            accountEntity.setAgent(0L);
        }

        accountEntity.setCreateTime(LocalDateTime.now());
        accountEntity.setUpdateTime(LocalDateTime.now());
        TaskServiceImpl.ensureProtocolSafeConfig(accountEntity);

        logService.logInfo("CDK使用", "使用CDK " + cdk + " 创建了账号 " + accountEntity.getAccount());
        accountMapper.insert(accountEntity);

        if (accountEntity.getId() != null) {
            accountService.forceFightAccount(accountEntity.getId(), true);
        }
        return Result.success("创建成功");
    }

    @Override
    public Result<String> createCDK(CreateCDKDTO createCDKDTO) {
        if (createCDKDTO.getCount() == null || createCDKDTO.getCount() <= 0) {
            return Result.paramError("数量必须大于0");
        }
        ArrayList<CDKEntity> newCDKList = new ArrayList<>();
        for (int i = 0; i < createCDKDTO.getCount(); i++) {
            var cdkEntity = new CDKEntity();
            cdkEntity.setCdk(RandomStringUtils.secure().nextAlphabetic(32));
            cdkEntity.setType(createCDKDTO.getType());
            cdkEntity.setParam(createCDKDTO.getParam());
            cdkEntity.setTag(createCDKDTO.getTag());
            cdkEntity.setIsAgent(Boolean.TRUE.equals(createCDKDTO.getIsAgent()) ? 1 : 0);
            cdkEntity.setAgent(createCDKDTO.getAgent());
            cdkEntity.setUsed(0);
            newCDKList.add(cdkEntity);
        }
        newCDKList.forEach(cdkMapper::insert);
        return Result.success("创建成功");
    }

    @Override
    public LambdaQueryWrapper<CDKEntity> createCDKWrapper(CDKWrapper cdkWrapper, String keyword) {
        return switch (cdkWrapper) {
            case TYPE -> Wrappers.<CDKEntity>lambdaQuery().eq(CDKEntity::getType, keyword);
            case TAG -> Wrappers.<CDKEntity>lambdaQuery().eq(CDKEntity::getTag, keyword);
            case AGENT -> Wrappers.<CDKEntity>lambdaQuery().eq(CDKEntity::getAgent, keyword).eq(CDKEntity::getUsed, 0);
        };
    }

    @Override
    public Result<CDKListVO> queryCDKList(CDKWrapper cdkWrapper, String keyword) {
        var cdkList = cdkMapper.selectList(createCDKWrapper(cdkWrapper, keyword));
        List<CDKDTO> list = new ArrayList<>();
        cdkList.forEach(cdk -> list.add(CDKConvert.INSTANCE.toCDKDTO(cdk)));
        var cdkListVO = new CDKListVO();
        cdkListVO.setCdkList(list);
        return Result.success(cdkListVO, "查询成功");
    }
}
