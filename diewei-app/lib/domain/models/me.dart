/// 账号相关的模型：资料、设置、额度、订阅。
///
/// 对齐 `MeView` / `ProfileView` / `SettingView` / `QuotaSummaryView` /
/// `QuotaAccountView` / `SubscriptionView`（`com.diewei.application.me`）。
library;

/// 额度账户（`QuotaAccountView`）。
///
/// 四个数字的关系由库上触发器保证：`available = totalGranted - used - reserved`。
/// **客户端不要自己算**，直接用后端给的 `availableAmount`——
/// 客户端算的那份在预扣并发时会与库里不一致，而界面上显示一个对不上的数字，
/// 比显示得慢一点糟糕得多。
class QuotaAccount {
  const QuotaAccount({
    required this.quotaType,
    required this.totalGranted,
    required this.usedAmount,
    required this.reservedAmount,
    required this.availableAmount,
    this.periodStart,
    this.periodEnd,
  });

  factory QuotaAccount.fromJson(Map<String, dynamic> json) => QuotaAccount(
        quotaType: json['quotaType'] as String? ?? 'TOKEN',
        totalGranted: _int(json['totalGranted']),
        usedAmount: _int(json['usedAmount']),
        reservedAmount: _int(json['reservedAmount']),
        availableAmount: _int(json['availableAmount']),
        periodStart: _time(json['periodStart']),
        periodEnd: _time(json['periodEnd']),
      );

  /// `TOKEN` / `STORAGE`。
  final String quotaType;
  final int totalGranted;
  final int usedAmount;
  final int reservedAmount;
  final int availableAmount;
  final DateTime? periodStart;
  final DateTime? periodEnd;

  /// 已用比例（0~1）。`totalGranted` 为 0 时返回 0 而不是 NaN。
  double get usedRatio {
    if (totalGranted <= 0) {
      return 0;
    }
    return ((usedAmount + reservedAmount) / totalGranted).clamp(0.0, 1.0);
  }

  /// 是否已耗尽。界面上要提前提示，不能等用户发不出去消息才说。
  bool get isExhausted => availableAmount <= 0;
}

/// 额度汇总（`QuotaSummaryView`）。
class QuotaSummary {
  const QuotaSummary({
    this.token,
    this.storage,
    this.planCode,
    this.resetAt,
    this.canUseByok = false,
  });

  factory QuotaSummary.fromJson(Map<String, dynamic> json) => QuotaSummary(
        token: json['token'] is Map<String, dynamic>
            ? QuotaAccount.fromJson(json['token'] as Map<String, dynamic>)
            : null,
        storage: json['storage'] is Map<String, dynamic>
            ? QuotaAccount.fromJson(json['storage'] as Map<String, dynamic>)
            : null,
        planCode: json['planCode'] as String?,
        resetAt: _time(json['resetAt']),
        canUseByok: json['canUseByok'] == true,
      );

  final QuotaAccount? token;
  final QuotaAccount? storage;
  final String? planCode;

  /// 下次额度重置时间。**当前后端恒为 null**（周期重置是第 8 批的事），
  /// 所以界面上不能把它当成一定会有值来排版。
  final DateTime? resetAt;

  final bool canUseByok;
}

/// 订阅（`SubscriptionView`）。
class Subscription {
  const Subscription({
    required this.id,
    required this.planCode,
    required this.status,
    this.planName,
    this.billingCycle,
    this.currentPeriodStart,
    this.currentPeriodEnd,
    this.autoRenew = false,
    this.cancelledAt,
  });

  factory Subscription.fromJson(Map<String, dynamic> json) => Subscription(
        id: _int(json['id']),
        planCode: json['planCode'] as String? ?? '',
        status: json['status'] as String? ?? '',
        planName: json['planName'] as String?,
        billingCycle: json['billingCycle'] as String?,
        currentPeriodStart: _time(json['currentPeriodStart']),
        currentPeriodEnd: _time(json['currentPeriodEnd']),
        autoRenew: json['autoRenew'] == true,
        cancelledAt: _time(json['cancelledAt']),
      );

  final int id;
  final String planCode;

  /// `ACTIVE` / `CANCELLED` / `EXPIRED`。
  final String status;
  final String? planName;

  /// `MONTHLY` / `YEARLY`。
  final String? billingCycle;
  final DateTime? currentPeriodStart;
  final DateTime? currentPeriodEnd;
  final bool autoRenew;
  final DateTime? cancelledAt;
}

/// 用户资料（`ProfileView`）。
class Profile {
  const Profile({
    this.nickname,
    this.preferredName,
    this.avatarUrl,
    this.bio,
    this.occupation,
    this.timezone,
    this.locale,
  });

  factory Profile.fromJson(Map<String, dynamic> json) => Profile(
        nickname: json['nickname'] as String?,
        preferredName: json['preferredName'] as String?,
        avatarUrl: json['avatarUrl'] as String?,
        bio: json['bio'] as String?,
        occupation: json['occupation'] as String?,
        timezone: json['timezone'] as String?,
        locale: json['locale'] as String?,
      );

  final String? nickname;

  /// Agent 平时怎么称呼用户。改了它，Agent 下次对话就会用新称呼。
  final String? preferredName;
  final String? avatarUrl;
  final String? bio;
  final String? occupation;
  final String? timezone;
  final String? locale;

  /// 展示用的称呼：优先昵称，退回「你」。
  String get displayName {
    final name = nickname?.trim();
    if (name != null && name.isNotEmpty) {
      return name;
    }
    return '你';
  }
}

/// 用户设置（`SettingView`）。
class UserSettings {
  const UserSettings({
    this.themeMode = 'SYSTEM',
    this.fontScale = 1.0,
    this.language = 'zh-CN',
    this.notificationEnabled = true,
    this.streamEnabled = true,
    this.autoPlayTts = false,
    this.memoryAutoSave = true,
    this.memoryConfirmThreshold = 0.7,
    this.contextMessageLimit = 20,
    this.defaultModelId,
  });

  factory UserSettings.fromJson(Map<String, dynamic> json) {
    final rawScale = json['fontScale'];
    final rawThreshold = json['memoryConfirmThreshold'];
    return UserSettings(
      themeMode: json['themeMode'] as String? ?? 'SYSTEM',
      fontScale: rawScale is num ? rawScale.toDouble() : 1.0,
      language: json['language'] as String? ?? 'zh-CN',
      notificationEnabled: json['notificationEnabled'] as bool? ?? true,
      streamEnabled: json['streamEnabled'] as bool? ?? true,
      autoPlayTts: json['autoPlayTts'] as bool? ?? false,
      memoryAutoSave: json['memoryAutoSave'] as bool? ?? true,
      memoryConfirmThreshold:
          rawThreshold is num ? rawThreshold.toDouble() : 0.7,
      contextMessageLimit: _int(json['contextMessageLimit'], fallback: 20),
      defaultModelId: json['defaultModelId'] is int
          ? json['defaultModelId'] as int
          : null,
    );
  }

  /// `SYSTEM` / `LIGHT` / `DARK`（`MeService.THEME_MODES`）。
  final String themeMode;

  /// 0.85~1.50，服务端校验。
  final double fontScale;

  final String language;
  final bool notificationEnabled;
  final bool streamEnabled;
  final bool autoPlayTts;
  final bool memoryAutoSave;

  /// 0.5~1.0：低于这个置信度的记忆需要用户确认。
  final double memoryConfirmThreshold;

  /// 1~100：带进上下文的历史消息条数。
  final int contextMessageLimit;

  final int? defaultModelId;

  UserSettings copyWith({
    String? themeMode,
    double? fontScale,
    bool? notificationEnabled,
    bool? streamEnabled,
    bool? memoryAutoSave,
    double? memoryConfirmThreshold,
    int? contextMessageLimit,
  }) =>
      UserSettings(
        themeMode: themeMode ?? this.themeMode,
        fontScale: fontScale ?? this.fontScale,
        language: language,
        notificationEnabled: notificationEnabled ?? this.notificationEnabled,
        streamEnabled: streamEnabled ?? this.streamEnabled,
        autoPlayTts: autoPlayTts,
        memoryAutoSave: memoryAutoSave ?? this.memoryAutoSave,
        memoryConfirmThreshold:
            memoryConfirmThreshold ?? this.memoryConfirmThreshold,
        contextMessageLimit: contextMessageLimit ?? this.contextMessageLimit,
        defaultModelId: defaultModelId,
      );
}

/// `GET /me` 的完整响应（`MeView`）。
class MeDetail {
  const MeDetail({
    required this.profile,
    required this.settings,
    this.quota,
    this.subscription,
  });

  factory MeDetail.fromJson(Map<String, dynamic> json) => MeDetail(
        profile: json['profile'] is Map<String, dynamic>
            ? Profile.fromJson(json['profile'] as Map<String, dynamic>)
            : const Profile(),
        settings: json['settings'] is Map<String, dynamic>
            ? UserSettings.fromJson(json['settings'] as Map<String, dynamic>)
            : const UserSettings(),
        quota: json['quota'] is Map<String, dynamic>
            ? QuotaSummary.fromJson(json['quota'] as Map<String, dynamic>)
            : null,
        subscription: json['subscription'] is Map<String, dynamic>
            ? Subscription.fromJson(json['subscription'] as Map<String, dynamic>)
            : null,
      );

  final Profile profile;
  final UserSettings settings;
  final QuotaSummary? quota;
  final Subscription? subscription;
}

int _int(Object? raw, {int fallback = 0}) {
  if (raw is int) {
    return raw;
  }
  if (raw is num) {
    return raw.toInt();
  }
  if (raw is String) {
    return int.tryParse(raw) ?? fallback;
  }
  return fallback;
}

DateTime? _time(Object? raw) {
  if (raw is String && raw.isNotEmpty) {
    return DateTime.tryParse(raw);
  }
  return null;
}
