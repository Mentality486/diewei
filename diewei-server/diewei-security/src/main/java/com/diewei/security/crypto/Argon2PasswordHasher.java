package com.diewei.security.crypto;

import com.diewei.common.port.PasswordHasher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * {@link PasswordHasher} 的 Argon2id 实现。
 *
 * <p><b>为什么是薄壳</b>：算法参数由 {@code SecurityConfig#passwordEncoder} 集中决定，
 * 本类不重复一份参数。若这里另起一套 {@code Argon2PasswordEncoder}，两侧参数一旦不同，
 * 表现是「注册成功但登录永远失败」——排查时最难想到的一类问题。
 *
 * <p>因此本类<b>只做转调</b>与一处语义收紧：{@link #matches} 在哈希为空时直接返回
 * {@code false}，不让 {@link PasswordEncoder#matches} 收到 null 后抛
 * {@code IllegalArgumentException}。手工改库留下的空哈希应当是「登录失败」，不是 500
 * （见 {@link PasswordHasher#matches} 的约定）。
 */
@Component
public class Argon2PasswordHasher implements PasswordHasher {

    private final PasswordEncoder encoder;

    public Argon2PasswordHasher(PasswordEncoder encoder) {
        this.encoder = encoder;
    }

    @Override
    public String encode(String rawPassword) {
        return encoder.encode(rawPassword);
    }

    @Override
    public boolean matches(String rawPassword, String encoded) {
        if (rawPassword == null || encoded == null || encoded.isBlank()) {
            return false;
        }
        return encoder.matches(rawPassword, encoded);
    }
}
