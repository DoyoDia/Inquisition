package moe.dazecake.inquisition.service.impl;

import com.google.gson.Gson;
import jakarta.annotation.Resource;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.model.dto.http.BiliLoginRes;
import moe.dazecake.inquisition.model.dto.http.BiliPerLoginRes;
import moe.dazecake.inquisition.model.dto.http.OfficialLoginRes;
import moe.dazecake.inquisition.service.intf.HttpService;
import moe.dazecake.inquisition.utils.Encoder;
import okhttp3.FormBody;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Slf4j
@Service
public class HttpServiceImpl implements HttpService {

    public static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final Gson GSON = new Gson();
    private static final Pattern PEM_PATTERN = Pattern.compile("(?m)(?s)^---*BEGIN.*---*$(.*)^---*END.*---*$.*");

    private static final Map<String, String> BILI_HEADERS = Map.of(
            "User-Agent", "Mozilla/5.0 BSGameSDK",
            "Host", "line1-sdk-center-login-sh.biligame.net",
            "Content-Type", "application/x-www-form-urlencoded"
    );

    @Resource
    private OkHttpClient client;

    private Map<String, String> newBaseBiliParams() {
        Map<String, String> params = new HashMap<>();
        params.put("apk_sign", "4502a02a00395dec05a4134ad593224d");
        params.put("app_id", "952");
        params.put("app_ver", "1.8.01");
        params.put("game_id", "952");
        params.put("merchant_id", "328");
        params.put("server_id", "1178");
        params.put("timestamp", String.valueOf(System.currentTimeMillis()));
        params.put("version", "3");
        return params;
    }

    @SneakyThrows
    private String getPass(String password) {
        Map<String, String> params = newBaseBiliParams();
        params.put("cipher_type", "bili_login_rsa");
        Request request = new Request.Builder()
                .url("https://line1-sdk-center-login-sh.biligame.net/api/external/issue/cipher/v3")
                .headers(Headers.of(BILI_HEADERS))
                .post(execParam(params))
                .build();
        try (Response response = client.newCall(request).execute()) {
            if (response.body() == null) {
                return "";
            }
            var res = GSON.fromJson(response.body().string(), BiliPerLoginRes.class);
            var hash = res != null ? res.getHash() : null;
            if (hash != null) {
                return rsaEncrypt(hash + password, res.getCipher_key());
            }
            return "";
        }
    }

    private RequestBody execParam(Map<String, String> params) {
        FormBody.Builder builder = new FormBody.Builder();
        ArrayList<String> keys = new ArrayList<>(params.keySet());
        Collections.sort(keys);

        StringBuilder sign = new StringBuilder();
        for (String key : keys) {
            String value = Objects.requireNonNullElse(params.get(key), "");
            builder.add(key, value);
            sign.append(value);
        }
        builder.add("sign", Encoder.MD5(sign + "8783abfb533544c59e598cddc933d1bf"));
        return builder.build();
    }

    @SneakyThrows
    private String rsaEncrypt(String plain, String publicKey) {
        byte[] decoded = Base64.getDecoder().decode(
                PEM_PATTERN.matcher(publicKey).replaceFirst("$1").replace("\n", "").replace("\r", "")
        );
        RSAPublicKey pubKey = (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(decoded));
        Cipher cipher = Cipher.getInstance("RSA");
        cipher.init(Cipher.ENCRYPT_MODE, pubKey);
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public boolean isOfficialAccountWork(String phone, String password) {
        String bodyJson = GSON.toJson(Map.of(
                "password", Objects.requireNonNullElse(password, ""),
                "phone", Objects.requireNonNullElse(phone, "")
        ));
        Request request = new Request.Builder()
                .url("https://as.hypergryph.com/user/auth/v1/token_by_phone_password")
                .post(RequestBody.create(bodyJson, JSON))
                .build();
        try (Response response = client.newCall(request).execute()) {
            if (response.body() == null) {
                return false;
            }
            var res = GSON.fromJson(response.body().string(), OfficialLoginRes.class);
            return res != null && res.getStatus() == 0;
        } catch (Exception e) {
            log.warn("【官服校验】 请求异常: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean isBiliAccountWork(String account, String password) {
        try {
            Map<String, String> params = newBaseBiliParams();
            params.put("pwd", getPass(password));
            params.put("user_id", Objects.requireNonNullElse(account, ""));
            Request request = new Request.Builder()
                    .url("https://line1-sdk-center-login-sh.biligame.net/api/external/login/v3")
                    .headers(Headers.of(BILI_HEADERS))
                    .post(execParam(params))
                    .build();
            try (Response response = client.newCall(request).execute()) {
                if (response.body() == null) {
                    return false;
                }
                var res = GSON.fromJson(response.body().string(), BiliLoginRes.class);
                return res != null && res.getCode() == 0;
            }
        } catch (Exception e) {
            log.warn("【B服校验】 请求异常: {}", e.getMessage());
            return false;
        }
    }
}
