package com.diewei.common.port;

import java.time.Duration;
import java.util.Optional;

/**
 * 对象存储端口（S3 兼容：开发态 MinIO / 生产态任意 S3）。
 *
 * <p><b>为什么需要这个端口</b>：第 7 批第一次出现「用户上传的文件」与「模型产出的
 * 二进制」（知识库文档、图片、音频）。这些内容有两个共同点——可能很大、可能被删除。
 * 存进 PostgreSQL 会让主库膨胀几个数量级，也让备份失去可操作性；而直接依赖
 * {@code software.amazon.awssdk} 会让 {@code application} 编排层捆上 30MB 的 SDK。
 *
 * <p><b>为什么端口放在 common、实现放在 security</b>：与 {@link JobQueue} 同一理由。
 * {@code application} 只依赖 {@code common/domain/gateway}，它能注入本端口；
 * {@code security} 有成套的「与外部世界打交道」的落地设施（Redis、JWT、加解密），
 * SDK 依赖下沉到这里不引入新的模块耦合（D-101）。
 *
 * <p><b>为什么上传用预签名而不是服务端中转</b>：一份 20MB 的 PDF 经后端中转，
 * 意味着它要占满一整条请求线程的堆内存、经过 nginx 的 body 缓冲、再吐给 S3。
 * 预签名把字节流直接交给客户端→存储，后端只签一个 URL。代价是后端拿不到
 * 上传进度，所以必须在 {@code complete} 时回源核对（{@link #stat}）。
 *
 * <p><b>本端口不吞异常</b>：存储不可用是基础设施故障，必须让调用方看见并决定
 * 「503 还是降级」。唯一例外是 {@link #delete}——删除一个不存在的对象是幂等成功。
 */
public interface StorageGateway {

    /** 预签名上传 URL 的默认有效期：15 分钟。 */
    Duration DEFAULT_PUT_TTL = Duration.ofMinutes(15);

    /** 预签名下载 URL 的默认有效期：10 分钟。 */
    Duration DEFAULT_GET_TTL = Duration.ofMinutes(10);

    /**
     * 签发一个上传用预签名 URL（HTTP PUT）。
     *
     * <p>约束由客户端说话、由 {@code complete} 核对：签 URL 时就绑定 {@code key}
     * 与 {@code contentType}，客户端改不了目标位置。但只要拿到 URL 就能往这个 key
     * 写任意大小的内容，所以 {@code complete} 必须用 {@link #stat} 回源核对
     * 真实大小，不能相信客户端报的数字。
     *
     * @param key         对象键（由调用方生成，规则见 D-101）
     * @param contentType 内容类型；客户端上传时必须一致，否则签名不匹配
     * @param ttl         有效期；{@code null} 用 {@link #DEFAULT_PUT_TTL}
     * @return 完整的上传 URL
     */
    String presignPut(String key, String contentType, Duration ttl);

    /**
     * 签发一个下载用预签名 URL（HTTP GET）。
     *
     * <p>返回给用户的对象地址一律是预签名 URL 而不是公开链接：
     * bucket 永不开公共读，URL 到期即失效，天然实现了「媒体有生命周期」。
     *
     * @param key 对象键
     * @param ttl 有效期；{@code null} 用 {@link #DEFAULT_GET_TTL}
     * @return 完整的下载 URL
     */
    String presignGet(String key, Duration ttl);

    /**
     * 查询对象元信息（存在性、大小、内容类型）。
     *
     * <p>这是 {@code complete} 环节的唯一可信来源：预签名上传绕过了后端，
     * 客户端报的 {@code size} 只配用来做「先做个粗略校验」，最终必须以此为准。
     *
     * @param key 对象键
     * @return 对象存在时的元信息；不存在时为空
     */
    Optional<Stat> stat(String key);

    /**
     * 读取对象全部字节。
     *
     * <p>只用于「解析文档」「读图片尺寸」这类必须拿到内容的小对象场景。
     * 大对象不应走这里——它会整块进堆内存。调用方必须在调用前用
     * {@link #stat} 确认大小在可接受范围内。
     *
     * @param key 对象键
     * @return 对象内容
     */
    byte[] read(String key);

    /**
     * 删除一个对象。
     *
     * <p>幂等：对象不存在时静默成功。这不是「吞异常」，而是 S3 的语义本身如此
     * （DELETE 一个不存在的 key 返回 204）；把它当失败会让清理任务永远重试。
     *
     * @param key 对象键
     */
    void delete(String key);

    /**
     * 服务端直写一个小对象。
     *
     * <p><b>为什么端口里要有这个看起来「违背预签名初衷」的方法</b>：有两类对象
     * 的字节本来就是后端产生的、而且很小——TTS 合成的音频（几十到几百 KB）、
     * 剥离 EXIF 后的图片（≤10MB，本来就已经在堆里了）。让它们再走一遍
     * 「签 URL 给客户端、客户端再传回来」的流程毫无意义。
     *
     * <p>大对象（知识库文档）仍然走预签名直传，不允许调用本方法。
     *
     * @param key         对象键
     * @param content     内容
     * @param contentType 内容类型
     */
    void putObject(String key, byte[] content, String contentType);

    /**
     * 当前配置的桶名。
     *
     * <p>写进 {@code media_asset.bucket} 与 {@code object_key} 一起构成对象的
     * 唯一位置：将来换桶或双写时，「这行记录在哪个桶里」必须是数据而不是配置。
     */
    String bucket();

    /**
     * 对象元信息。
     *
     * @param size        字节数
     * @param contentType 内容类型；存储未记录时可能是 {@code application/octet-stream}
     * @param etag        存储侧的内容摘要；注意它<b>不是</b> MD5（分片上传时会带 {@code -N} 后缀）
     */
    record Stat(long size, String contentType, String etag) {
    }
}
