package com.diewei.application.media;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 图片头解析与 EXIF 剥离、对象键规则、语音状态映射。
 *
 * <p><b>为什么这些要单独测</b>：
 * <ul>
 *   <li>EXIF 剥离是<b>安全</b>功能。剥不掉 GPS 不会让任何功能坏掉，
 *       只会让用户家里拍的照片带上经纬度躺在对象存储里。这类问题
 *       不会有人报 bug，只能靠测试钉住。</li>
 *   <li>对象键规则决定「对象到底存在哪」。写错了上传能成功、下载也能成功，
 *       直到某天有人要从 {@code media_asset} 反推对象位置时才发现推不出来。</li>
 *   <li>语音状态映射是 4 对 4 的错位映射（PENDING↔QUEUED、GENERATING↔PROCESSING），
 *       看起来像巧合，实际是两套词表的历史差异。</li>
 * </ul>
 */
class MediaRulesTest {

    // ---------- JPEG ----------

    @Test
    @DisplayName("JPEG：剥掉 APP1(EXIF)，从 SOF0 读出宽高，剩余字节完整保留")
    void jpegStripsExifAndReadsSize() {
        byte[] withExif = jpeg(640, 480, true);
        ImageSanitizer.Meta meta = ImageSanitizer.inspect(withExif, "image/jpeg");

        assertTrue(meta.stripped(), "APP1 段必须被识别为已剥离");
        assertEquals(640, meta.width());
        assertEquals(480, meta.height());
        assertTrue(meta.bytes().length < withExif.length, "剥离后必须变小");
        // 前两字节仍是 SOI
        assertEquals((byte) 0xFF, meta.bytes()[0]);
        assertEquals((byte) 0xD8, meta.bytes()[1]);
        // 结尾的 EOI 保留（缺了它有些解码器会拒绝）
        assertEquals((byte) 0xFF, meta.bytes()[meta.bytes().length - 2]);
        assertEquals((byte) 0xD9, meta.bytes()[meta.bytes().length - 1]);
    }

    @Test
    @DisplayName("JPEG：没有 APP1 时原样返回且不标记剥离")
    void jpegWithoutExifIsUntouched() {
        byte[] plain = jpeg(320, 200, false);
        ImageSanitizer.Meta meta = ImageSanitizer.inspect(plain, "image/jpeg");

        assertFalse(meta.stripped());
        assertEquals(320, meta.width());
        assertEquals(200, meta.height());
        assertArrayEquals(plain, meta.bytes());
    }

    @Test
    @DisplayName("无法识别的字节不阻断上传：宽高 0、字节原样")
    void unknownBytesPassThrough() {
        byte[] junk = "this is definitely not an image".getBytes(StandardCharsets.UTF_8);
        ImageSanitizer.Meta meta = ImageSanitizer.inspect(junk, "application/octet-stream");

        assertEquals(0, meta.width());
        assertEquals(0, meta.height());
        assertArrayEquals(junk, meta.bytes());
        assertFalse(meta.stripped());
    }

    @Test
    @DisplayName("太短的字节直接放过（连 SOI 都读不到）")
    void tooShortIsSafe() {
        byte[] tiny = new byte[] {(byte) 0xFF, (byte) 0xD8};
        ImageSanitizer.Meta meta = ImageSanitizer.inspect(tiny, "image/jpeg");
        assertEquals(0, meta.width());
        assertArrayEquals(tiny, meta.bytes());
    }

    // ---------- PNG ----------

    @Test
    @DisplayName("PNG：从 IHDR 读宽高，字节原样（PNG 没有 APP1 那种 EXIF 位置）")
    void pngReadsIhdr() {
        byte[] png = png(1024, 768);
        ImageSanitizer.Meta meta = ImageSanitizer.inspect(png, "image/png");

        assertEquals(1024, meta.width());
        assertEquals(768, meta.height());
        assertArrayEquals(png, meta.bytes());
        assertFalse(meta.stripped());
    }

    // ---------- 对象键 ----------

    @Test
    @DisplayName("对象键形如 {tenantId}/{yyyy}/{MM}/{32位uuid}.{ext}，且不含原文文件名")
    void objectKeyShape() {
        String key = MediaService.newObjectKey(42L, "jpg");
        assertTrue(key.startsWith("42/"), "必须以租户开头：" + key);
        String[] parts = key.split("/");
        assertEquals(4, parts.length, "必须是四段：" + key);
        assertEquals(4, parts[1].length(), "年份四位数：" + key);
        assertEquals(2, parts[2].length(), "月份两位数：" + key);
        assertTrue(parts[3].endsWith(".jpg"));
        String uuid = parts[3].substring(0, parts[3].length() - 4);
        assertEquals(32, uuid.length(), "uuid 去横线后 32 位：" + key);
        assertFalse(key.contains(".."));
    }

    @Test
    @DisplayName("同一租户连续两次生成的键不同（否则并发上传互相覆盖）")
    void objectKeysAreUnique() {
        String a = MediaService.newObjectKey(1L, "png");
        String b = MediaService.newObjectKey(1L, "png");
        assertNotEquals(a, b);
    }

    @Test
    @DisplayName("ext 为空时用 bin 兜底")
    void objectKeyFallsBackToBin() {
        assertTrue(MediaService.newObjectKey(1L, null).endsWith(".bin"));
        assertTrue(MediaService.newObjectKey(1L, "  ").endsWith(".bin"));
    }

    // ---------- 语音状态 ----------

    @Test
    @DisplayName("语音状态四对四映射：PENDING↔QUEUED、GENERATING↔PROCESSING")
    void speechStatusMapping() {
        assertEquals("QUEUED", MediaMappings.apiSpeechStatus("PENDING"));
        assertEquals("PROCESSING", MediaMappings.apiSpeechStatus("GENERATING"));
        assertEquals("READY", MediaMappings.apiSpeechStatus("READY"));
        assertEquals("FAILED", MediaMappings.apiSpeechStatus("FAILED"));
    }

    @Test
    @DisplayName("语音状态：库里有值才映射；空状态按 FAILED 出口而不是「原样给 null」")
    void speechStatusPassthrough() {
        assertEquals("WHATEVER", MediaMappings.apiSpeechStatus("WHATEVER"));
        // null 刻意不出 null：契约 {@code SpeechDto.status} 是必填枚举，
        // 给 null 会让客户端在 switch 里落进 default 分支显示空白，
        // 而这个状态唯一可能出现的场景就是数据缺列，展示成「失败」让用户能重试。
        assertEquals("FAILED", MediaMappings.apiSpeechStatus(null));
    }

    @Test
    @DisplayName("库 VIDEO 映射成契约 FILE（契约只有三值）")
    void videoMapsToFile() {
        assertEquals("IMAGE", MediaMappings.apiMediaType("IMAGE"));
        assertEquals("AUDIO", MediaMappings.apiMediaType("AUDIO"));
        assertEquals("FILE", MediaMappings.apiMediaType("VIDEO"));
        assertEquals("FILE", MediaMappings.apiMediaType("FILE"));
    }

    @Test
    @DisplayName("分析状态：SUCCEEDED→SUCCESS，排队中按 FAILED 出口（契约只有两值）")
    void analysisStatus() {
        assertEquals("SUCCESS", MediaMappings.apiAnalysisStatus("SUCCEEDED"));
        assertEquals("FAILED", MediaMappings.apiAnalysisStatus("PENDING"));
        assertEquals("FAILED", MediaMappings.apiAnalysisStatus("RUNNING"));
    }

    @Test
    @DisplayName("预签名 URL 落日志前必须剥掉查询串（签名本身就是凭证）")
    void stripSignature() {
        String signed = "http://127.0.0.1:9000/diewei/1/2026/12/ab.jpg?X-Amz-Signature=deadbeef&X-Amz-Expires=600";
        String stripped = MediaMappings.stripSignature(signed);
        assertFalse(stripped.contains("deadbeef"));
        assertTrue(stripped.endsWith("?..."));
        assertEquals(null, MediaMappings.stripSignature(null));
        assertEquals("http://x/y", MediaMappings.stripSignature("http://x/y"));
    }

    private static void assertNotEquals(String a, String b) {
        assertFalse(a.equals(b), "两次生成的键不应相同：" + a);
    }

    // ---------- 构造测试字节 ----------

    /** 生成一个最小但结构合法的 JPEG：SOI + [APP1] + SOF0 + SOS + 数据 + EOI。 */
    private static byte[] jpeg(int width, int height, boolean withExif) {
        List<byte[]> segments = new ArrayList<>();
        segments.add(new byte[] {(byte) 0xFF, (byte) 0xD8});

        if (withExif) {
            byte[] payload = "Exif\0\0GPS42.0N".getBytes(StandardCharsets.US_ASCII);
            segments.add(new byte[] {(byte) 0xFF, (byte) 0xE1,
                    (byte) ((payload.length + 2) >> 8), (byte) (payload.length + 2)});
            segments.add(payload);
        }

        // SOF0: FF C0 len(2)=11 prec(1) h(2) w(2) ncomp(1)=1 + 3 bytes per comp
        segments.add(new byte[] {(byte) 0xFF, (byte) 0xC0, 0x00, 0x0B, 0x08,
                (byte) ((height >> 8) & 0xFF), (byte) (height & 0xFF),
                (byte) ((width >> 8) & 0xFF), (byte) (width & 0xFF),
                0x01, 0x01, 0x11, 0x00});

        // SOS: FF DA len(2)=8 ncomp(1)=1 + 2 bytes + 3 tail
        segments.add(new byte[] {(byte) 0xFF, (byte) 0xDA, 0x00, 0x08, 0x01, 0x01, 0x00, 0x00, 0x3F, 0x00});
        segments.add(new byte[] {0x12, 0x34, 0x56, 0x78});
        segments.add(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return concat(segments);
    }

    /** PNG：8 字节签名 + IHDR(13 字节数据)。 */
    private static byte[] png(int width, int height) {
        byte[] signature = new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        byte[] ihdr = new byte[25];
        // 长度 13
        ihdr[0] = 0; ihdr[1] = 0; ihdr[2] = 0; ihdr[3] = 13;
        ihdr[4] = 'I'; ihdr[5] = 'H'; ihdr[6] = 'D'; ihdr[7] = 'R';
        ihdr[8] = (byte) ((width >> 24) & 0xFF);
        ihdr[9] = (byte) ((width >> 16) & 0xFF);
        ihdr[10] = (byte) ((width >> 8) & 0xFF);
        ihdr[11] = (byte) (width & 0xFF);
        ihdr[12] = (byte) ((height >> 24) & 0xFF);
        ihdr[13] = (byte) ((height >> 16) & 0xFF);
        ihdr[14] = (byte) ((height >> 8) & 0xFF);
        ihdr[15] = (byte) (height & 0xFF);
        ihdr[16] = 8;  // bit depth
        ihdr[17] = 6;  // color type
        ihdr[18] = 0; ihdr[19] = 0; ihdr[20] = 0;  // compression/filter/interlace
        // CRC 占位（本解析器不校验）
        ihdr[21] = 0; ihdr[22] = 0; ihdr[23] = 0; ihdr[24] = 0;
        return concat(List.of(signature, ihdr));
    }

    private static byte[] concat(List<byte[]> parts) {
        int total = 0;
        for (byte[] p : parts) {
            total += p.length;
        }
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, offset, p.length);
            offset += p.length;
        }
        return out;
    }
}
