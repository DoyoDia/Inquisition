package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import moe.dazecake.inquisition.mapper.AccountMapper;
import moe.dazecake.inquisition.mapper.DeviceMapper;
import moe.dazecake.inquisition.mapper.LogMapper;
import moe.dazecake.inquisition.mapper.mapstruct.LogConvert;
import moe.dazecake.inquisition.model.dto.log.AddImageDTO;
import moe.dazecake.inquisition.model.dto.log.AddLogDTO;
import moe.dazecake.inquisition.model.dto.log.LogDTO;
import moe.dazecake.inquisition.model.entity.AccountEntity;
import moe.dazecake.inquisition.model.entity.DeviceEntity;
import moe.dazecake.inquisition.model.entity.LogEntity;
import moe.dazecake.inquisition.model.vo.query.PageQueryVO;
import moe.dazecake.inquisition.service.intf.LogService;
import moe.dazecake.inquisition.utils.Result;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class LogServiceImpl implements LogService {

    @Resource
    LogMapper logMapper;

    @Resource
    AccountMapper accountMapper;

    @Resource
    MessageServiceImpl messageService;

    @Resource
    DeviceMapper deviceMapper;

    @Resource
    ImageServiceImpl imageService;

    @Override
    public void addLog(AddLogDTO addLogDTO, boolean isSystem) {
        var logEntity = LogConvert.INSTANCE.toLogEntity(addLogDTO);
        logEntity.setId(null);
        logEntity.setPassword(""); // 防止明文密码落库日志
        logEntity.setTime(LocalDateTime.now());
        logEntity.setDelete(0);
        if (isSystem) {
            logEntity.setTaskType("SYSTEM");
            logEntity.setFrom("SYSTEM");
        } else {
            specialScan(addLogDTO);
        }
        logMapper.insert(logEntity);
    }

    @Override
    public Result<String> uploadImage(AddImageDTO addImageDTO) {
        if (addImageDTO == null || addImageDTO.getDeviceToken() == null || addImageDTO.getDeviceToken().isBlank()) {
            return Result.unauthorized("设备Token不能为空");
        }
        var device = deviceMapper.selectOne(Wrappers.<DeviceEntity>lambdaQuery()
                .eq(DeviceEntity::getDeviceToken, addImageDTO.getDeviceToken())
                .eq(DeviceEntity::getDelete, 0));
        if (device == null) {
            return Result.notFound("设备不存在");
        }
        return imageService.uploadImage(addImageDTO.getBase64Image());
    }

    @Override
    public void logInfo(String title, String detail) {
        var addLogDTO = new AddLogDTO();
        addLogDTO.setLevel("INFO");
        addLogDTO.setTitle(title);
        addLogDTO.setDetail(detail);
        addLog(addLogDTO, true);
    }

    @Override
    public void logWarn(String title, String detail) {
        var addLogDTO = new AddLogDTO();
        addLogDTO.setLevel("WARN");
        addLogDTO.setTitle(title);
        addLogDTO.setDetail(detail);
        addLog(addLogDTO, true);
    }

    @Override
    public void specialScan(AddLogDTO addLogDTO) {
        if (addLogDTO != null && addLogDTO.getDetail() != null && addLogDTO.getDetail().contains("高级资深干员")) {
            try {
                var luckyDog = accountMapper.selectOne(Wrappers.<AccountEntity>lambdaQuery()
                        .eq(AccountEntity::getAccount, addLogDTO.getAccount()));
                if (luckyDog != null) {
                    messageService.push(luckyDog, "高级资深干员提示", "恭喜你获得了高级资深干员！快上游戏看看吧！", addLogDTO.getImageUrl());
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void deleteLog(Long id) {
        var logEntity = logMapper.selectById(id);
        if (logEntity != null) {
            logMapper.updateById(logEntity.setDelete(1));
        }
    }

    @Override
    public PageQueryVO<LogDTO> queryAllLog(Long current, Long size) {
        long safeCurrent = (current != null && current > 0) ? current : 1L;
        long safeSize = (size != null && size > 0 && size <= 100) ? size : 10L;
        var data = logMapper.selectPage(new Page<>(safeCurrent, safeSize), Wrappers.<LogEntity>lambdaQuery()
                .orderByDesc(LogEntity::getId));
        return getLogPageQueryVO(data);
    }

    @Override
    public PageQueryVO<LogDTO> queryLogByAccount(String account, Long current, Long size) {
        long safeCurrent = (current != null && current > 0) ? current : 1L;
        long safeSize = (size != null && size > 0 && size <= 100) ? size : 10L;
        var data = logMapper.selectPage(new Page<>(safeCurrent, safeSize), Wrappers.<LogEntity>lambdaQuery()
                .eq(LogEntity::getAccount, account)
                .orderByDesc(LogEntity::getId));
        return getLogPageQueryVO(data);
    }

    @NonNull
    public PageQueryVO<LogDTO> getLogPageQueryVO(Page<LogEntity> data) {
        var result = new PageQueryVO<LogDTO>();
        result.setCurrent(data.getCurrent());
        result.setPage(data.getPages());
        result.setTotal(data.getTotal());
        for (LogEntity record : data.getRecords()) {
            result.getRecords().add(LogConvert.INSTANCE.toLogDTO(record));
        }
        return result;
    }
}
