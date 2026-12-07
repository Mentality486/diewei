package com.diewei.application.billing;

import com.diewei.common.util.Sha256;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 主体假名化哈希（{@code subject_hash}）。
 *
 * <p><b>为什么要加盐</b>：{@code subject_hash = sha256(user_id)} 在没有盐的情况下是
 * <b>可逆的</b>——用户 id 是从 1 开始的小整数，一个脚本几秒钟就能把 137 个用户全部反查出来。
 * 「假名化」如果谁都能反查，就只是把明文换了个写法，审计与合规上都不成立。
 *
 * <p><b>为什么盐不硬编码、也没有默认值</b>（AGENTS §5 第 6 条）：盐一旦进仓库，
 * 假名化对所有部署就都失效了。配置项是 {@code diewei.crypto.subject-salt}，
 * 生产环境由部署方注入。
 *
 * <p><b>没配盐时返回 {@code null}，而不是退回「不加盐的哈希」</b>：两者在库里长得一样
 * （都是一个 64 位十六进制串），事后无法区分「这是加了盐的还是裸的」，而裸的那批已经泄露了。
 * 宁可字段留空——{@code data_deletion_request.subject_hash} 本来就可空，
 * 留空是诚实的「没能力做」，退回裸哈希是假装做了。
 */
@Component
public class SubjectHasher {

    private static final Logger log = LoggerFactory.getLogger(SubjectHasher.class);

    private final String salt;

    public SubjectHasher(@Value("${diewei.crypto.subject-salt:}") String salt) {
        this.salt = salt == null ? "" : salt.trim();
        if (this.salt.isEmpty()) {
            log.warn("diewei.crypto.subject-salt 未配置：注销申请的 subject_hash 将写 null。"
                    + "不写入无盐哈希，因为那样 137 个用户几秒就能反查（见 SubjectHasher 类注释）。"
                    + "生产环境应注入该配置。");
        }
    }

    /**
     * 计算假名化哈希。
     *
     * @return 64 位小写十六进制；盐未配置时返回 {@code null}
     */
    public String hash(Long tenantId, Long userId) {
        if (salt.isEmpty() || tenantId == null || userId == null) {
            return null;
        }
        // 带上 tenantId：不同租户的 user_id 会重复（各自从 1 开始），
        // 只用 user_id 做输入会让两个租户的同号用户撞成同一个假名。
        return Sha256.hex(salt + ':' + tenantId + ':' + userId);
    }

    /** 是否具备假名化能力（用于日志与健康检查，不参与业务判定）。 */
    public boolean isConfigured() {
        return !salt.isEmpty();
    }
}
