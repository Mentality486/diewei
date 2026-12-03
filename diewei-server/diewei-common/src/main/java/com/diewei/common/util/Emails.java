package com.diewei.common.util;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 邮箱规范化与校验。
 *
 * <p>{@code app_user.email_normalized} 上有唯一索引 {@code ux_app_user_email}，
 * 所以「同一个邮箱」的判定必须与写入时<b>逐字节一致</b>。规范化的规则写在这里一处，
 * 禁止各调用点自己 {@code toLowerCase()}——那样会出现「注册用 A@B.com、登录用 a@b.com，
 * 查不到人」的经典问题。
 *
 * <p><b>只做小写化 + 去首尾空白，不做更激进的归一</b>：
 * 去掉 Gmail 的 {@code +tag}、把 {@code googlemail.com} 当 {@code gmail.com}——
 * 这些是特定服务商的行为，套到所有域名上会把不同的真实地址误判为同一个。
 */
public final class Emails {

    /**
     * 宽松格式校验。
     *
     * <p>刻意<b>不</b>用 RFC 5322 的完整正则：那条正则长到没人能维护，
     * 而且真正判定邮箱有效性的唯一证据是「能不能收到信」。
     * 这里只挡明显不对的输入（无 @、无域名点号、含空格）。
     */
    private static final Pattern SHAPE =
            Pattern.compile("^[^@\\s]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+$");

    /** 数据库列 {@code email VARCHAR(255)}。 */
    private static final int MAX_LENGTH = 255;

    private Emails() {
    }

    /**
     * 规范化：去首尾空白 + 转小写。
     *
     * @param raw 原始输入，可为 {@code null}
     * @return 规范化结果；{@code null} 输入返回 {@code null}
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        return raw.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * 是否为可接受的邮箱。
     *
     * @param raw 原始输入
     * @return 格式与长度都通过则为 {@code true}
     */
    public static boolean isAcceptable(String raw) {
        String normalized = normalize(raw);
        if (normalized == null || normalized.length() > MAX_LENGTH) {
            return false;
        }
        return SHAPE.matcher(normalized).matches();
    }

    /**
     * 展示用脱敏：{@code zhangsan@example.com} → {@code z*******@example.com}。
     *
     * <p>后台列表默认脱敏展示（契约 UserBrief 的 email 说明即为
     * 「已按权限脱敏时为 a***@b.com」）。保留域名：运维需要靠域名判断
     * 「是不是同一家客户」，而本地部分才是个人信息。
     *
     * @param raw 邮箱
     * @return 脱敏结果；无法解析时返回原值
     */
    public static String mask(String raw) {
        if (raw == null) {
            return null;
        }
        int at = raw.lastIndexOf('@');
        if (at <= 0) {
            return raw;
        }
        String local = raw.substring(0, at);
        String domain = raw.substring(at);
        if (local.length() == 1) {
            return local + "***" + domain;
        }
        return local.substring(0, 1) + "***" + domain;
    }
}
