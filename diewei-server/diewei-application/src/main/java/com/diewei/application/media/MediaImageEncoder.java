package com.diewei.application.media;

import com.diewei.common.port.StorageGateway;
import com.diewei.domain.media.entity.MediaAsset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.Locale;

/**
 * 把对象存储里的图片读成 {@code data:<mime>;base64,...}。
 *
 * <p><b>为什么整个平台都用 base64 而不用预签名 URL</b>：本机网关（magpie，
 * {@code 127.0.0.1:3425}）把 {@code image_url} 原样转给云端 provider，由<b>云端</b>
 * 去拉这张图；MinIO 的 {@code http://127.0.0.1:9000/...} 是私网地址，云端拉不到，
 * 统一返 {@code 400 / 11133}。实测公网 URL 与 base64 两种形态都能识图，
 * 而项目里的图全在 MinIO 上，所以只有 base64 这条路可用（D-118）。
 *
 * <p><b>为什么单独抽一个组件而不是各服务各写一份</b>：图片分析
 * （{@link MediaAnalysisService}）与带图对话（{@code ChatService}）都要发图，
 * 而「读字节 + 猜 mime + 编码」这三步只要有一处与另一处不一致，就会出现
 * 「分析能识图、对话不能」这种最难查的不一致。取舍口径只允许存在一份。
 *
 * <p><b>体积</b>：{@code storage.read} 内部先 {@code stat} 再拦
 * {@code maxObjectBytes}（32MB），图片上传上限 10MB（{@code MediaService.MAX_IMAGE_BYTES}），
 * base64 后最多 13.3MB。网关实测 19.4MB 请求体仍返 200。
 */
@Component
@RequiredArgsConstructor
public class MediaImageEncoder {

    private final StorageGateway storage;

    /** 读对象并编码成 data URL。 */
    public String dataUrlOf(MediaAsset asset) {
        return dataUrlOf(asset.getObjectKey(), asset.getMimeType());
    }

    /**
     * 读对象并编码成 data URL。
     *
     * <p><b>mime 可能为空</b>：{@code media_asset.mime_type} 列可空，历史上传可能没写。
     * 空时按文件头推断（PNG / JPEG / WEBP / GIF），都认不出就按 {@code image/jpeg} 兜底——
     * 上游对错标 mime 的容忍度很高（它自己看字节），但不接受缺失的 mime。
     */
    public String dataUrlOf(String objectKey, String mimeType) {
        byte[] raw = storage.read(objectKey);
        String mime = (mimeType == null || mimeType.isBlank())
                ? sniffImageMime(raw)
                : mimeType.trim().toLowerCase(Locale.ROOT);
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(raw);
    }

    /** 按文件头猜图片 mime。只认媒体域允许的四种（png/jpeg/webp/gif）。 */
    public static String sniffImageMime(byte[] raw) {
        if (raw != null && raw.length >= 12) {
            if ((raw[0] & 0xFF) == 0x89 && raw[1] == 'P' && raw[2] == 'N' && raw[3] == 'G') {
                return "image/png";
            }
            if ((raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xD8) {
                return "image/jpeg";
            }
            if (raw[0] == 'R' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == 'F'
                    && raw[8] == 'W' && raw[9] == 'E' && raw[10] == 'B' && raw[11] == 'P') {
                return "image/webp";
            }
            if (raw[0] == 'G' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == '8') {
                return "image/gif";
            }
        }
        return "image/jpeg";
    }
}
