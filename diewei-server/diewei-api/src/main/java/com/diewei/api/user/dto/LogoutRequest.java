package com.diewei.api.user.dto;

/**
 * 退出登录请求（契约 {@code LogoutRequest}，{@code tools/api/api_schemas.py:304}）。
 *
 * <p>两个字段都可选：
 * <ul>
 *   <li>都不传 → 只吊销当前请求所用的会话（由 access token 的 {@code sid} 定位）；</li>
 *   <li>{@code refreshToken} → 吊销该票对应的会话；</li>
 *   <li>{@code allDevices=true} → 吊销全部会话。</li>
 * </ul>
 * 契约里该接口声明幂等：重复登出必须同样返回成功。
 */
public record LogoutRequest(
        String refreshToken,
        Boolean allDevices) {

    /** {@code allDevices} 缺省视为 false（不传 ≠ 传 null 想全踢）。 */
    public boolean allDevicesFlag() {
        return Boolean.TRUE.equals(allDevices);
    }
}
