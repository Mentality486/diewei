package com.diewei.domain.conversation;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.MessageStatus;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 消息状态机。把「哪些迁移合法」收敛成一处，避免各处零散 if 判断导致状态倒退。
 *
 * <p>规则来自 MODULE_DESIGN §3.2.1：
 * <pre>
 * PENDING    -> STREAMING / COMPLETED / FAILED / CANCELLED
 * STREAMING  -> COMPLETED / FAILED / CANCELLED
 * COMPLETED  -> （无）
 * FAILED     -> （无，重试创建新记录不复用）
 * CANCELLED  -> （无）
 * </pre>
 *
 * <p><b>为什么 FAILED 不能回到 STREAMING</b>：重试会产生新的 assistant 消息记录（新 seq），
 * 复用旧记录会让「用户看到的两条回答」共享一个 id，历史与额度都对不上。
 */
public final class MessageStateMachine {

    private static final Map<MessageStatus, Set<MessageStatus>> ALLOWED = new EnumMap<>(MessageStatus.class);

    static {
        ALLOWED.put(MessageStatus.PENDING,
                EnumSet.of(MessageStatus.STREAMING, MessageStatus.COMPLETED,
                        MessageStatus.FAILED, MessageStatus.CANCELLED));
        ALLOWED.put(MessageStatus.STREAMING,
                EnumSet.of(MessageStatus.COMPLETED, MessageStatus.FAILED, MessageStatus.CANCELLED));
        ALLOWED.put(MessageStatus.COMPLETED, EnumSet.noneOf(MessageStatus.class));
        ALLOWED.put(MessageStatus.FAILED, EnumSet.noneOf(MessageStatus.class));
        ALLOWED.put(MessageStatus.CANCELLED, EnumSet.noneOf(MessageStatus.class));
    }

    private MessageStateMachine() {
    }

    /** 判断迁移是否合法。 */
    public static boolean canTransit(MessageStatus from, MessageStatus to) {
        if (from == null || to == null) {
            return false;
        }
        if (from == to) {
            // 幂等重放：同一状态重复写入不算非法（流式结束可能重复回调）
            return true;
        }
        return ALLOWED.getOrDefault(from, EnumSet.noneOf(MessageStatus.class)).contains(to);
    }

    /**
     * 断言迁移合法，非法抛 {@link ErrorCode#CONFLICT}。
     *
     * @param from 当前状态
     * @param to   目标状态
     * @throws BizException 非法迁移
     */
    public static void assertTransit(MessageStatus from, MessageStatus to) {
        if (!canTransit(from, to)) {
            throw new BizException(ErrorCode.CONFLICT,
                    "消息状态不允许从 " + from + " 迁移到 " + to);
        }
    }
}
