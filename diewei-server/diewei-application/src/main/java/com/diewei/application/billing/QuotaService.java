package com.diewei.application.billing;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.enums.QuotaType;
import com.diewei.domain.billing.entity.QuotaAccount;
import com.diewei.domain.billing.entity.QuotaTransaction;
import com.diewei.domain.billing.mapper.QuotaAccountMapper;
import com.diewei.domain.billing.mapper.QuotaTransactionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * 额度的预扣 / 结算 / 释放。
 *
 * <p><b>为什么单独一个类</b>：这三步必须在同一个事务里成对出现——预扣了不结算，
 * 余额会永久被占着；结算了没预扣，{@code reserved_amount} 会被减成负数
 * （{@code GREATEST(...,0)} 兜住了但账目就不可信了）。对话链路（同步回复、
 * SSE、重生成）有三条入口，各写一遍必然出现某条路径忘记释放。
 *
 * <p><b>乐观锁的实现方式</b>：{@code quota_account.version_no} + {@code WHERE version_no = ?}，
 * 冲突表现为 0 行受影响，本类负责重读重试。不用 MyBatis-Plus 的
 * {@code @Version} 插件——它只对 {@code updateById} 生效，而这里的 SQL 是
 * 带业务条件的自定义 UPDATE（{@code total_granted - used - reserved >= amount}），
 * 必须把「够不够」和「版本对不对」放进同一条 WHERE 里才有原子性。
 */
@Component
public class QuotaService {

    private static final Logger log = LoggerFactory.getLogger(QuotaService.class);

    /** 版本冲突重试次数。3 次足够：冲突只来自同一用户的并发对话。 */
    private static final int MAX_ATTEMPTS = 3;

    /** 终态流水键后缀：一笔预扣最终只允许出现其中一个。 */
    private static final String SETTLE_SUFFIX = ":settle";
    private static final String RELEASE_SUFFIX = ":release";

    private final QuotaAccountMapper accountMapper;
    private final QuotaTransactionMapper txMapper;
    private final Clock clock;

    public QuotaService(QuotaAccountMapper accountMapper,
                        QuotaTransactionMapper txMapper,
                        Clock clock) {
        this.accountMapper = accountMapper;
        this.txMapper = txMapper;
        this.clock = clock;
    }

    /**
     * 预扣额度。
     *
     * @param idempotencyKey 由调用方给出，用于 {@code quota_transaction} 去重；
     *                       同一 key 重放时返回既有流水，不会二次扣减
     * @return 预扣后的可用余额
     * @throws BizException 1701 账户不存在 / 1702 余额不足
     */
    @Transactional
    public long reserve(Long tenantId, Long userId, long amount,
                        String idempotencyKey, String refType, Long refId) {
        if (amount <= 0) {
            // 0 或负数不该走到这里；真出现了说明上游估算逻辑坏了，
            // 静默放过会掩盖问题，直接按参数非法处理
            throw new BizException(ErrorCode.QUOTA_AMOUNT_INVALID, "预扣额度必须为正数");
        }
        QuotaTransaction replay = txMapper.findByIdempotencyKey(tenantId, idempotencyKey).orElse(null);
        if (replay != null) {
            return replay.getBalanceAfter() == null ? 0L : replay.getBalanceAfter();
        }

        Instant now = clock.instant();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            QuotaAccount account = accountMapper.findOne(tenantId, userId, QuotaType.TOKEN.name());
            if (account == null) {
                throw new BizException(ErrorCode.QUOTA_ACCOUNT_NOT_FOUND);
            }
            long version = account.getVersionNo() == null ? 0L : account.getVersionNo();
            int updated = accountMapper.reserve(account.getId(), amount, version, now);
            if (updated == 1) {
                long balance = availableOf(tenantId, userId);
                writeTx(tenantId, userId, account.getId(), QuotaTransaction.TX_RESERVE,
                        -amount, balance, idempotencyKey, refType, refId, now);
                return balance;
            }
            // 0 行有两种原因：余额不足、版本被别人推进。分开处理，
            // 否则余额不足会被当成并发冲突一直重试到 MAX_ATTEMPTS 才报错
            long available = account.getAvailableAmount() == null ? 0L : account.getAvailableAmount();
            if (account.getTotalGranted() - account.getUsedAmount() - account.getReservedAmount() < amount) {
                throw new BizException(ErrorCode.QUOTA_EXHAUSTED,
                        "额度不足", java.util.Map.of(
                        "required", amount,
                        "available", Math.max(0, account.getTotalGranted()
                                - account.getUsedAmount() - account.getReservedAmount()),
                        "totalGranted", account.getTotalGranted()));
            }
            log.debug("额度乐观锁冲突，重试 {}/{}（available={}）", attempt, MAX_ATTEMPTS, available);
        }
        throw new BizException(ErrorCode.QUOTA_RESERVE_FAILED, "额度预扣冲突，请重试");
    }

    /**
     * 结算：把预扣转成实际消耗。
     *
     * <p>{@code actual} 小于 {@code reserved} 时差额自动回到可用余额
     * （SQL 里 {@code GREATEST(reserved - ?, 0)} 一次做完），不需要先 release 再 consume。
     *
     * <p><b>幂等：同一笔预扣只能被终结一次</b>。判断与执行之间先锁账户行
     * （{@code lockAccount ... FOR UPDATE}），否则「取消线程 release 成功」
     * 与「SSE 线程 settle」会各读一次「还没终结」然后都执行，
     * {@code reserved_amount} 被多减一份别人的预扣。已有终态时本方法静默返回。
     */
    @Transactional
    public void settle(Long tenantId, Long userId, long reserved, long actual,
                       String idempotencyKey, String refType, Long refId) {
        if (accountMapper.lockAccount(tenantId, userId, QuotaType.TOKEN.name()) == null) {
            log.warn("结算时额度账户不存在 tenantId={} userId={}，跳过", tenantId, userId);
            return;
        }
        if (txMapper.findTerminal(tenantId, idempotencyKey + SETTLE_SUFFIX,
                idempotencyKey + RELEASE_SUFFIX).isPresent()) {
            log.debug("预扣已被终结，跳过重复结算 key={}", idempotencyKey);
            return;
        }
        long safeActual = Math.max(0, Math.min(actual, reserved));
        Instant now = clock.instant();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            QuotaAccount account = accountMapper.findOne(tenantId, userId, QuotaType.TOKEN.name());
            if (account == null) {
                log.warn("结算时额度账户不存在 tenantId={} userId={}，跳过", tenantId, userId);
                return;
            }
            long version = account.getVersionNo() == null ? 0L : account.getVersionNo();
            int updated = accountMapper.settle(account.getId(), reserved, safeActual, version, now);
            if (updated == 1) {
                long balance = availableOf(tenantId, userId);
                writeTx(tenantId, userId, account.getId(), QuotaTransaction.TX_SETTLE,
                        -safeActual, balance, idempotencyKey + SETTLE_SUFFIX, refType, refId, now);
                return;
            }
        }
        // 结算失败不能让对话失败：用户已经拿到回复了，这里只留下告警让人工对账
        log.error("额度结算重试耗尽 tenantId={} userId={} reserved={} actual={} key={}",
                tenantId, userId, reserved, safeActual, idempotencyKey);
    }

    /**
     * 释放预扣（上游报错、用户取消时用）。
     *
     * <p>与 {@link #settle} 共享同一道终态闸：一笔预扣只会被终结一次。
     * 这既是「重复取消」的幂等保护，也是「取消与流收尾抢跑」的互斥保护。
     */
    @Transactional
    public void release(Long tenantId, Long userId, long amount,
                        String idempotencyKey, String refType, Long refId) {
        if (amount <= 0) {
            return;
        }
        if (accountMapper.lockAccount(tenantId, userId, QuotaType.TOKEN.name()) == null) {
            return;
        }
        if (txMapper.findTerminal(tenantId, idempotencyKey + SETTLE_SUFFIX,
                idempotencyKey + RELEASE_SUFFIX).isPresent()) {
            log.debug("预扣已被终结，跳过重复释放 key={}", idempotencyKey);
            return;
        }
        Instant now = clock.instant();
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            QuotaAccount account = accountMapper.findOne(tenantId, userId, QuotaType.TOKEN.name());
            if (account == null) {
                return;
            }
            long version = account.getVersionNo() == null ? 0L : account.getVersionNo();
            int updated = accountMapper.release(account.getId(), amount, version, now);
            if (updated == 1) {
                long balance = availableOf(tenantId, userId);
                writeTx(tenantId, userId, account.getId(), QuotaTransaction.TX_RELEASE,
                        amount, balance, idempotencyKey + RELEASE_SUFFIX, refType, refId, now);
                return;
            }
        }
        log.error("额度释放重试耗尽 tenantId={} userId={} amount={}", tenantId, userId, amount);
    }

    /**
     * 查某次预扣的金额（结算时用）。
     *
     * <p>为什么不在调用链里把「预扣了多少」传下去：SSE 的流式收尾发生在
     * 另一个 HTTP 请求里（客户端拿票据另开一条连接），内存里的那个数字已经不在了。
     * 而 {@code quota_transaction} 里 RESERVE 那条流水就是唯一真相，
     * 按幂等键读回来比在两边各存一份可靠。
     *
     * @return 预扣额；没有对应流水（例如旧版本遗留）时返回 0
     */
    public long reservedAmountOf(Long tenantId, String idempotencyKey) {
        return txMapper.findByIdempotencyKey(tenantId, idempotencyKey)
                .filter(tx -> QuotaTransaction.TX_RESERVE.equals(tx.getTxType()))
                .map(tx -> tx.getAmount() == null ? 0L : Math.abs(tx.getAmount()))
                .orElse(0L);
    }

    /** 当前可用余额（响应里回给客户端，让用户知道还剩多少）。 */
    public long availableOf(Long tenantId, Long userId) {
        QuotaAccount account = accountMapper.findOne(tenantId, userId, QuotaType.TOKEN.name());
        return account == null || account.getAvailableAmount() == null
                ? 0L : account.getAvailableAmount();
    }

    private void writeTx(Long tenantId, Long userId, Long accountId, String txType,
                         long amount, long balanceAfter, String idempotencyKey,
                         String refType, Long refId, Instant now) {
        QuotaTransaction tx = new QuotaTransaction();
        tx.setTenantId(tenantId);
        tx.setUserId(userId);
        tx.setAccountId(accountId);
        tx.setQuotaType(QuotaType.TOKEN.name());
        tx.setTxType(txType);
        tx.setAmount(amount);
        tx.setBalanceAfter(balanceAfter);
        tx.setIdempotencyKey(idempotencyKey);
        tx.setRefType(refType);
        tx.setRefId(refId);
        tx.setCreatedAt(now);
        txMapper.insert(tx);
    }
}
