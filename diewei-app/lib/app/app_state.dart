import 'package:material_ui/material_ui.dart';

import '../core/error/api_exception.dart';
import '../core/network/api_client.dart';
import '../core/storage/token_store.dart';
import '../data/repositories/auth_repository.dart';
import '../domain/models/user.dart';

/// 应用级状态（鉴权态 + 主题偏好）。
///
/// 刻意做得很薄：只有「启动中 / 未登录 / 已登录」这一个真相，加上主题。
/// 会话、消息、记忆这些属于各页面自己的状态，放进来会让这个类变成
/// 第二个全局变量袋。
class AppState extends ChangeNotifier {
  AppState({
    required ApiClient client,
    required TokenStore tokens,
  })  : _client = client,
        _tokens = tokens,
        _authRepo = AuthRepository(client, tokens);

  final ApiClient _client;
  final TokenStore _tokens;
  final AuthRepository _authRepo;

  /// 启动完成前不渲染任何业务界面——否则会先闪一下登录页再跳首页。
  bool _booting = true;
  bool get booting => _booting;

  User? _user;
  User? get user => _user;
  bool get isLoggedIn => _user != null;

  ThemeMode _themeMode = ThemeMode.system;
  ThemeMode get themeMode => _themeMode;

  /// 启动：本地有 token 就拉一次 `/me` 验证，没有就直接落到登录页。
  ///
  /// 不在这里决定「token 是否过期」——那是服务端的事。本地解析 JWT 的 exp 既不可靠
  /// （时钟可能不准），也绕过了「服务端可能已吊销」这个事实。
  Future<void> bootstrap() async {
    try {
      final token = await _tokens.readAccessToken();
      if (token != null && token.isNotEmpty) {
        _user = await _authRepo.fetchMe();
      }
    } on ApiException catch (e) {
      // 启动时的失败不该弹窗打扰用户：凭据失效就静默回登录页；
      // 网络问题则保留 token，让用户自己决定是否重试（下拉刷新/重进）。
      if (e.isAuthFatal) {
        await _tokens.clear();
      }
      _user = null;
    } finally {
      _booting = false;
      notifyListeners();
    }
  }

  /// 登录成功后的状态归位。
  void onLoggedIn(User user) {
    _user = user;
    notifyListeners();
  }

  /// 资料变更后刷新内存里的用户对象。
  void onUserUpdated(User user) {
    _user = user;
    notifyListeners();
  }

  /// 主动登出：先通知服务端吊销 refresh，再清本地。
  ///
  /// 顺序不能反：先清本地就拿不到 refresh token 去吊销，服务端会留一条
  /// 30 天有效的会话记录。
  Future<void> logout() async {
    try {
      await _authRepo.logout();
    } on ApiException {
      // 登出失败不该拦住用户——本地凭据照清，服务端那条会话到期自然失效
    } finally {
      await _tokens.clear();
      _user = null;
      notifyListeners();
    }
  }

  /// 服务端判定身份失效（由 ApiClient 401 后回调）。
  void handleAuthLost() {
    if (_user == null) {
      return;
    }
    _user = null;
    notifyListeners();
  }

  /// 主题切换。持久化留给阶段 6 的「设置」页（要配合服务端 user_setting），
  /// 本阶段只影响当前进程，避免在本地和服务端各存一份真相。
  void setThemeMode(ThemeMode mode) {
    if (_themeMode == mode) {
      return;
    }
    _themeMode = mode;
    notifyListeners();
  }

  ApiClient get client => _client;
  TokenStore get tokens => _tokens;

  /// 认证仓库。页面直接用它，不必各自 new 一个——
  /// 之前登录页/注册页各自构造，一旦仓库要加参数就得改多处。
  AuthRepository get authRepository => _authRepo;
}
