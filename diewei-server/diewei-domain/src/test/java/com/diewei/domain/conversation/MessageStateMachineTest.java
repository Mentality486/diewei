package com.diewei.domain.conversation;

import com.diewei.common.api.BizException;
import com.diewei.common.enums.MessageStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * 消息状态机：只允许单向推进，FAILED 是终点。
 *
 * <p>这条规则一旦放宽，最坏的结果是「已完成的消息被改回 STREAMING」，
 * 前端会把它重画一遍；或「已失败的消息被标成完成」，用户看到一条空回复。
 */
@DisplayName("MessageStateMachine")
class MessageStateMachineTest {

    @Test
    @DisplayName("正向推进合法")
    void forwardTransitions() {
        assertThat(MessageStateMachine.canTransit(MessageStatus.PENDING, MessageStatus.STREAMING)).isTrue();
        assertThat(MessageStateMachine.canTransit(MessageStatus.STREAMING, MessageStatus.COMPLETED)).isTrue();
        assertThat(MessageStateMachine.canTransit(MessageStatus.STREAMING, MessageStatus.FAILED)).isTrue();
        assertThat(MessageStateMachine.canTransit(MessageStatus.PENDING, MessageStatus.FAILED)).isTrue();
        assertThat(MessageStateMachine.canTransit(MessageStatus.STREAMING, MessageStatus.CANCELLED)).isTrue();
    }

    @Test
    @DisplayName("自身相等合法（幂等重放）")
    void sameStatusIsIdempotent() {
        for (MessageStatus s : MessageStatus.values()) {
            assertThat(MessageStateMachine.canTransit(s, s)).isTrue();
        }
    }

    @Test
    @DisplayName("FAILED 没有出边（重试要建新记录）")
    void failedIsTerminal() {
        for (MessageStatus to : MessageStatus.values()) {
            if (to == MessageStatus.FAILED) {
                continue;
            }
            assertThat(MessageStateMachine.canTransit(MessageStatus.FAILED, to)).isFalse();
        }
    }

    @Test
    @DisplayName("COMPLETED 不能再变回 STREAMING")
    void completedIsTerminal() {
        assertThat(MessageStateMachine.canTransit(MessageStatus.COMPLETED, MessageStatus.STREAMING)).isFalse();
        assertThat(MessageStateMachine.canTransit(MessageStatus.COMPLETED, MessageStatus.PENDING)).isFalse();
    }

    @Test
    @DisplayName("assertTransit 非法时抛 1006")
    void assertTransitThrowsConflict() {
        assertThatCode(() -> MessageStateMachine.assertTransit(MessageStatus.PENDING, MessageStatus.STREAMING))
                .doesNotThrowAnyException();
        BizException e = catchThrowableOfType(
                () -> MessageStateMachine.assertTransit(MessageStatus.COMPLETED, MessageStatus.STREAMING),
                BizException.class);
        assertThat(e).isNotNull();
        assertThat(e.errorCode().code()).isEqualTo("1006");
    }

    @Test
    @DisplayName("isTerminal 只对 COMPLETED/FAILED/CANCELLED 为真")
    void isTerminal() {
        assertThat(MessageStatus.PENDING.isTerminal()).isFalse();
        assertThat(MessageStatus.STREAMING.isTerminal()).isFalse();
        assertThat(MessageStatus.COMPLETED.isTerminal()).isTrue();
        assertThat(MessageStatus.FAILED.isTerminal()).isTrue();
        assertThat(MessageStatus.CANCELLED.isTerminal()).isTrue();
    }
}
