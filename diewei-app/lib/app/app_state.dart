import 'package:material_ui/material_ui.dart';

import '../core/error/api_exception.dart';
import '../core/network/api_client.dart';
import '../core/network/sse_client.dart';
import '../core/storage/token_store.dart';
import '../data/repositories/agent_repository.dart';
import '../data/repositories/auth_repository.dart';
import '../data/repositories/conversation_repository.dart';
import '../data/repositories/knowledge_repository.dart';
import '../data/repositories/me_repository.dart';
import '../data/repositories/media_repository.dart';
import '../data/repositories/memory_repository.dart';
import '../domain/models/agent.dart';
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
        _sse = SseClient(),
        _authRepo = AuthRepository(client, tokens),
        _agents = AgentRepository(client),
        _me = MeRepository(client),
        _conversations = ConversationRepository(client),
        _memories = MemoryRepository(client),
        _knowledge = KnowledgeRepository(client),
        _media = MediaRepository(client);

  final ApiClient _client;
  final TokenStore _tokens;
  final SseClient _sse;
  final AuthRepository _authRepo;
  final AgentRepository _agents;
  final MeRepository _me;
  final ConversationRepository _conversations;
  final MemoryRepository _memories;
  final KnowledgeRepository _knowledge;
  final MediaRepository _media;

  /// 当前选中的 Agent。
  ///
  /// 放在这里而不是放在某个页面的 State 里：对话、记忆、成长、知识四个页签
  /// 都只显示「这一个 Agent」的数据，用户切换 Agent 时四个页签要一起换。
  /// 它同时是「启动后先拉哪个 Agent」的记忆——切换页签不该退回默认 Agent。
  Agent? _currentAgent;
  Agent? get currentAgent => _currentAgent;

  /// 可切换的 Agent 列表（只含 ACTIVE）。
  List<Agent> _agentChoices = const [];
  List<Agent> get agentChoices => _agentChoices;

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
        // Agent 列表跟着身份一起拉：首页/对话页在首帧就需要它，
        // 留到页面里再拉会先闪一次「没有 Agent」的空态。
        await loadAgents();
      }
    } on ApiException catch (e) {
      // 启动时的失败不该弹窗打扰用户：凭据失效就静默回登录页；
      // 网络问题则保留 token，让用户自己决定是否重试（下拉刷新/重进）。
      if (e.isAuthFatal) {
        await _tokens.clear();
      }
      _user = null;
      _agentChoices = const [];
      _currentAgent = null;
    } finally {
      _booting = false;
      notifyListeners();
    }
  }

  /// 登录成功后的状态归位。
  ///
  /// **必须顺带拉一次 Agent 列表**：`bootstrap()` 里那次 `loadAgents()` 只覆盖
  /// 「带着旧 token 冷启动」；走登录页进来的路径如果不拉，四个页签会一直显示
  /// 「还没有 Agent」——这个 bug 是截图时发现的：库里明明有 Agent 45，
  /// 登录后对话页却是空态。
  ///
  /// 拉取失败不阻断登录：token 已经存好了，四个页签各自有空态与重试入口。
  Future<void> onLoggedIn(User user) async {
    _user = user;
    notifyListeners();
    try {
      await loadAgents();
    } on ApiException {
      _agentChoices = const [];
      _currentAgent = null;
      notifyListeners();
    }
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
      _agentChoices = const [];
      _currentAgent = null;
      notifyListeners();
    }
  }

  /// 服务端判定身份失效（由 ApiClient 401 后回调）。
  void handleAuthLost() {
    if (_user == null) {
      return;
    }
    _user = null;
    _agentChoices = const [];
    _currentAgent = null;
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
  SseClient get sse => _sse;
  AgentRepository get agents => _agents;
  MeRepository get me => _me;
  ConversationRepository get conversations => _conversations;
  MemoryRepository get memories => _memories;
  KnowledgeRepository get knowledge => _knowledge;
  MediaRepository get media => _media;

  /// 认证仓库。页面直接用它，不必各自 new 一个——
  /// 之前登录页/注册页各自构造，一旦仓库要加参数就得改多处。
  AuthRepository get authRepository => _authRepo;

  /// 载入 Agent 列表并决定当前显示哪一个。
  ///
  /// 选择顺序：上次选的（若仍在列表里）→ 默认 Agent → 第一个。
  /// **不假设用户只有一个 Agent**：套餐名额是配置项，这里按列表处理。
  Future<void> loadAgents({int? preferId}) async {
    final list = await _agents.list(status: 'ACTIVE');
    _agentChoices = list.items;
    if (_agentChoices.isEmpty) {
      _currentAgent = null;
      notifyListeners();
      return;
    }
    final wanted = preferId ?? _currentAgent?.id;
    Agent? next;
    for (final agent in _agentChoices) {
      if (agent.id == wanted) {
        next = agent;
        break;
      }
    }
    next ??= _agentChoices.firstWhere(
      (a) => a.isDefault,
      orElse: () => _agentChoices.first,
    );
    _currentAgent = next;
    notifyListeners();
  }

  /// 切换当前 Agent。四个页签都监听这个值。
  void selectAgent(Agent agent) {
    if (_currentAgent?.id == agent.id) {
      return;
    }
    _currentAgent = agent;
    notifyListeners();
  }

  /// 新建 / 改名 / 归档后回填，让列表与当前选中项立刻跟上，
  /// 不必等下一次 `loadAgents`。
  void upsertAgent(Agent agent) {
    final next = <Agent>[..._agentChoices];
    final index = next.indexWhere((a) => a.id == agent.id);
    if (index >= 0) {
      next[index] = agent;
    } else {
      next.add(agent);
    }
    _agentChoices = next;
    if (_currentAgent?.id == agent.id) {
      _currentAgent = agent;
    }
    notifyListeners();
  }

  /// 归档后从可选列表里移除；若移的正是当前选中项，退回第一个。
  void removeAgent(int agentId) {
    final next = _agentChoices.where((a) => a.id != agentId).toList();
    _agentChoices = next;
    if (_currentAgent?.id == agentId) {
      _currentAgent = next.isEmpty ? null : next.first;
    }
    notifyListeners();
  }
}
