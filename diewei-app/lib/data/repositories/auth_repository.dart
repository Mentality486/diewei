import '../../core/error/api_exception.dart';
import '../../core/network/api_client.dart';
import '../../core/storage/token_store.dart';
import '../../domain/models/user.dart';

/// 认证仓库。
///
/// 只做三件事：调接口、落 token、转模型。**不含业务规则**
/// （比如「必须验证邮箱才能登录」由服务端判定并回 1105，这里只负责把它
/// 翻译成可展示的文案），避免同一规则前后端各写一份而分叉。
class AuthRepository {
  AuthRepository(this._client, this._tokens);

  final ApiClient _client;
  final TokenStore _tokens;

  /// 登录。
  ///
  /// 请求带 `deviceId`：服务端用 (user, deviceId) 归属会话，
  /// 后续「下线该设备」和「refresh 重放吊销该设备全部会话」都依赖它。
  Future<User> login({
    required String email,
    required String password,
  }) async {
    final deviceId = await _tokens.deviceId();
    final data = await _client.post(
      '/auth/login',
      withAuth: false,
      body: {
        'email': email.trim(),
        'password': password,
        'deviceId': deviceId,
        'platform': 'ANDROID',
        'deviceName': 'Android 设备',
      },
    );

    final result = LoginResult.fromJson(data);
    await _tokens.save(
      access: result.accessToken,
      refresh: result.refreshToken,
    );
    return result.user;
  }

  /// 拉当前用户。`/me` 同时带回 profile 与 agent 名，首页一次请求就够。
  Future<User> fetchMe() async {
    final data = await _client.get('/me');
    final me = MeResponse.fromJson(data);
    return me.user;
  }

  /// 完整 me（含昵称、时区、Agent 名）。
  Future<MeResponse> fetchMeFull() async {
    final data = await _client.get('/me');
    return MeResponse.fromJson(data);
  }

  /// 登出：吊销当前 refresh token。失败由调用方决定是否忽略。
  Future<void> logout() async {
    await _client.post('/auth/logout');
  }

  /// 注册。成功后**不签发 token**（契约如此），所以注册完要让用户去登录，
  /// 不能假装已登录直接进首页。
  Future<void> register({
    required String email,
    required String password,
    required String displayName,
  }) async {
    final deviceId = await _tokens.deviceId();
    await _client.post(
      '/auth/register',
      withAuth: false,
      body: {
        'email': email.trim(),
        'password': password,
        'displayName': displayName.trim(),
        'platform': 'ANDROID',
        'deviceId': deviceId,
      },
    );
  }

  /// 忘记密码：发验证码。
  Future<void> requestPasswordReset(String email) async {
    await _client.post(
      '/auth/forgot-password',
      withAuth: false,
      body: {'email': email.trim()},
    );
  }

  /// 已登录状态下改密码。成功后服务端会吊销其他会话，
  /// 本机 refresh 也随之失效——调用方应引导重新登录。
  Future<void> changePassword({
    required String oldPassword,
    required String newPassword,
  }) async {
    await _client.put(
      '/auth/password',
      body: {'oldPassword': oldPassword, 'newPassword': newPassword},
    );
  }

  /// 把异常转成可展示文案。集中在这里，是为了让所有认证错误文案口径一致。
  static String describe(ApiException e) {
    switch (e.code) {
      case ErrorCodes.invalidCredentials:
        return '邮箱或密码不正确';
      case ErrorCodes.accountLocked:
        return '账号已被临时锁定，请稍后再试或重置密码';
      case ErrorCodes.emailNotVerified:
        return '邮箱尚未验证，请先完成验证';
      case ErrorCodes.accountPendingDeletion:
        return '该账号正在注销流程中，无法登录';
      case ErrorCodes.rateLimited:
        return '尝试过于频繁，请稍后再试';
      default:
        return e.toDisplayString();
    }
  }
}
