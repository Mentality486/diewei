import 'package:material_ui/material_ui.dart';

import '../core/config/app_config.dart';
import '../core/theme/app_theme.dart';
import '../core/storage/token_store.dart';
import '../core/network/api_client.dart';
import 'app_state.dart';
import 'bootstrap.dart';

/// 应用根。
///
/// 依赖从这里**显式**往下传（构造函数注入），不引 provider/riverpod：
/// 本阶段只有 4 个跨页依赖（token、client、appState、repository），
/// 一层构造函数就够；引入容器会让「谁依赖谁」从类型签名上消失。
class DieweiApp extends StatefulWidget {
  const DieweiApp({super.key});

  @override
  State<DieweiApp> createState() => _DieweiAppState();
}

class _DieweiAppState extends State<DieweiApp> {
  late final TokenStore _tokens;
  late final ApiClient _client;
  late final AppState _state;

  @override
  void initState() {
    super.initState();
    _tokens = TokenStore();
    _client = ApiClient(tokenStore: _tokens);
    _state = AppState(client: _client, tokens: _tokens);
    // 服务端判定身份失效时，AppState 负责清 token 并把自身的鉴权态改回未登录；
    // 界面在下一帧据此回到登录页（命令式跳转，不用全局 navigator key）。
    _client.onAuthLost = _state.handleAuthLost;
    _state.bootstrap();
  }

  @override
  void dispose() {
    _client.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: AppConfig.appName,
      debugShowCheckedModeBanner: false,
      theme: AppTheme.light(),
      darkTheme: AppTheme.dark(),
      themeMode: _state.themeMode,
      home: BootstrapView(state: _state),
    );
  }
}
