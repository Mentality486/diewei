/// 应用级常量与端点地址。
///
/// 注意：`apiBaseUrl` 通过 `--dart-define=API_BASE_URL=...` 注入，
/// 不写死在代码里——否则一套二进制只能连一个环境，测试包和正式包就得分叉。
library;

// kIsWeb 在 foundation 里。不能从 material_ui 取：它只
// `export 'package:flutter/widgets.dart'`，而 widgets.dart 对 foundation 是
// `show Brightness, UniqueKey` —— 白名单里没有 kIsWeb，写 `show kIsWeb`
// 会直接报 undefined_shown_name。
import 'package:flutter/foundation.dart' show kIsWeb;

class AppConfig {
  const AppConfig._();

  /// 构建期注入的后端地址（`--dart-define=API_BASE_URL=...`）。
  ///
  /// 通过 dart-define 注入，不写死在代码里——否则一套二进制只能连一个环境，
  /// 测试包和正式包就得分叉。
  static const String _injected = String.fromEnvironment('API_BASE_URL');

  /// 开发态静态服务端口。Web 端默认按「页面在哪台机器上，后端就在同机器 8080」
  /// 推导地址，这样同一个产物在 localhost / 局域网 IP 下都能直接跑。
  static const int _devBackendPort = 8080;
  static const Set<int> _devStaticPorts = {8081, 8082, 5173, 4173};

  /// 后端 API 根地址。
  ///
  /// 解析顺序：
  ///  1. 构建期注入的 `API_BASE_URL`（最高优先级，正式包一律走这条）；
  ///  2. **Web**：取页面自身的 host；若页面跑在开发静态端口（8081/8082/5173/4173），
  ///     把端口换成 8080 指向同机后端，否则用页面同源（生产由 Nginx 同域反代）；
  ///  3. **非 Web**：Android 模拟器回环宿主机 `10.0.2.2`（模拟器里 `localhost`
  ///     指模拟器自己）。真机联调必须用 `--dart-define` 传局域网 IP。
  ///
  /// 第 2 条是补上的：最初 Web 产物没有单独规则，直接落到第 3 条的
  /// `http://10.0.2.2:8080`——浏览器里这个地址不存在，登录必然报「网络异常」，
  /// 而服务端日志一条都没有（请求根本没发出去）。这类错误只会出现在 Web 端，
  /// App 端测试完全覆盖不到。
  static String get apiBaseUrl {
    if (_injected.isNotEmpty) {
      return _injected;
    }
    if (kIsWeb) {
      final base = Uri.base;
      final port = _devStaticPorts.contains(base.port) ? _devBackendPort : base.port;
      return base.replace(port: port, path: '', query: '', fragment: '').toString();
    }
    return 'http://10.0.2.2:$_devBackendPort';
  }

  /// API 版本前缀。与 `docs/04-api/API_SPEC.md` 的 `/api/v1` 对齐。
  static const String apiPrefix = '/api/v1';

  /// 普通请求超时。SSE 流式对话不走这个值（它有自己的空闲超时）。
  static const Duration requestTimeout = Duration(seconds: 30);

  /// 应用显示名（品牌名，不翻译）。
  static const String appName = '迭未';

  /// 当前 App 版本，用于 `POST /devices` 上报与问题排查。
  /// 与 pubspec 的 version 手工保持同步——阶段 5 不引 package_info_plus，
  /// 只为读一个版本号不值当多一个原生插件。
  static const String appVersion = '1.0.0';
}
