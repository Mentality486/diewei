package com.diewei.application.mail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SmtpMailProperties#deliverable()} 的真值表（R-OPS-02）。
 *
 * <p>这个判定决定了「新建管理员会不会被 2014 拒绝」，判错的方向很危险：
 * 把「不可投递」误判成「可投递」，就会重新制造「账号建好、口令发不出去」的死账号；
 * 反之则会在真实 SMTP 已经配好的情况下拦住运营。故把每个输入组合都钉住。
 */
class SmtpMailPropertiesTest {

    private static SmtpMailProperties props(boolean enabled, String host, String from) {
        return new SmtpMailProperties(enabled, host, 587, null, null, from,
                "迭未 DIWEI", true, false, 5000, 5000);
    }

    @Test
    @DisplayName("enabled + host + from 三者齐备才可投递")
    void deliverableOnlyWhenAllRequiredPresent() {
        assertThat(props(true, "smtp.example.com", "no-reply@diewei.local").deliverable()).isTrue();
    }

    @Test
    @DisplayName("enabled=false 一律不可投递（即便 host/from 都填了）")
    void disabledIsNeverDeliverable() {
        assertThat(props(false, "smtp.example.com", "no-reply@diewei.local").deliverable()).isFalse();
    }

    @Test
    @DisplayName("缺 host 或 host 为空白都不可投递")
    void missingHostIsNotDeliverable() {
        assertThat(props(true, null, "no-reply@diewei.local").deliverable()).isFalse();
        assertThat(props(true, "  ", "no-reply@diewei.local").deliverable()).isFalse();
    }

    @Test
    @DisplayName("缺 from 或 from 为空白都不可投递")
    void missingFromIsNotDeliverable() {
        assertThat(props(true, "smtp.example.com", null).deliverable()).isFalse();
        assertThat(props(true, "smtp.example.com", "").deliverable()).isFalse();
    }

    @Test
    @DisplayName("免认证 relay：只有 host/from、无用户名也可投递")
    void noAuthRelayStillDeliverable() {
        SmtpMailProperties p = new SmtpMailProperties(true, "relay.local", 25, null, null,
                "ops@diewei.local", "迭未", false, false, 5000, 5000);
        assertThat(p.deliverable()).isTrue();
    }
}
