package moe.dazecake.inquisition.service.impl;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.region.Region;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import moe.dazecake.inquisition.service.intf.ImageService;
import moe.dazecake.inquisition.utils.Result;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.apache.commons.codec.binary.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetUrlRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.util.Date;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Service
public class ImageServiceImpl implements ImageService {

    private static final Pattern JWT_COOKIE_PATTERN = Pattern.compile("JWT=([^;]+)");

    @Resource
    private OkHttpClient okHttpClient;

    // COS
    @Value("${storage.oss.enable:false}")
    private boolean ossEnable;

    @Value("${storage.oss.secretId:}")
    private String secretId;

    @Value("${storage.oss.secretKey:}")
    private String secretKey;

    @Value("${storage.oss.bucket:}")
    private String bucketName;

    @Value("${storage.oss.region:}")
    private String regionName;

    // S3 (AWS SDK v2)
    @Value("${storage.s3.enable:false}")
    private boolean s3Enable;

    @Value("${storage.s3.endpoint:}")
    private String s3Endpoint;

    @Value("${storage.s3.region:us-east-1}")
    private String s3Region;

    @Value("${storage.s3.accessKey:}")
    private String s3AccessKey;

    @Value("${storage.s3.secretKey:}")
    private String s3SecretKey;

    @Value("${storage.s3.bucketName:}")
    private String s3BucketName;

    @Value("${storage.s3.pathStyleAccess:false}")
    private boolean pathStyleAccess;

    // CHFS
    @Value("${storage.chfs.enable:false}")
    private boolean chfsEnable;

    @Value("${storage.chfs.url:}")
    private String chfsUrl;

    @Value("${storage.chfs.username:}")
    private String chfsUsername;

    @Value("${storage.chfs.password:}")
    private String chfsPassword;

    @Value("${storage.chfs.uploadDir:}")
    private String chfsUploadDir;

    private volatile S3Client cachedS3Client;
    private volatile COSClient cachedCosClient;

    private S3Client getS3Client() {
        if (cachedS3Client == null) {
            synchronized (this) {
                if (cachedS3Client == null) {
                    var builder = S3Client.builder()
                            .region(software.amazon.awssdk.regions.Region.of(
                                    (s3Region == null || s3Region.isBlank()) ? "us-east-1" : s3Region))
                            .credentialsProvider(StaticCredentialsProvider.create(
                                    AwsBasicCredentials.create(s3AccessKey, s3SecretKey)))
                            .serviceConfiguration(S3Configuration.builder()
                                    .pathStyleAccessEnabled(pathStyleAccess)
                                    .build());
                    if (s3Endpoint != null && !s3Endpoint.isBlank()) {
                        builder.endpointOverride(URI.create(s3Endpoint.trim()));
                    }
                    cachedS3Client = builder.build();
                }
            }
        }
        return cachedS3Client;
    }

    private COSClient getCosClient() {
        if (cachedCosClient == null) {
            synchronized (this) {
                if (cachedCosClient == null) {
                    cachedCosClient = new COSClient(
                            new BasicCOSCredentials(secretId, secretKey),
                            new ClientConfig(new Region(regionName))
                    );
                }
            }
        }
        return cachedCosClient;
    }

    @PreDestroy
    public void shutdownClients() {
        if (cachedS3Client != null) {
            cachedS3Client.close();
        }
        if (cachedCosClient != null) {
            cachedCosClient.shutdown();
        }
    }

    @Override
    public Result<String> uploadImage(String base64Image) {
        if (base64Image == null || base64Image.isBlank()) {
            return Result.paramError("图片内容为空");
        }
        if (ossEnable) {
            return uploadImageToCos(base64Image);
        } else if (s3Enable) {
            return uploadImageToS3(base64Image);
        } else if (chfsEnable) {
            return uploadImageToCHFS(base64Image);
        } else {
            return Result.failed("未配置任何存储服务");
        }
    }

    private byte[] decodeImageBytes(String base64Image) {
        String cleaned = base64Image;
        int commaIdx = cleaned.indexOf(',');
        if (cleaned.startsWith("data:") && commaIdx > 0) {
            cleaned = cleaned.substring(commaIdx + 1);
        }
        return Base64.decodeBase64(cleaned);
    }

    private String generateFileName() {
        return System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + ".png";
    }

    private Result<String> uploadImageToCos(String base64Image) {
        try {
            byte[] imageBytes = decodeImageBytes(base64Image);
            String fileName = generateFileName();

            com.qcloud.cos.model.ObjectMetadata metadata = new com.qcloud.cos.model.ObjectMetadata();
            metadata.setContentLength(imageBytes.length);
            metadata.setContentType("image/png");

            com.qcloud.cos.model.PutObjectRequest cosRequest =
                    new com.qcloud.cos.model.PutObjectRequest(
                            bucketName,
                            fileName,
                            new ByteArrayInputStream(imageBytes),
                            metadata);

            COSClient cosClient = getCosClient();
            cosClient.putObject(cosRequest);

            Date expirationDate = new Date(System.currentTimeMillis() + 30L * 24 * 60 * 60 * 1000);
            URL url = cosClient.generatePresignedUrl(bucketName, fileName, expirationDate, HttpMethodName.GET);
            return Result.success(url.toString(), "上传成功");
        } catch (Exception e) {
            log.error("【图片存储】 COS 上传失败", e);
            return Result.failed("COS 上传失败: " + e.getMessage());
        }
    }

    private Result<String> uploadImageToS3(String base64Image) {
        try {
            byte[] imageBytes = decodeImageBytes(base64Image);
            String fileName = generateFileName();

            S3Client s3Client = getS3Client();
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(s3BucketName)
                    .key(fileName)
                    .contentType("image/png")
                    .build();

            s3Client.putObject(putRequest, software.amazon.awssdk.core.sync.RequestBody.fromBytes(imageBytes));

            URL url = s3Client.utilities().getUrl(GetUrlRequest.builder()
                    .bucket(s3BucketName)
                    .key(fileName)
                    .build());
            return Result.success(url.toString(), "上传成功");
        } catch (Exception e) {
            log.error("【图片存储】 S3 上传失败", e);
            return Result.failed("S3 上传失败: " + e.getMessage());
        }
    }

    private Result<String> uploadImageToCHFS(String base64Image) {
        String normalizedBase = chfsUrl.endsWith("/") ? chfsUrl.substring(0, chfsUrl.length() - 1) : chfsUrl;
        var loginRequestBody = new FormBody.Builder()
                .add("user", chfsUsername)
                .add("pwd", chfsPassword)
                .build();
        var loginRequest = new Request.Builder()
                .url(normalizedBase + "/chfs/session")
                .post(loginRequestBody)
                .build();
        try (Response loginResponse = okHttpClient.newCall(loginRequest).execute()) {
            if (loginResponse.code() != 201) {
                return Result.failed("登录失败，返回码为 " + loginResponse.code());
            }
            var cookies = loginResponse.headers("Set-Cookie");
            String jwt = null;
            for (String c : cookies) {
                var matcher = JWT_COOKIE_PATTERN.matcher(c);
                if (matcher.find()) {
                    jwt = matcher.group(1);
                }
            }
            if (jwt == null) {
                return Result.failed("登录失败，无法获取 Cookie");
            }

            byte[] imageBytes = decodeImageBytes(base64Image);
            String fileName = generateFileName();

            var uploadRequestBody = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", fileName,
                            okhttp3.RequestBody.create(imageBytes, MediaType.parse("image/png")))
                    .addFormDataPart("folder", chfsUploadDir)
                    .build();
            var uploadRequest = new Request.Builder()
                    .url(normalizedBase + "/chfs/upload")
                    .post(uploadRequestBody)
                    .addHeader("Cookie", "JWT=" + jwt + "; user=" + chfsUsername)
                    .build();
            try (Response uploadResponse = okHttpClient.newCall(uploadRequest).execute()) {
                if (uploadResponse.code() != 201) {
                    return Result.failed("上传失败，返回码为 " + uploadResponse.code());
                }
                String downloadUrl = normalizedBase + "/chfs/shared" + chfsUploadDir + "/" + fileName;
                return Result.success(downloadUrl, "上传成功");
            }
        } catch (IOException e) {
            log.error("【图片存储】 CHFS 上传失败", e);
            return Result.failed("CHFS 上传失败: " + e.getMessage());
        }
    }
}
