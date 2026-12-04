package com.diewei.api.memory.dto;

import com.diewei.common.api.PatchField;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * 编辑记忆（契约 {@code MemoryUpdateRequest}）。
 *
 * <p>契约里五个字段全部可选，语义是「只改传了的」。{@code memoryContent} /
 * {@code layerType} / {@code isSensitive} 用可空类型即可表达（它们的「清空」没有意义：
 * 正文不能为空、层级有默认值、布尔没有第三态）。
 *
 * <p>{@code memoryKey} 例外，它必须区分三种情形：<b>不传</b>=保留原来的槽位、
 * <b>传 null</b>=清空槽位（这条记忆不再占槽）、<b>传值</b>=改槽位。
 * 用 {@link PatchField} 承载（D-059），并且<b>不能加 {@code @Size}</b>——
 * {@code PatchField} 不是 {@code CharSequence}，Bean Validation 会抛
 * {@code UnexpectedTypeException}，长度改由服务层校验。
 *
 * <p>{@code versionNo} 是可选的乐观锁：传了就必须与库里一致，否则 1006。
 */
public record MemoryUpdateRequest(
        @Size(max = 1000, message = "memoryContent 最多 1000 字")
        String memoryContent,

        PatchField<String> memoryKey,

        String layerType,

        Boolean isSensitive,

        @Min(value = 1, message = "versionNo 必须为正数")
        @Max(value = Integer.MAX_VALUE, message = "versionNo 超出范围")
        Integer versionNo) {
}
