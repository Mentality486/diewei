import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:http/http.dart' as http;

import '../config/app_config.dart';
import '../error/api_exception.dart';
import '../storage/token_store.dart';

/// 单飞刷新：同一时刻只允许一次 refresh 在飞。
///
/// 意义：App 冷启动时可能并发发 3 个请求，access 恰好过期 → 3 个 401 →
/// 3 次 refresh。而 refresh 是**轮换制**（ROTATED）：第 1 次成功把 refresh 换成新的，
/// 第 2、3 次拿旧 refresh 去换会被服务端判为重放（1107）并**吊销该设备全部会话**。
/// 也就是说没有单飞的话，一次冷启动就能把用户踢下线。
class _RefreshGate {
  Completer<bool>? _inFlight;

  Future<bool> run(Future<bool> Function() task) {
    final existing = _inFlight;
    if (existing != null) {
      return existing.future;
    }
    final completer = Completer<bool>();
    _inFlight = completer;
    task().then((ok) {
      _inFlight = null;
      completer.complete(ok);
    }).catchError((Object _) {
      _inFlight = null;
      completer.complete(false);
    });
    return completer.future;
  }
}

/// HTTP 客户端。
///
/// 职责边界：只做「发请求 / 解响应 / 映射错误 / 处理 401 刷新」。
/// 不做业务判断，也不解析具体 DTO——DTO 解析在各 repository 里，
/// 这样后端加字段时只需改一处。
class ApiClient {
  ApiClient({
    required TokenStore tokenStore,
    http.Client? httpClient,
    String? baseUrl,
  })  : _tokens = tokenStore,
        _http = httpClient ?? http.Client(),
        _baseUrl = baseUrl ?? AppConfig.apiBaseUrl;

  final TokenStore _tokens;
  final http.Client _http;
  final String _baseUrl;
  final _RefreshGate _refreshGate = _RefreshGate();

  /// 身份被服务端判定失效时的回调（由 AppBootstrap 注册，跳登录页）。
  ///
  /// 用回调而不是直接持有 router：core 层不该知道 UI 层的路由表。
  void Function()? onAuthLost;

  Uri _uri(String path, [Map<String, String>? query]) {
    final base = '$_baseUrl${AppConfig.apiPrefix}$path';
    final uri = Uri.parse(base);
    if (query == null || query.isEmpty) {
      return uri;
    }
    return uri.replace(queryParameters: query);
  }

  Future<Map<String, String>> _headers({bool withAuth = true}) async {
    final headers = <String, String>{
      'Content-Type': 'application/json',
      'Accept': 'application/json',
    };
    if (withAuth) {
      final token = await _tokens.readAccessToken();
      if (token != null && token.isNotEmpty) {
        headers['Authorization'] = 'Bearer $token';
      }
    }
    return headers;
  }

  // ---------------------------------------------------------------- 公开方法

  Future<Map<String, dynamic>> get(
    String path, {
    Map<String, String>? query,
  }) =>
      _send('GET', path, query: query);

  Future<Map<String, dynamic>> post(
    String path, {
    Object? body,
    Map<String, String>? headers,
    bool withAuth = true,
  }) =>
      _send('POST', path, body: body, extraHeaders: headers, withAuth: withAuth);

  Future<Map<String, dynamic>> put(String path, {Object? body}) =>
      _send('PUT', path, body: body);

  Future<Map<String, dynamic>> patch(String path, {Object? body}) =>
      _send('PATCH', path, body: body);

  Future<Map<String, dynamic>> delete(String path) => _send('DELETE', path);

  /// 把字节 **PUT 到一个预签名对象存储地址**（S3/MinIO 直传）。
  ///
  /// 它和 `put()` 是两件不同的事：
  ///   * 目标不是我们的 `/api/v1` 后端，而是 `uploadUrl` 里那段带签名的完整地址；
  ///   * **绝不能带 Authorization 头**——签名已经在 URL 的 query 里了，
  ///     多一个 Authorization 会让 S3 判 `SignatureDoesNotMatch`（400）；
  ///   * 成功时对象存储可能返回 200 或 204，都没有我们的 `ApiResponse` 包裹，
  ///     所以这里只看状态码，不 `_decode`。返回响应头里的 `ETag`（去两侧引号，
  ///     取不到则空串）——上传后续的 `complete` 用得上。
  ///
  /// 失败分两类，调用方需要区分：网络层抛 `network`；4xx/5xx 抛带状态码的
  /// `ApiException`（重新 presign 往往能修掉过期的 403）。
  Future<String> putBytes(
    String uploadUrl,
    List<int> bytes, {
    Map<String, String> headers = const {},
  }) async {
    final uri = Uri.tryParse(uploadUrl);
    if (uri == null || !uri.hasScheme) {
      throw ApiException.malformed('上传地址无效');
    }
    // 只放调用方给的签名头（通常是 Content-Type），绝不注入 Authorization。
    final requestHeaders = <String, String>{
      'Content-Type': 'application/octet-stream',
      ...headers,
    }
      ..remove('Authorization');
    http.Response response;
    try {
      response = await _http
          .put(uri, headers: requestHeaders, body: bytes)
          .timeout(AppConfig.requestTimeout);
    } on SocketException {
      throw ApiException.network('上传失败：网络不可用');
    } on TimeoutException {
      throw ApiException.network('上传超时，请重试');
    } on http.ClientException {
      throw ApiException.network('上传失败：网络异常');
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw ApiException(
        code: '',
        message: '对象存储拒绝上传（HTTP ${response.statusCode}），'
            '可能预签名已过期，请重试',
        httpStatus: response.statusCode,
      );
    }
    // S3 的 ETag 形如 `"abc123"`（带双引号），去掉引号再交给后端。
    final etag = response.headers['etag'] ?? response.headers['ETag'] ?? '';
    return etag.replaceAll('"', '').trim();
  }

  // ---------------------------------------------------------------- 内部实现

  Future<Map<String, dynamic>> _send(
    String method,
    String path, {
    Map<String, String>? query,
    Object? body,
    Map<String, String>? extraHeaders,
    bool withAuth = true,
    bool allowRefresh = true,
  }) async {
    final uri = _uri(path, query);
    final headers = await _headers(withAuth: withAuth);
    if (extraHeaders != null) {
      headers.addAll(extraHeaders);
    }

    http.Response response;
    try {
      response = await _dispatch(method, uri, headers, body);
    } on SocketException {
      throw ApiException.network('网络不可用，请检查连接');
    } on TimeoutException {
      throw ApiException.network('请求超时，请稍后重试');
    } on http.ClientException {
      throw ApiException.network('网络异常，请稍后重试');
    }

    // 401 且允许刷新：单飞刷新一次后重放。**只重放一次**——
    // 刷新后仍 401 说明凭据真的无效，再刷就是死循环。
    if (response.statusCode == 401 && allowRefresh && withAuth) {
      final ok = await _refreshGate.run(_refresh);
      if (ok) {
        return _send(
          method,
          path,
          query: query,
          body: body,
          extraHeaders: extraHeaders,
          withAuth: withAuth,
          allowRefresh: false,
        );
      }
      onAuthLost?.call();
    }

    return _decode(response);
  }

  Future<http.Response> _dispatch(
    String method,
    Uri uri,
    Map<String, String> headers,
    Object? body,
  ) {
    final encoded = body == null ? null : jsonEncode(body);
    switch (method) {
      case 'GET':
        return _http.get(uri, headers: headers).timeout(AppConfig.requestTimeout);
      case 'POST':
        return _http
            .post(uri, headers: headers, body: encoded)
            .timeout(AppConfig.requestTimeout);
      case 'PUT':
        return _http
            .put(uri, headers: headers, body: encoded)
            .timeout(AppConfig.requestTimeout);
      case 'PATCH':
        return _http
            .patch(uri, headers: headers, body: encoded)
            .timeout(AppConfig.requestTimeout);
      case 'DELETE':
        return _http
            .delete(uri, headers: headers, body: encoded)
            .timeout(AppConfig.requestTimeout);
      default:
        throw ArgumentError('不支持的方法：$method');
    }
  }

  /// 解包 `ApiResponse<T>`。
  ///
  /// 约定：HTTP 层错误（4xx/5xx）也带同一个响应体结构，所以这里只看 body 的 `code`。
  /// 若 body 不是预期结构，按 malformed 抛出——不猜、不返回 null。
  Map<String, dynamic> _decode(http.Response response) {
    final text = utf8.decode(response.bodyBytes);
    if (text.isEmpty) {
      if (response.statusCode >= 200 && response.statusCode < 300) {
        return const <String, dynamic>{};
      }
      throw ApiException(
        code: '',
        message: '服务无响应（HTTP ${response.statusCode}）',
        httpStatus: response.statusCode,
      );
    }

    Map<String, dynamic> parsed;
    try {
      final raw = jsonDecode(text);
      if (raw is! Map<String, dynamic>) {
        throw ApiException.malformed('响应不是 JSON 对象');
      }
      parsed = raw;
    } on FormatException catch (e) {
      // 网关错误页（HTML）会落到这里。把状态码带上，便于区分 502/504。
      throw ApiException.malformed('HTTP ${response.statusCode} ${e.message}');
    }

    final code = parsed['code'];
    final message = parsed['message'];
    final requestId = parsed['requestId'];

    if (code is! String) {
      throw ApiException.malformed('响应缺少 code 字段');
    }

    if (code != ErrorCodes.ok) {
      throw ApiException(
        code: code,
        message: message is String && message.isNotEmpty ? message : '请求失败',
        httpStatus: response.statusCode,
        requestId: requestId is String ? requestId : null,
        retryable: parsed['retryable'] == true,
        data: parsed['data'],
      );
    }

    final data = parsed['data'];
    return data is Map<String, dynamic> ? data : const <String, dynamic>{};
  }

  /// 用 refresh token 换新的一对令牌。成功返回 true。
  ///
  /// 失败时**必须**清本地凭据：继续留着过期的 refresh 只会让每个请求都先撞 401、
  /// 再撞一次失败的 refresh，每个页面各自弹一次错误。
  Future<bool> _refresh() async {
    final refresh = await _tokens.readRefreshToken();
    if (refresh == null || refresh.isEmpty) {
      return false;
    }
    try {
      final response = await _http
          .post(
            _uri('/auth/refresh'),
            headers: const {
              'Content-Type': 'application/json',
              'Accept': 'application/json',
            },
            body: jsonEncode({'refreshToken': refresh}),
          )
          .timeout(AppConfig.requestTimeout);

      if (response.statusCode < 200 || response.statusCode >= 300) {
        await _tokens.clear();
        return false;
      }

      final body = jsonDecode(utf8.decode(response.bodyBytes));
      if (body is! Map<String, dynamic> || body['code'] != ErrorCodes.ok) {
        await _tokens.clear();
        return false;
      }
      final data = body['data'];
      if (data is! Map<String, dynamic>) {
        await _tokens.clear();
        return false;
      }
      final access = data['accessToken'];
      final newRefresh = data['refreshToken'];
      if (access is! String || newRefresh is! String) {
        await _tokens.clear();
        return false;
      }
      await _tokens.saveRotated(access: access, refresh: newRefresh);
      return true;
    } on SocketException {
      // 网络问题不等于凭据失效——**不清凭据**，让用户重试即可。
      // 这条区分很关键：地铁里断网一次就把用户登出，是最招人烦的体验之一。
      return false;
    } on TimeoutException {
      return false;
    } on FormatException {
      await _tokens.clear();
      return false;
    }
  }

  void dispose() => _http.close();
}
