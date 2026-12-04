package com.diewei.application.agent;

import java.util.List;

/**
 * 改人格的入参（来自 {@code PersonaUpdateRequest}，api_schemas.py:470）。
 *
 * <p><b>{@code versionNo} 是乐观锁而不是「必填字段」</b>：契约标它可选。
 * 传了就必须与库里当前版本一致，不一致返回 1204；不传则「无条件覆盖」——
 * 这是契约允许的用法（管理端脚本、导入场景），但客户端正常编辑流程应该传。
 *
 * <p>字段全为 null 表示「不改这一项」，不是「清空」。这与 {@code PatchField}
 * 的三态语义不同：人格是整体替换式更新（PUT），契约没有要求区分「不传」与
 * 「显式置空」，所以 null 一律按「保持原值」处理更安全——把用户的身份设定
 * 意外清空，比「改不掉」严重得多。
 */
public record PersonaUpdateCommand(
        Integer versionNo,
        String identityText,
        List<String> personalityTraits,
        String backgroundStory,
        String speakingStyle,
        List<String> behaviorRules,
        String greetingText) {
}
