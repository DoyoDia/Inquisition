package moe.dazecake.inquisition.service.impl;

import jakarta.annotation.Resource;
import moe.dazecake.inquisition.model.dto.heartbeat.HeartBeatDTO;
import moe.dazecake.inquisition.service.intf.HeartBeatService;
import moe.dazecake.inquisition.utils.DynamicInfo;
import moe.dazecake.inquisition.utils.Result;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class HeartBeatServiceImpl implements HeartBeatService {

    @Resource
    DynamicInfo dynamicInfo;

    @Override
    public Result<String> postHeartBeat(HeartBeatDTO heartBeat) {
        Result<String> result = new Result<>();
        if (heartBeat == null || heartBeat.getDeviceToken() == null || heartBeat.getDeviceToken().isBlank()) {
            return result.setCode(400).setMsg("deviceToken不能为空");
        }

        // 状态更新
        dynamicInfo.getDeviceCounterMap().put(heartBeat.getDeviceToken(), 3);
        dynamicInfo.getDeviceStatusMap().put(
                heartBeat.getDeviceToken(),
                heartBeat.getStatus() != null ? heartBeat.getStatus() : 1
        );

        if (dynamicInfo.getWaitUserList().isEmpty()) {
            result.setCode(200);
        } else {
            result.setCode(201);
        }

        // 停机检查（严格保留速通 V1 协议的 code=500 停机信号）
        if (dynamicInfo.getHaltList().contains(heartBeat.getDeviceToken())) {
            result.setCode(500);
        }
        return result.setMsg("success");
    }

    @Override
    public Result<String> postHaltComplete(HeartBeatDTO heartBeat) {
        Result<String> result = new Result<>();
        if (heartBeat != null && heartBeat.getDeviceToken() != null) {
            dynamicInfo.getHaltList().removeIf(token -> Objects.equals(token, heartBeat.getDeviceToken()));
        }
        return result.setCode(200).setMsg("success");
    }
}
