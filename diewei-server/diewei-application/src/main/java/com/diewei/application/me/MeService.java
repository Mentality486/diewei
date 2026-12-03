package com.diewei.application.me;

import com.diewei.application.auth.UserView;
import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.domain.billing.entity.QuotaAccount;
import com.diewei.domain.billing.entity.Subscription;
import com.diewei.domain.billing.mapper.QuotaAccountMapper;
import com.diewei.domain.billing.mapper.SubscriptionMapper;
import com.diewei.domain.user.entity.AppUser;
import com.diewei.domain.user.entity.UserProfile;
import com.diewei.domain.user.entity.UserSetting;
import com.diewei.domain.user.mapper.AppUserMapper;
import com.diewei.domain.user.mapper.UserProfileMapper;
import com.diewei.domain.user.mapper.UserSettingMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * 账号资料与设置的读写（API_SPEC §3.2）。
 *
 * <p>与 {@code AuthService} 不同，本类的写操作<b>可以</b>用普通 {@code @Transactional}：
 * 这里没有「写完必须抛异常」的路径，失败就该整体回滚。
 *
 * <p>共同约定：{@code tenantId}/{@code userId} 一律来自 {@code TenantContext}，
 * 不从请求体或路径参数取（AGENTS.md §6「租户过滤一律来自 SecurityContext」）。
 */
@Slf4j
@Service
public class MeService {

    private static final String AVATAR_URL_PREFIX = "/api/v1/media/";

    private static final List<String> THEME_MODES = List.of("SYSTEM", "LIGHT", "DARK");

    private final AppUserMapper appUserMapper;
    private final UserProfileMapper userProfileMapper;
    private final UserSettingMapper userSettingMapper;
    private final QuotaAccountMapper quotaAccountMapper;
    private final SubscriptionMapper subscriptionMapper;

    public MeService(AppUserMapper appUserMapper,
                     UserProfileMapper userProfileMapper,
                     UserSettingMapper userSettingMapper,
                     QuotaAccountMapper quotaAccountMapper,
                     SubscriptionMapper subscriptionMapper) {
        this.appUserMapper = appUserMapper;
        this.userProfileMapper = userProfileMapper;
        this.userSettingMapper = userSettingMapper;
        this.quotaAccountMapper = quotaAccountMapper;
        this.subscriptionMapper = subscriptionMapper;
    }

    /**
     * 聚合 {@code GET /me}。
     *
     * <p>各子块独立容错：额度账户缺失不该让整个 {@code /me} 500——那会让 App 卡在启动页，
     * 而用户其实完全可以正常使用。故额度/订阅查不到时返回 {@code null}，
     * 由前端渲染「暂无额度信息」。
     */
    public MeView me(Long tenantId, Long userId) {
        AppUser user = requireUser(userId);
        UserProfile profile = userProfileMapper.findByUserId(userId);
        UserSetting setting = userSettingMapper.findByUserId(userId);

        return new MeView(
                toUserView(user, profile),
                toProfileView(profile),
                toSettingView(setting),
                quotaSummary(tenantId, userId),
                subscription(tenantId, userId));
    }

    /** 取资料。 */
    public ProfileView profile(Long userId) {
        return toProfileView(userProfileMapper.findByUserId(userId));
    }

    /**
     * 更新资料（{@code PATCH /me/profile}）。
     *
     * <p>入参用 {@code PatchField} 包装，以区分「不传」与「传 null 清空」
     * （契约原文：「null 表示清空、不传表示不改」）。
     *
     * <p>清空 {@code nickname} 时回落为 {@code displayName}：昵称是 Prompt 里称呼用户的首选来源，
     * 允许它变成空串会让 Agent 不知道该怎么称呼用户。
     */
    @Transactional
    public ProfileView updateProfile(Long tenantId, Long userId, ProfilePatch patch) {
        UserProfile profile = userProfileMapper.findByUserId(userId);
        if (profile == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户资料不存在");
        }

        if (patch.nickname() != null) {
            profile.setNickname(trimToNull(patch.nickname().value()));
        }
        if (patch.preferredName() != null) {
            profile.setPreferredName(trimToNull(patch.preferredName().value()));
        }
        if (patch.avatarMediaId() != null) {
            profile.setAvatarMediaId(patch.avatarMediaId().value());
        }
        if (patch.bio() != null) {
            profile.setBio(trimToNull(patch.bio().value()));
        }
        if (patch.occupation() != null) {
            profile.setOccupation(trimToNull(patch.occupation().value()));
        }
        if (patch.timezone() != null) {
            profile.setTimezone(patch.timezone().value());
        }
        if (patch.locale() != null) {
            profile.setLocale(patch.locale().value());
        }

        // 库上有 NOT NULL 的列不允许被「清空」成 null，回落到默认值
        if (profile.getNickname() == null) {
            profile.setNickname(requireUser(userId).getDisplayName());
        }
        if (profile.getTimezone() == null || profile.getTimezone().isBlank()) {
            profile.setTimezone("Asia/Shanghai");
        }
        if (profile.getLocale() == null || profile.getLocale().isBlank()) {
            profile.setLocale("zh-CN");
        }

        profile.setTenantId(tenantId);
        userProfileMapper.updateById(profile);
        return toProfileView(profile);
    }

    /** 取设置。 */
    public SettingView settings(Long userId) {
        return toSettingView(userSettingMapper.findByUserId(userId));
    }

    /**
     * 更新设置（{@code PATCH /me/settings}）。
     *
     * <p>数值范围在这里再校验一次，即使 DTO 上已有 {@code @DecimalMin/@DecimalMax}：
     * 校验注解只在 controller 层生效，将来若有内部调用（例如「恢复默认设置」）就绕过了；
     * 而库上的 CHECK 一旦被违反会抛 {@code DataIntegrityViolationException}，
     * 对客户端表现为 500 而不是 400。
     */
    @Transactional
    public SettingView updateSettings(Long tenantId, Long userId, SettingPatch patch) {
        UserSetting setting = userSettingMapper.findByUserId(userId);
        if (setting == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户设置不存在");
        }

        if (patch.themeMode() != null) {
            setting.setThemeMode(requireIn(patch.themeMode().value(), THEME_MODES, "themeMode"));
        }
        if (patch.fontScale() != null) {
            setting.setFontScale(requireRange(patch.fontScale().value(),
                    new BigDecimal("0.85"), new BigDecimal("1.50"), "fontScale"));
        }
        if (patch.language() != null) {
            setting.setLanguage(patch.language().value());
        }
        if (patch.notificationEnabled() != null) {
            setting.setNotificationEnabled(patch.notificationEnabled().value());
        }
        if (patch.streamEnabled() != null) {
            setting.setStreamEnabled(patch.streamEnabled().value());
        }
        if (patch.autoPlayTts() != null) {
            setting.setAutoPlayTts(patch.autoPlayTts().value());
        }
        if (patch.memoryAutoSave() != null) {
            setting.setMemoryAutoSave(patch.memoryAutoSave().value());
        }
        if (patch.memoryConfirmThreshold() != null) {
            setting.setMemoryConfirmThreshold(requireRange(patch.memoryConfirmThreshold().value(),
                    new BigDecimal("0.500"), new BigDecimal("1.000"), "memoryConfirmThreshold"));
        }
        if (patch.contextMessageLimit() != null) {
            Integer limit = patch.contextMessageLimit().value();
            if (limit == null || limit < 1 || limit > 100) {
                throw new BizException(ErrorCode.INVALID_PARAM, "contextMessageLimit 须在 1~100 之间");
            }
            setting.setContextMessageLimit(limit);
        }
        if (patch.defaultModelId() != null) {
            setting.setDefaultModelId(patch.defaultModelId().value());
        }

        setting.setTenantId(tenantId);
        userSettingMapper.updateById(setting);
        return toSettingView(setting);
    }

    // ------------------------------------------------------------------ 内部

    private AppUser requireUser(Long userId) {
        AppUser user = appUserMapper.selectById(userId);
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED, "登录状态已失效，请重新登录");
        }
        return user;
    }

    /**
     * 额度摘要：把 TOKEN 与 STORAGE 两个账户拆成两个具名对象。
     *
     * <p>{@code resetAt} 恒为 {@code null}：周期刷新是定时任务的职责（阶段 6 第 8 批），
     * 现在编一个日期等于假装功能已存在。
     */
    private QuotaSummaryView quotaSummary(Long tenantId, Long userId) {
        List<QuotaAccount> accounts = quotaAccountMapper.listOfUser(tenantId, userId);
        QuotaAccount tokenAccount = null;
        QuotaAccount storageAccount = null;
        for (QuotaAccount account : accounts) {
            if ("TOKEN".equals(account.getQuotaType()) && tokenAccount == null) {
                tokenAccount = account;
            } else if ("STORAGE".equals(account.getQuotaType()) && storageAccount == null) {
                storageAccount = account;
            }
        }
        String planCode = resolvePlanCode(tenantId, userId);
        return new QuotaSummaryView(
                toQuotaView(tokenAccount),
                toQuotaView(storageAccount),
                planCode,
                null,
                byokAllowed());
    }

    /** 套餐 code：有活跃订阅取订阅的，否则回落 FREE（种子里所有用户默认 FREE）。 */
    private String resolvePlanCode(Long tenantId, Long userId) {
        Subscription active = subscriptionMapper.findActive(tenantId, userId);
        return active != null && active.getPlanCode() != null ? active.getPlanCode() : "FREE";
    }

    /**
     * BYOK 是否可用。
     *
     * <p>契约把它定义为「额度耗尽时的备选路径」，真正的判定要读
     * {@code system_config.quota.byok_priority} 与套餐 {@code features.byok}（D-015 要求经 ConfigService 读）。
     * 本批还没有 ConfigService，先按 FREE 套餐种子里 {@code byok=true} 返回 true，
     * 已在阶段 6 验收报告登记为「待接配置」。
     */
    private boolean byokAllowed() {
        return true;
    }

    private SubscriptionView subscription(Long tenantId, Long userId) {
        Subscription active = subscriptionMapper.findActive(tenantId, userId);
        if (active == null) {
            return null;
        }
        return new SubscriptionView(
                active.getId(),
                active.getPlanCode(),
                // plan_name 需要 join subscription_plan；本批不引那张表的实体，
                // 先用 code 顶上，契约里 planName 也没有标必填
                active.getPlanCode(),
                active.getStatus(),
                active.getBillingCycle(),
                active.getCurrentPeriodStart(),
                active.getCurrentPeriodEnd(),
                Boolean.TRUE.equals(active.getAutoRenew()),
                active.getCancelledAt());
    }

    static UserView toUserView(AppUser user, UserProfile profile) {
        String avatarUrl = null;
        if (profile != null && profile.getAvatarMediaId() != null) {
            avatarUrl = AVATAR_URL_PREFIX + profile.getAvatarMediaId();
        }
        return new UserView(user.getId(), user.getTenantId(), user.getEmail(), user.getDisplayName(),
                user.getStatus(), user.hasVerifiedEmail(), avatarUrl);
    }

    static ProfileView toProfileView(UserProfile profile) {
        if (profile == null) {
            // 注册事务里必然建了这一行；缺失说明数据被人工删过，
            // 返回空对象比 500 更能让用户至少看到账号信息
            return new ProfileView(null, null, null, null, null, "Asia/Shanghai", "zh-CN");
        }
        String avatarUrl = profile.getAvatarMediaId() == null
                ? null : AVATAR_URL_PREFIX + profile.getAvatarMediaId();
        return new ProfileView(profile.getNickname(), profile.getPreferredName(), avatarUrl,
                profile.getBio(), profile.getOccupation(), profile.getTimezone(), profile.getLocale());
    }

    static SettingView toSettingView(UserSetting setting) {
        if (setting == null) {
            // 与 DDL 的 DEFAULT 完全一致，保证「行缺失」时客户端行为与「行存在且全默认」相同
            return new SettingView("SYSTEM", new BigDecimal("1.00"), "zh-CN", true, true, false, true,
                    new BigDecimal("0.750"), 20, null);
        }
        return new SettingView(
                setting.getThemeMode(),
                setting.getFontScale(),
                setting.getLanguage(),
                Boolean.TRUE.equals(setting.getNotificationEnabled()),
                Boolean.TRUE.equals(setting.getStreamEnabled()),
                Boolean.TRUE.equals(setting.getAutoPlayTts()),
                Boolean.TRUE.equals(setting.getMemoryAutoSave()),
                setting.getMemoryConfirmThreshold(),
                setting.getContextMessageLimit() == null ? 20 : setting.getContextMessageLimit(),
                setting.getDefaultModelId());
    }

    private static QuotaAccountView toQuotaView(QuotaAccount account) {
        if (account == null) {
            return null;
        }
        return new QuotaAccountView(
                account.getQuotaType(),
                nullToZero(account.getTotalGranted()),
                nullToZero(account.getUsedAmount()),
                nullToZero(account.getReservedAmount()),
                nullToZero(account.getAvailableAmount()),
                account.getPeriodStart(),
                account.getPeriodEnd(),
                account.getStorageUsedBytes(),
                account.getStorageQuotaBytes());
    }

    private static long nullToZero(Long value) {
        return value == null ? 0L : value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String requireIn(String value, List<String> allowed, String field) {
        if (value == null || !allowed.contains(value)) {
            throw new BizException(ErrorCode.INVALID_PARAM, field + " 取值非法，允许：" + String.join("/", allowed));
        }
        return value;
    }

    private static BigDecimal requireRange(BigDecimal value, BigDecimal min, BigDecimal max, String field) {
        if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    field + " 须在 " + min.toPlainString() + "~" + max.toPlainString() + " 之间");
        }
        return value;
    }
}
