package com.diewei.common.enums;

/**
 * 媒体资产类型。取值与 {@code media_asset.media_type} 的 {@code ck_media_type} 严格一致。
 */
public enum MediaType {

    /** 图片（用户上传或模型生成）。 */
    IMAGE,

    /** 音频（用户录音或 TTS 输出）。 */
    AUDIO,

    /** 视频。 */
    VIDEO,

    /** 普通文件（文档等，走知识库解析）。 */
    FILE
}
