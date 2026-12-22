package moe.dazecake.inquisition.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.mapper.DeviceMapper;
import moe.dazecake.inquisition.model.dto.chinac.ChinacPageListEntity;
import moe.dazecake.inquisition.model.dto.chinac.ChinacPhoneEntity;
import moe.dazecake.inquisition.model.dto.chinac.ChinacResult;
import moe.dazecake.inquisition.model.dto.chinac.ChinacScreenshotEntity;
import moe.dazecake.inquisition.model.entity.DeviceEntity;
import moe.dazecake.inquisition.service.intf.ChinacService;
import moe.dazecake.inquisition.utils.Encoder;
import moe.dazecake.inquisition.utils.UrlUtil;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

@Slf4j
@Service
public class ChinacServiceImpl implements ChinacService {

    private static final DateTimeFormatter UTC_DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss Z", Locale.CHINESE);
    private static final Gson GSON = new Gson();
    private static final MediaType JSON_UTF8 = MediaType.parse("application/json;charset=UTF-8");

    @Value("${inquisition.chinac.AccessKey:}")
    private String accessKey;

    @Value("${inquisition.chinac.AccessKeySecret:}")
    private String accessKeySecret;

    @Value("${inquisition.chinac.Version:1.0}")
    private String version;

    @Resource
    private DeviceMapper deviceMapper;

    @Resource
    private OkHttpClient okHttpClient;

    @Override
    public Request createRequest(HashMap<String, Object> queryMap) {
        return createRequest(queryMap, "https://api.chinac.com/v2");
    }

    @Override
    public Request createRequest(HashMap<String, Object> queryMap, String url) {
        HashMap<String, Object> publicParams = new HashMap<>();
        String date = ZonedDateTime.now().format(UTC_DATE_FORMATTER);
        publicParams.put("AccessKeyId", accessKey);
        publicParams.put("Version", version);
        publicParams.put("Date", date);
        publicParams.put("Action", queryMap.get("Action"));
        queryMap.remove("Action");

        Map<String, Object> treeQueryMap = new TreeMap<>(publicParams);

        StringBuilder params = new StringBuilder();
        for (String key : treeQueryMap.keySet()) {
            if (treeQueryMap.get(key) != null) {
                params.append(key).append("=").append(UrlUtil.urlEncode(treeQueryMap.get(key).toString())).append("&");
            }
        }
        String paramsStrForMd5 = params.deleteCharAt(params.length() - 1).toString();

        String stringToSign = "POST\n" + Encoder.MD5(paramsStrForMd5) + "\napplication/json;charset=UTF-8\n" + UrlUtil.urlEncode(date) + "\n";

        String signature = UrlUtil.getSign(accessKeySecret, stringToSign, "HmacSHA256");
        params.append("&Signature=").append(UrlUtil.urlEncode(signature));

        HttpUrl httpUrl = Objects.requireNonNull(HttpUrl.parse(url + "/?" + params)).newBuilder().build();
        RequestBody requestBody = RequestBody.create(GSON.toJson(queryMap), JSON_UTF8);

        return new Request.Builder().url(httpUrl.toString())
                .post(requestBody)
                .addHeader("Content-Type", "application/json;charset=UTF-8")
                .addHeader("Date", date).build();
    }

    @Override
    public ArrayList<String> createDevice(String Region, String CloudPhoneImageId, String PayType,
                                          Integer ProductModelId, Integer Period, String GroupId,
                                          String NetworkPacketId, Integer Num) {
        HashMap<String, Object> queryMap = new HashMap<>();
        queryMap.put("Action", "OpenCloudPhone");
        queryMap.put("Region", Region);
        queryMap.put("CloudPhoneImageId", CloudPhoneImageId);
        queryMap.put("PayType", PayType);
        queryMap.put("ProductModelId", ProductModelId);
        if (Period != null) queryMap.put("Period", Period);
        if (GroupId != null) queryMap.put("GroupId", GroupId);
        if (NetworkPacketId != null) queryMap.put("NetworkPacketId", NetworkPacketId);
        if (Num != null) queryMap.put("Num", Num);

        try (Response response = okHttpClient.newCall(createRequest(queryMap)).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                ChinacResult<HashMap<String, ArrayList<String>>> result = GSON.fromJson(
                        response.body().string(),
                        new TypeToken<ChinacResult<HashMap<String, ArrayList<String>>>>() {}.getType());
                if (result != null && result.getCode() == 10000) {
                    log.info("【Chinac】 购买设备成功");
                    return result.getData().get("ResourceIds");
                }
            } else {
                log.error("【Chinac】 购买设备失败: {}", response);
            }
        } catch (IOException e) {
            log.error("【Chinac】 购买设备异常", e);
        }
        return null;
    }

    @Override
    public ChinacResult<ChinacPageListEntity> queryDeviceList(Integer PageNo, Integer PageSize) {
        HashMap<String, Object> queryMap = new HashMap<>();
        queryMap.put("Action", "ListCloudPhone");
        queryMap.put("PageNo", PageNo);
        queryMap.put("PageSize", PageSize);

        try (Response response = okHttpClient.newCall(createRequest(queryMap)).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                ChinacResult<ChinacPageListEntity> result = GSON.fromJson(
                        response.body().string(),
                        new TypeToken<ChinacResult<ChinacPageListEntity>>() {}.getType());
                if (result != null && result.getCode() == 10000) {
                    return result;
                }
            }
        } catch (IOException e) {
            log.error("【Chinac】 查询设备列表异常", e);
        }
        return null;
    }

    @Override
    public ArrayList<ChinacPhoneEntity> queryAllDeviceList() {
        var firstInfo = queryDeviceList(1, 10);
        if (firstInfo == null || firstInfo.getData() == null || firstInfo.getData().getList() == null) {
            return new ArrayList<>();
        }
        var deviceList = new ArrayList<>(firstInfo.getData().getList());
        int totalPage = firstInfo.getData().getPage().getOrDefault("TotalPage", 1);
        for (int i = 2; i <= totalPage; i++) {
            var nextPage = queryDeviceList(i, 10);
            if (nextPage != null && nextPage.getData() != null && nextPage.getData().getList() != null) {
                deviceList.addAll(nextPage.getData().getList());
            }
        }
        return deviceList;
    }

    @Override
    public boolean renewDevice(String Region, String Id, Integer Period) {
        HashMap<String, Object> queryMap = new HashMap<>();
        queryMap.put("Action", "RenewCloudPhone");
        queryMap.put("Region", Region);
        queryMap.put("Id", Id);
        queryMap.put("Period", Period);

        try (Response response = okHttpClient.newCall(createRequest(queryMap)).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                ChinacResult<HashMap<String, ArrayList<String>>> result = GSON.fromJson(
                        response.body().string(),
                        new TypeToken<ChinacResult<HashMap<String, ArrayList<String>>>>() {}.getType());
                return result != null && result.getCode() == 10000;
            }
        } catch (IOException e) {
            log.error("【Chinac】 续费设备异常", e);
        }
        return false;
    }

    @Override
    public String getDeviceRemoteControlUrl(String Region, String Id, Integer Duration, boolean AutoDisconnect,
                                            boolean AllowGroupControl, ArrayList<String> SalveCloudPhoneIds) {
        HashMap<String, Object> queryMap = new HashMap<>();
        queryMap.put("Action", "GetPhonePageUrl");
        queryMap.put("Region", Region);
        queryMap.put("Id", Id);
        if (Duration != null) queryMap.put("Duration", Duration);
        queryMap.put("AutoDisconnect", AutoDisconnect);
        queryMap.put("AllowGroupControl", AllowGroupControl);
        if (AllowGroupControl) queryMap.put("SalveCloudPhoneIds", SalveCloudPhoneIds);

        try (Response response = okHttpClient.newCall(createRequest(queryMap)).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                ChinacResult<HashMap<String, String>> result = GSON.fromJson(
                        response.body().string(),
                        new TypeToken<ChinacResult<HashMap<String, String>>>() {}.getType());
                if (result != null && result.getCode() == 10000) {
                    return result.getData().get("Url");
                }
            }
        } catch (IOException e) {
            log.error("【Chinac】 获取远程控制地址异常", e);
        }
        return null;
    }

    @Override
    public HashMap<String, String> getDeviceControlInfo(ArrayList<String> Ids, String Region) {
        HashMap<String, Object> queryMap = new HashMap<>();
        queryMap.put("Action", "GetCmdApiSignature");
        queryMap.put("Ids", Ids);
        queryMap.put("Region", Region);

        try (Response response = okHttpClient.newCall(createRequest(queryMap)).execute()) {
            if (response.isSuccessful() && response.body() != null) {
                ChinacResult<HashMap<String, String>> result = GSON.fromJson(
                        response.body().string(),
                        new TypeToken<ChinacResult<HashMap<String, String>>>() {}.getType());
                if (result != null && result.getCode() == 10000) {
                    return result.getData();
                }
            }
        } catch (IOException e) {
            log.error("【Chinac】 获取控制签名异常", e);
        }
        return null;
    }

    @Override
    public HashMap<String, String> getDeviceScreenshot(ArrayList<String> Ids, String Region) {
        HashMap<String, String> imageMap = new HashMap<>();
        if (Ids == null || Ids.isEmpty()) {
            return imageMap;
        }
        List<DeviceEntity> deviceList = deviceMapper.selectList(Wrappers.<DeviceEntity>lambdaQuery()
                .in(DeviceEntity::getDeviceToken, Ids)
                .eq(DeviceEntity::getDelete, 0));
        deviceList.removeIf(device -> device.getChinac() == null || device.getChinac() != 1);
        var ids = new ArrayList<String>();
        deviceList.forEach(it -> ids.add(it.getDeviceToken()));
        if (ids.isEmpty()) {
            return imageMap;
        }
        HashMap<String, String> controlInfo = getDeviceControlInfo(ids, Region);
        if (controlInfo == null) {
            return imageMap;
        }
        for (String id : ids) {
            var queryMap = new HashMap<String, Object>();
            queryMap.put("RToken", controlInfo.get("RToken"));
            queryMap.put("Id", id);

            Request request = new Request.Builder()
                    .url(Objects.requireNonNull(HttpUrl.parse(controlInfo.get("ApiUrl")
                            + "/cloudPhone/cmd/screenShot?Signature="
                            + UrlUtil.urlEncode(controlInfo.get("Signature")))).newBuilder().build())
                    .post(RequestBody.create(GSON.toJson(queryMap), JSON_UTF8))
                    .build();

            try (Response response = okHttpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    ChinacScreenshotEntity result = GSON.fromJson(response.body().string(), ChinacScreenshotEntity.class);
                    if (result != null && result.getResponseCode() == 100000 && result.getResponseData() != null) {
                        imageMap.put(id, result.getResponseData().get("Img"));
                    }
                }
            } catch (IOException e) {
                log.error("【Chinac】 获取设备 {} 截图异常", id, e);
            }
        }
        return imageMap;
    }
}
