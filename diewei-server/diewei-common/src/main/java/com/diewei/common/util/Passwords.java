package com.diewei.common.util;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 密码强度校验。
 *
 * <p>契约对两处密码的要求<b>不同</b>，这里必须分开实现：
 * <ul>
 *   <li>端用户（注册/改密/重置）：≥10 位且同时含字母与数字
 *       （{@code api_schemas.py:253} {@code RegisterRequest.password}）；</li>
 *   <li>管理员：≥12 位且含大小写/数字/符号三类
 *       （{@code API_SPEC.md:2223} {@code PUT /admin/me/password} 的错误码说明）。</li>
 * </ul>
 *
 * <p>把两者做成一个"更严格"的共用规则是常见的错误：会让端用户遇到
 * 契约里没写的符号要求，而客户端按契约做的前端校验与后端对不上。
 *
 * <p><b>不在此处做「是否在常见弱密码字典」判断</b>：那份字典要单独维护与定期更新，
 * 塞进代码里很快就会过期。V1 只挡长度与字符类别，字典校验登记为后续项。
 */
public final class Passwords {

    /** 端用户密码最小长度。 */
    public static final int USER_MIN_LENGTH = 10;

    /** 端用户密码最大长度（上限防 DoS：Argon2 对超长输入的单次哈希成本线性增长）。 */
    public static final int USER_MAX_LENGTH = 128;

    /** 管理员密码最小长度。 */
    public static final int ADMIN_MIN_LENGTH = 12;

    private Passwords() {
    }

    /**
     * 端用户密码校验：≥10 位且同时含字母与数字。
     *
     * @param raw 明文密码
     * @throws BizException {@link ErrorCode#PASSWORD_TOO_WEAK}，detail 写明缺什么
     */
    public static void checkUserPassword(String raw) {
        String detail = describeUserPasswordProblem(raw);
        if (detail != null) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, detail);
        }
    }

    /**
     * 管理员密码校验：≥12 位且含大写、小写、数字、符号四类中的至少三类。
     *
     * <p>「三类」而非「四类全要」：强制符号会催生 {@code Password1!} 这类
     * 可预测的变形，而三类已能把搜索空间抬高到足够。
     *
     * @param raw 明文密码
     * @throws BizException {@link ErrorCode#PASSWORD_TOO_WEAK}
     */
    public static void checkAdminPassword(String raw) {
        List<String> problems = new ArrayList<>();
        if (raw == null || raw.length() < ADMIN_MIN_LENGTH) {
            problems.add("至少 " + ADMIN_MIN_LENGTH + " 位");
        }
        if (raw != null) {
            int classes = 0;
            if (raw.chars().anyMatch(Character::isUpperCase)) {
                classes++;
            }
            if (raw.chars().anyMatch(Character::isLowerCase)) {
                classes++;
            }
            if (raw.chars().anyMatch(Character::isDigit)) {
                classes++;
            }
            if (raw.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) {
                classes++;
            }
            if (classes < 3) {
                problems.add("需包含大写字母、小写字母、数字、符号中的至少三类");
            }
        }
        if (!problems.isEmpty()) {
            throw new BizException(ErrorCode.PASSWORD_TOO_WEAK, "密码强度不足：" + String.join("；", problems));
        }
    }

    /**
     * 检查端用户密码，返回问题描述而不抛异常（供测试与前端提示复用）。
     *
     * @param raw 明文密码
     * @return 问题描述；合规时返回 {@code null}
     */
    public static String describeUserPasswordProblem(String raw) {
        if (raw == null || raw.length() < USER_MIN_LENGTH) {
            return "密码至少 " + USER_MIN_LENGTH + " 位";
        }
        if (raw.length() > USER_MAX_LENGTH) {
            return "密码不能超过 " + USER_MAX_LENGTH + " 位";
        }
        boolean hasLetter = raw.chars().anyMatch(Character::isLetter);
        boolean hasDigit = raw.chars().anyMatch(Character::isDigit);
        if (!hasLetter || !hasDigit) {
            return "密码需同时包含字母与数字";
        }
        return null;
    }
}
