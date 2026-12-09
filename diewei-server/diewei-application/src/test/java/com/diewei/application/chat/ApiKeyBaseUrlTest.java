package com.diewei.application.chat;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ApiKeyService#normalizeBaseUrl(String)} 的边界（D-168）。
 *
 * <p>这个方法是「自定义服务地址」唯一的入口：它一旦放过一个非法地址，
 * 后面每一次对话都会打到那里并报一个看不懂的上游错误。所以逐条钉住。
 */
class ApiKeyBaseUrlTest {

    @Test
    void blankMeansPlatformKey() {
        assertThat(ApiKeyService.normalizeBaseUrl(null)).isNull();
        assertThat(ApiKeyService.normalizeBaseUrl("")).isNull();
        assertThat(ApiKeyService.normalizeBaseUrl("   ")).isNull();
    }

    @Test
    void stripsTrailingSlashes() {
        assertThat(ApiKeyService.normalizeBaseUrl(" https://api.example.com/v1/ "))
                .isEqualTo("https://api.example.com/v1");
        assertThat(ApiKeyService.normalizeBaseUrl("http://127.0.0.1:8080/v1///"))
                .isEqualTo("http://127.0.0.1:8080/v1");
    }

    @Test
    void keepsPathAndPort() {
        assertThat(ApiKeyService.normalizeBaseUrl("http://127.0.0.1:19001/v1"))
                .isEqualTo("http://127.0.0.1:19001/v1");
    }

    @Test
    void rejectsNonHttpScheme() {
        assertThatThrownBy(() -> ApiKeyService.normalizeBaseUrl("api.example.com/v1"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode())
                .isEqualTo(ErrorCode.INVALID_PARAM);
        assertThatThrownBy(() -> ApiKeyService.normalizeBaseUrl("ftp://x/y"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void rejectsTooLong() {
        String longUrl = "https://example.com/" + "a".repeat(600);
        assertThatThrownBy(() -> ApiKeyService.normalizeBaseUrl(longUrl))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode())
                .isEqualTo(ErrorCode.INVALID_PARAM);
    }
}
