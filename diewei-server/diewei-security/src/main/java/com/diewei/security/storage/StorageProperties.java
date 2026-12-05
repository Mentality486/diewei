package com.diewei.security.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * 对象存储配置（S3 兼容）。
 *
 * <p><b>为什么凭据从环境变量来</b>：AGENTS §5 禁令 6，任何密钥不得硬编码、
 * 不得入库。这里只声明「从哪个环境变量读」，值由部署环境提供。
 *
 * @param endpoint       服务端点；开发态 {@code http://localhost:9000}（MinIO），生产态留空走 AWS
 * @param region         区域名；S3 兼容存储通常用 {@code us-east-1} 即可（签名算法要它，但服务端不校验）
 * @param accessKey      访问键
 * @param secretKey      访问密钥
 * @param bucket         桶名
 * @param pathStyle      是否用 path-style 寻址（{@code http://host/bucket/key}）
 * @param presignPutTtl  上传预签名有效期
 * @param presignGetTtl  下载预签名有效期
 * @param maxObjectBytes 允许读取到内存的单个对象上限（{@code read} 前的护栏）
 */
@ConfigurationProperties(prefix = "diewei.storage")
public record StorageProperties(
        @DefaultValue("") String endpoint,
        @DefaultValue("us-east-1") String region,
        @DefaultValue("") String accessKey,
        @DefaultValue("") String secretKey,
        @DefaultValue("diewei") String bucket,
        @DefaultValue("true") boolean pathStyle,
        @DefaultValue("15m") Duration presignPutTtl,
        @DefaultValue("10m") Duration presignGetTtl,
        @DefaultValue("33554432") long maxObjectBytes) {

    /**
     * 为什么 {@code pathStyle} 默认 <b>true</b>。
     *
     * <p>MinIO 单机部署没有通配 DNS，virtual-hosted 形式
     * （{@code http://bucket.localhost:9000/key}）解析不到。AWS 两种都支持，
     * 所以默认取兼容性更好的那种；接真正的 AWS S3 时再显式置 false。
     */
    public StorageProperties {
    }

    /** 是否配置完整、可以启用对象存储。 */
    public boolean configured() {
        return !endpoint.isBlank() && !accessKey.isBlank() && !secretKey.isBlank() && !bucket.isBlank();
    }
}
