package com.diewei.api.agent.dto;

import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 改人格请求（契约 {@code PersonaUpdateRequest}，api_schemas.py:470）。
 *
 * <p>{@code versionNo} 是可选的乐观锁：传了就必须与当前版本一致（否则 1204），
 * 不传表示无条件覆盖。
 *
 * <p>长度上限与 {@code PersonaService} 里的常量必须一致——这里拦的是「请求体本身
 * 就不合法」，应用层拦的是「合并后不合法」。两处都写是刻意的：DTO 校验的报错
 * 更精确（能指出是哪个字段超长），应用层的校验能覆盖内部调用与回滚路径。
 */
public record PersonaUpdateRequest(
        Integer versionNo,

        @Size(max = 2000, message = "身份设定不能超过 2000 个字符")
        String identityText,

        @Size(max = 8, message = "人格特质最多 8 项")
        List<@Size(max = 32, message = "单项特质不能超过 32 个字符") String> personalityTraits,

        @Size(max = 4000, message = "背景故事不能超过 4000 个字符")
        String backgroundStory,

        @Size(max = 1000, message = "说话风格不能超过 1000 个字符")
        String speakingStyle,

        @Size(max = 20, message = "行为规则最多 20 条")
        List<@Size(max = 200, message = "单条规则不能超过 200 个字符") String> behaviorRules,

        @Size(max = 500, message = "开场白不能超过 500 个字符")
        String greetingText) {
}
