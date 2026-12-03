package com.diewei.common.port;

/**
 * 密码哈希端口。
 *
 * <p><b>为什么需要这个端口而不是直接注入 {@code PasswordEncoder}</b>：
 * 算法实现（Argon2id）落在 {@code diewei-security}，而用例编排在
 * {@code diewei-application}。若 application 直接依赖 security，安全模块的
 * 任何变动（换算法参数、加 pepper）都会牵动业务编排层；反过来把
 * {@code PasswordEncoder} 声明成 application 的依赖，等于让编排层认识
 * Spring Security 的类型。端口放在 common，方向变成
 * {@code application → common ← security 实现}，与 {@link TokenIssuer}、
 * {@link MailSender} 保持一致。
 *
 * <p><b>接口只暴露两个动作</b>：哈希与比对。不暴露「算法名」「耗时参数」，
 * 因为调用方无从选择——参数错了是安全事故，不该由业务代码决定。
 */
public interface PasswordHasher {

    /**
     * 计算密码哈希（含随机盐，每次结果不同）。
     *
     * @param rawPassword 明文密码，调用方须已做长度与强度校验
     * @return 可直接落库的自描述哈希串
     */
    String encode(String rawPassword);

    /**
     * 比对明文与已存哈希。
     *
     * <p>实现必须使用<b>常量时间比较</b>，避免通过响应时间侧信道逐字节猜哈希。
     * 传入 {@code null} 或格式无法识别的哈希时返回 {@code false} 而非抛异常：
     * 账号迁移或手工改库会留下无法解析的历史哈希，那应当是「登录失败」而不是 500。
     *
     * @param rawPassword 用户输入的明文
     * @param encoded     库里的哈希
     * @return 匹配则为 {@code true}
     */
    boolean matches(String rawPassword, String encoded);
}
