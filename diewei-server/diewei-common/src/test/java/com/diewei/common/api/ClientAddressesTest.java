package com.diewei.common.api;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 客户端来源解析与请求级上下文的断言。
 *
 * <p>这些用例守的是三条**真实会造成事故**的性质：
 * <ul>
 *   <li>默认不认 {@code X-Forwarded-For}（认了等于把 IP 维度限流交给攻击者）</li>
 *   <li>User-Agent 按字符截断到列宽（按字节切会劈开多字节字符，写库直接报编码错误）</li>
 *   <li>{@code clear()} 之后拿不到任何值（线程复用会把上一位访客的 IP 串给下一位）</li>
 * </ul>
 */
class ClientAddressesTest {

    @AfterEach
    void tearDown() {
        ClientInfoHolder.clear();
    }

    @Test
    @DisplayName("默认只信 remoteAddr，忽略可伪造的转发头")
    void ignoresForwardedHeadersByDefault() {
        assertThat(ClientAddresses.resolve("203.0.113.7", "1.2.3.4, 5.6.7.8", "9.9.9.9", false))
                .isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("显式信任后取 X-Forwarded-For 最左段（原始客户端）")
    void takesLeftmostHopWhenTrusted() {
        assertThat(ClientAddresses.resolve("10.0.0.1", "1.2.3.4, 5.6.7.8", null, true))
                .isEqualTo("1.2.3.4");
    }

    @Test
    @DisplayName("信任但转发头缺失时回落到 X-Real-IP，再回落到 remoteAddr")
    void fallsBackWhenTrustedButHeadersMissing() {
        assertThat(ClientAddresses.resolve("10.0.0.1", null, "9.9.9.9", true)).isEqualTo("9.9.9.9");
        assertThat(ClientAddresses.resolve("10.0.0.1", "  ", "  ", true)).isEqualTo("10.0.0.1");
    }

    @Test
    @DisplayName("三个来源都空时返回 unknown 占位")
    void returnsUnknownWhenNothingKnown() {
        assertThat(ClientAddresses.resolve(null, null, null, true))
                .isEqualTo(ClientAddresses.UNKNOWN);
        assertThat(ClientAddresses.resolve("", "", "", false))
                .isEqualTo(ClientAddresses.UNKNOWN);
    }

    @Test
    @DisplayName("User-Agent 超长按字符截断到列宽")
    void truncatesUserAgentAtColumnWidth() {
        String longUa = "M".repeat(ClientAddresses.USER_AGENT_MAX + 100);
        String truncated = ClientAddresses.truncateUserAgent(longUa);

        assertThat(truncated).hasSize(ClientAddresses.USER_AGENT_MAX);
        assertThat(ClientAddresses.truncateUserAgent("curl/8.5.0")).isEqualTo("curl/8.5.0");
    }

    @Test
    @DisplayName("多字节 User-Agent 截断后仍是合法字符串，不劈开字符")
    void truncationKeepsCharactersIntact() {
        String cjk = "客户端".repeat(300);
        String truncated = ClientAddresses.truncateUserAgent(cjk);

        assertThat(truncated).hasSize(ClientAddresses.USER_AGENT_MAX);
        assertThat(truncated.codePoints().count()).isEqualTo(ClientAddresses.USER_AGENT_MAX);
    }

    @Test
    @DisplayName("空 User-Agent 归一为 null，不写空串进库")
    void blankUserAgentBecomesNull() {
        assertThat(ClientAddresses.truncateUserAgent(null)).isNull();
        assertThat(ClientAddresses.truncateUserAgent("   ")).isNull();
    }

    @Test
    @DisplayName("上下文读写：set 之后可读，clear 之后必须读不到")
    void holderIsClearedBetweenRequests() {
        ClientInfoHolder.set("203.0.113.7", "Mozilla/5.0");
        assertThat(ClientInfoHolder.ip()).isEqualTo("203.0.113.7");
        assertThat(ClientInfoHolder.userAgent()).isEqualTo("Mozilla/5.0");

        ClientInfoHolder.clear();

        assertThat(ClientInfoHolder.ip())
                .as("线程复用会把上一位访客的 IP 串给下一位，这是最坏的一种串号")
                .isNull();
        assertThat(ClientInfoHolder.userAgent()).isNull();
    }

    @Test
    @DisplayName("空白 IP 归一为 null（INET 列不接受空串）")
    void blankIpBecomesNull() {
        ClientInfoHolder.set("   ", null);
        assertThat(ClientInfoHolder.ip()).isNull();
    }
}
