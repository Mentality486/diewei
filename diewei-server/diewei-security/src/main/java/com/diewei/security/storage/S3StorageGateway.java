package com.diewei.security.storage;

import com.diewei.common.port.StorageGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;

/**
 * {@link StorageGateway} 的 S3 兼容实现（AWS SDK v2）。
 *
 * <p><b>为什么落在 {@code diewei-security}</b>：同 {@code RedisExpiringStore}，
 * 本模块是「与外部世界打交道」的落地层，持有 SDK 依赖不影响任何上层模块的
 * 依赖清单（D-101）。
 *
 * <p><b>为什么用 {@code url-connection-client} 而不是默认的 {@code netty-nio-client}</b>：
 * Netty 客户端会起一组事件循环线程。本项目的调用形态是「一次 complete 里做一个
 * HEAD、一次解析里读一个对象」，全同步、并发低；Netty 带来的收益抵不过
 * 「多出十几个非守护线程、关闭时可能漏 join」的成本。而且容器内存只有 2GB，
 * 每多一套 event loop 都是实打实的堆外开销。
 *
 * <p><b>为什么不在启动时建桶</b>：桶属于部署态资源（由 compose 或运维创建）。
 * 应用启动就去建桶，会让「权限只有读写不建桶」的正式环境直接启动失败；
 * 桶不存在时应该在第一次真正用到时报错，而不是拖垮整个进程。
 *
 * <p><b>为什么用 {@code @ConditionalOnProperty}</b>：{@code diewei.storage.endpoint}
 * 未配置时（例如只看认证的开发环境）不装配本 Bean，{@code application} 里对
 * {@link StorageGateway} 的注入用 {@code ObjectProvider} 兜底。这比「配一个假端点
 * 让它在运行期炸」要诚实得多。
 */
@Component
@ConditionalOnProperty(prefix = "diewei.storage", name = "endpoint", matchIfMissing = false)
public class S3StorageGateway implements StorageGateway {

    private static final Logger log = LoggerFactory.getLogger(S3StorageGateway.class);

    private final StorageProperties properties;
    private final S3Client client;
    private final S3Presigner presigner;

    public S3StorageGateway(StorageProperties properties) {
        this.properties = properties;
        if (!properties.configured()) {
            // 配置不全时构造失败是「启动失败」而不是「运行期 500」：
            // 一个半配好的存储，任何一次上传都会失败，不如让它启动时就说话。
            throw new IllegalStateException("对象存储配置不完整：diewei.storage.{endpoint,access-key,secret-key,bucket} 必须全部提供");
        }
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()));
        S3Configuration s3Config = S3Configuration.builder()
                .pathStyleAccessEnabled(properties.pathStyle())
                .build();
        this.client = S3Client.builder()
                .endpointOverride(URI.create(properties.endpoint()))
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Config)
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        this.presigner = S3Presigner.builder()
                .endpointOverride(URI.create(properties.endpoint()))
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials)
                .serviceConfiguration(s3Config)
                .build();
        log.info("对象存储已装配 endpoint={} bucket={} pathStyle={}", properties.endpoint(), properties.bucket(), properties.pathStyle());
    }

    @Override
    public String presignPut(String key, String contentType, Duration ttl) {
        Duration effective = ttl == null ? properties.presignPutTtl() : ttl;
        PutObjectRequest objectRequest = PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .contentType(contentType)
                .build();
        return presigner.presignPutObject(PutObjectPresignRequest.builder()
                .signatureDuration(effective)
                .putObjectRequest(objectRequest)
                .build()).url().toString();
    }

    @Override
    public String presignGet(String key, Duration ttl) {
        Duration effective = ttl == null ? properties.presignGetTtl() : ttl;
        GetObjectRequest objectRequest = GetObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .build();
        return presigner.presignGetObject(GetObjectPresignRequest.builder()
                .signatureDuration(effective)
                .getObjectRequest(objectRequest)
                .build()).url().toString();
    }

    @Override
    public Optional<Stat> stat(String key) {
        try {
            HeadObjectResponse response = client.headObject(HeadObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(key)
                    .build());
            return Optional.of(new Stat(response.contentLength(), response.contentType(), response.eTag()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            // HEAD 一个不存在的 key，S3 返回 404 但**响应体为空**，SDK 因此抛的是
            // 泛化的 S3Exception 而不是 NoSuchKeyException（它需要解析 XML body）。
            // 这个分支不处理的话，每个「上传了但没传完」的对象都会 500。
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public byte[] read(String key) {
        Optional<Stat> stat = stat(key);
        if (stat.isEmpty()) {
            throw new IllegalStateException("对象不存在：" + key);
        }
        if (stat.get().size() > properties.maxObjectBytes()) {
            // 护栏：不让一个 500MB 的对象把堆内存打穿。正常的知识库文档与图片
            // 都远小于 32MB，超限说明这个对象不该走同步读取。
            throw new IllegalStateException("对象过大，不允许同步读取：" + key + " size=" + stat.get().size());
        }
        ResponseBytes<GetObjectResponse> bytes = client.getObjectAsBytes(GetObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .build());
        return bytes.asByteArray();
    }

    @Override
    public void delete(String key) {
        try {
            client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(key)
                    .build());
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                // 幂等语义（见端口 javadoc）：删不存在的对象算成功
                return;
            }
            throw e;
        }
    }

    /**
     * 服务端直传（用于系统生成的对象：TTS 输出、导出包）。
     *
     * <p>不在 {@link StorageGateway} 端口里：用户上传走预签名，只有系统生成的
     * 对象才需要服务端直接写，而这种场景目前只有 TTS（且 TTS 未配置时根本不产对象）。
     * 把它放进端口会让端口多一个「只有一种用途」的方法，将来清理任务还要为它写桩。
     */
    public void putObject(String key, byte[] content, String contentType) {
        client.putObject(PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .contentType(contentType)
                .build(), RequestBody.fromBytes(content));
    }

    /** 桶名，供上层拼 URL 或记日志。 */
    public String bucket() {
        return properties.bucket();
    }
}
