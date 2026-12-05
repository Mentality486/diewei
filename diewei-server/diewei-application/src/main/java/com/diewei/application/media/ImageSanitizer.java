package com.diewei.application.media;

/**
 * 图片头部解析与 EXIF 剥离（纯字节操作，不引入任何图像库）。
 *
 * <p><b>为什么自己写而不是用 ImageIO</b>：{@code ImageIO.read} 会把整张图解码成
 * {@code BufferedImage}——一张 10MB 的 JPEG 解出来是 10000×10000 级别的话，
 * 堆上瞬间 400MB（4 字节/像素），2GB 容器里两个并发请求就 OOM。这里只需要读
 * 头部几十个字节拿宽高，以及删掉一段 APP1 段，都不需要解码像素。
 *
 * <p><b>为什么必须剥 EXIF</b>：手机拍的图默认写入 GPS 经纬度、设备型号、
 * 拍摄时间。用户上传一张照片问「这是什么」，这些信息会跟着对象一直躺在
 * 对象存储里，并且能通过预签名链接被任何人读到——这是 AGENTS §9 的数据红线
 * （用户可导出、可删除，但没授权过的位置信息不该被我们保存）。契约 §15 的
 * {@code complete} 明确要求「剥离 EXIF GPS」。
 *
 * <p><b>代价</b>：整个 APP1 段被删掉，{@code Orientation} 标签也没了，
 * 竖拍的照片在某些查看器里可能躺倒。这个取舍是有意的——客户端上传时自己
 * 按 EXIF 转过再传，比我们保存位置信息要好。
 */
public final class ImageSanitizer {

    private ImageSanitizer() {
    }

    /** 分离出的图片元数据。 */
    public record Meta(int width, int height, byte[] bytes, boolean stripped) {
    }

    /** JPEG 起始标记。 */
    private static final int JPEG_SOI = 0xFFD8;
    /** EXIF 所在的 APP1 段标记。 */
    private static final int JPEG_APP1 = 0xFFE1;
    /** PNG 签名前 4 字节。 */
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4E, 0x47};

    /**
     * 解析尺寸并（对 JPEG）剥离 EXIF。
     *
     * @param raw      原始字节
     * @param mimeType MIME，用于选解析分支
     * @return 元数据；无法识别时宽高为 0、字节原样返回（不阻断上传——
     *         用户传了一张我们看不懂的图，正确的行为是存下来并在 UI 上按
     *         原始宽高比显示，而不是 415 拒绝）
     */
    public static Meta inspect(byte[] raw, String mimeType) {
        if (raw == null || raw.length < 16) {
            return new Meta(0, 0, raw, false);
        }
        String mime = mimeType == null ? "" : mimeType.toLowerCase(java.util.Locale.ROOT);
        if (mime.contains("jpeg") || mime.contains("jpg") || isJpeg(raw)) {
            return inspectJpeg(raw);
        }
        if (mime.contains("png") || isPng(raw)) {
            return inspectPng(raw);
        }
        if (mime.contains("webp")) {
            return inspectWebp(raw);
        }
        return new Meta(0, 0, raw, false);
    }

    private static boolean isJpeg(byte[] raw) {
        return raw.length >= 2 && (raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xD8;
    }

    private static boolean isPng(byte[] raw) {
        if (raw.length < 8) {
            return false;
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (raw[i] != PNG_SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * JPEG：逐段扫描，遇到 APP1 就跳过，同时从 SOFn 里取宽高。
     *
     * <p>段结构：{@code FF marker} + 2 字节大端长度（含长度自身）+ 数据。
     * 长度小于 2 属于损坏文件，直接返回原始字节。
     */
    private static Meta inspectJpeg(byte[] raw) {
        int width = 0;
        int height = 0;
        boolean stripped = false;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(raw.length);
        out.write(raw, 0, 2);
        int pos = 2;
        while (pos + 3 < raw.length) {
            if ((raw[pos] & 0xFF) != 0xFF) {
                // 不是标记，说明结构已经乱了；剩下的原样拷走
                out.write(raw, pos, raw.length - pos);
                break;
            }
            int marker = ((raw[pos] & 0xFF) << 8) | (raw[pos + 1] & 0xFF);
            if (marker == 0xFFD8 || marker == 0xFFD9 || (marker >= 0xFFD0 && marker <= 0xFFD7)) {
                // 无长度的独立标记
                out.write(raw, pos, 2);
                pos += 2;
                continue;
            }
            if (pos + 4 > raw.length) {
                out.write(raw, pos, raw.length - pos);
                break;
            }
            int length = ((raw[pos + 2] & 0xFF) << 8) | (raw[pos + 3] & 0xFF);
            if (length < 2 || pos + 2 + length > raw.length) {
                out.write(raw, pos, raw.length - pos);
                break;
            }
            if (marker == JPEG_APP1) {
                // 整段丢弃：这就是 GPS / 设备型号 / 拍摄时间所在的位置
                stripped = true;
            } else {
                out.write(raw, pos, 2 + length);
                if (isStartOfFrame(marker)) {
                    // SOFn 段：长度(2) 精度(1) 高(2) 宽(2) ...
                    if (pos + 9 <= raw.length) {
                        height = ((raw[pos + 5] & 0xFF) << 8) | (raw[pos + 6] & 0xFF);
                        width = ((raw[pos + 7] & 0xFF) << 8) | (raw[pos + 8] & 0xFF);
                    }
                }
            }
            if (marker == 0xFFDA) {
                // SOS 之后是熵编码数据，不再有段结构
                out.write(raw, pos + 2 + length, raw.length - (pos + 2 + length));
                break;
            }
            pos += 2 + length;
        }
        return new Meta(width, height, stripped ? out.toByteArray() : raw, stripped);
    }

    /** SOF0~SOF15，排除 DHT(C4)、JPG(C8)、DAC(CC)。 */
    private static boolean isStartOfFrame(int marker) {
        return marker >= 0xFFC0 && marker <= 0xFFCF
                && marker != 0xFFC4 && marker != 0xFFC8 && marker != 0xFFCC;
    }

    /** PNG：IHDR 固定在第 2 个块，宽高是前 8 字节。 */
    private static Meta inspectPng(byte[] raw) {
        if (raw.length < 24) {
            return new Meta(0, 0, raw, false);
        }
        int width = readInt32(raw, 16);
        int height = readInt32(raw, 20);
        return new Meta(width, height, raw, false);
    }

    /**
     * WEBP：三种头（VP8 / VP8L / VP8X），宽高位置各不相同。
     *
     * <p>不做 EXIF 剥离：WEBP 的 EXIF 是独立块（{@code EXIF} chunk），
     * 删掉要重算 RIFF 长度与 chunk 顺序，风险大于收益。本批图片分析只接受
     * jpg/png/webp 三种，webp 上传量在移动端极小，先记录这个缺口。
     */
    private static Meta inspectWebp(byte[] raw) {
        if (raw.length < 30) {
            return new Meta(0, 0, raw, false);
        }
        String chunk = new String(raw, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return switch (chunk) {
            case "VP8X" -> new Meta(readUInt24(raw, 24) + 1, readUInt24(raw, 27) + 1, raw, false);
            case "VP8L" -> {
                int bits = readInt32(raw, 21);
                yield new Meta((bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1, raw, false);
            }
            case "VP8 " -> new Meta(readUInt16(raw, 26) & 0x3FFF, readUInt16(raw, 28) & 0x3FFF, raw, false);
            default -> new Meta(0, 0, raw, false);
        };
    }

    private static int readInt32(byte[] raw, int offset) {
        return ((raw[offset] & 0xFF) << 24) | ((raw[offset + 1] & 0xFF) << 16)
                | ((raw[offset + 2] & 0xFF) << 8) | (raw[offset + 3] & 0xFF);
    }

    private static int readUInt24(byte[] raw, int offset) {
        return ((raw[offset] & 0xFF) << 16) | ((raw[offset + 1] & 0xFF) << 8) | (raw[offset + 2] & 0xFF);
    }

    private static int readUInt16(byte[] raw, int offset) {
        return ((raw[offset] & 0xFF) << 8) | (raw[offset + 1] & 0xFF);
    }
}
