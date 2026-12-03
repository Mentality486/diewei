/// 用户与设备领域模型。
///
/// 用不可变类 + `copyWith`，不用 Freezed：本阶段只有 4 个模型，
/// 引入代码生成会让「改一个字段要跑 build_runner」的成本远大于收益。
library;

/// 用户（`UserBrief`，api_schemas.py:291）。
class User {
  const User({
    required this.id,
    required this.tenantId,
    required this.email,
    required this.displayName,
    required this.status,
    required this.emailVerified,
    this.avatarUrl,
  });

  factory User.fromJson(Map<String, dynamic> json) => User(
        id: json['id'] as int,
        tenantId: json['tenantId'] as int,
        email: json['email'] as String,
        displayName: json['displayName'] as String,
        status: UserStatus.fromWire(json['status'] as String),
        emailVerified: json['emailVerified'] == true,
        avatarUrl: json['avatarUrl'] as String?,
      );

  final int id;
  final int tenantId;
  final String email;
  final String displayName;
  final UserStatus status;
  final bool emailVerified;
  final String? avatarUrl;

  User copyWith({String? displayName, String? avatarUrl}) => User(
        id: id,
        tenantId: tenantId,
        email: email,
        displayName: displayName ?? this.displayName,
        status: status,
        emailVerified: emailVerified,
        avatarUrl: avatarUrl ?? this.avatarUrl,
      );
}

/// 账号状态。取值必须与 `ck_app_user_status` 一致（V1__extensions_and_identity.sql）。
enum UserStatus {
  active('ACTIVE'),
  locked('LOCKED'),
  disabled('DISABLED'),
  pendingDeletion('PENDING_DELETION');

  const UserStatus(this.wire);

  final String wire;

  /// 未知值回落 active 而不是抛错：后端新增状态时旧版 App 不该直接崩，
  /// 但也不能当成 pendingDeletion 之外的「不可用」把用户挡在门外。
  static UserStatus fromWire(String raw) => UserStatus.values.firstWhere(
        (s) => s.wire == raw,
        orElse: () => UserStatus.active,
      );
}

/// `GET /me` 的完整响应（`MeResponse`，api_schemas.py:336）。
class MeResponse {
  const MeResponse({
    required this.user,
    this.nickname,
    this.preferredName,
    this.timezone,
    this.locale,
    this.agentName,
  });

  factory MeResponse.fromJson(Map<String, dynamic> json) {
    final profile = json['profile'];
    final profileMap =
        profile is Map<String, dynamic> ? profile : const <String, dynamic>{};
    final agent = json['agent'];
    final agentMap =
        agent is Map<String, dynamic> ? agent : const <String, dynamic>{};

    return MeResponse(
      user: User.fromJson(json['user'] as Map<String, dynamic>),
      nickname: profileMap['nickname'] as String?,
      preferredName: profileMap['preferredName'] as String?,
      timezone: profileMap['timezone'] as String?,
      locale: profileMap['locale'] as String?,
      agentName: agentMap['name'] as String?,
    );
  }

  final User user;
  final String? nickname;
  final String? preferredName;
  final String? timezone;
  final String? locale;

  /// Agent 名字，用于首页称呼。为 null 表示该用户还没有 Agent（首登场景）。
  final String? agentName;
}

/// 登录结果（`TokenPair` + 可选 user/agent）。
class LoginResult {
  const LoginResult({
    required this.accessToken,
    required this.refreshToken,
    required this.user,
  });

  factory LoginResult.fromJson(Map<String, dynamic> json) => LoginResult(
        accessToken: json['accessToken'] as String,
        refreshToken: json['refreshToken'] as String,
        user: User.fromJson(json['user'] as Map<String, dynamic>),
      );

  final String accessToken;
  final String refreshToken;
  final User user;
}
