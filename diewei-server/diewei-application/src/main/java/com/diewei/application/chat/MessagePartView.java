package com.diewei.application.chat;

/**
 * 消息分段视图。
 *
 * <p><b>{@code partType} 的出口值只可能是库里的词表</b>（{@code TEXT/IMAGE/AUDIO/FILE/CODE}）。
 * 契约里写的是 {@code CITATION}，而库里没有这个值（见 D-086）。本批不产出
 * {@code CITATION}，所以两边在这批数据上是一致的；将来真要做引用来源，
 * 要么改库（新增迁移），要么在出口做映射——不能「库里存 CODE、接口声明 CITATION」
 * 这种名不副实的状态。
 */
public record MessagePartView(
        int partIndex,
        String partType,
        String text,
        Long mediaId,
        String mediaUrl,
        java.util.Map<String, Object> metadata) {
}
