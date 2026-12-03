/// 应用级常量与端点地址。
///
/// 注意：`apiBaseUrl` 通过 `--dart-define=API_BASE_URL=...` 注入，
/// 不写死在代码里——否则一套二进制只能连一个环境，测试包和正式包就得分叉。
library;

class AppConfig {
  const AppConfig._();

  /// 后端 API 根地址。
  ///
  /// 缺省值指向 Android 模拟器回环宿主机（10.0.2.2），因为 `localhost`
  /// 在模拟器里指模拟器自己。真机联调时用 `--dart-define` 传局域网 IP。
  static const String apiBaseUrl = String.fromEnvironment(
    'API_BASE_URL',
    defaultValue: 'http://10.0.2.2:8080',
  );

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
