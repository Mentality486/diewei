import 'dart:convert';

/// 后端统一错误码。
///
/// 与 `docs/04-api/ERROR_CODES.md` 对齐；这里**只放 App 需要分支处理的**，
/// 不做全量镜像——全量镜像意味着后端加一个码就要改两处，且没人会记得改。
/// 其余错误统一按「展示后端给的 message」处理。
///
/// 判定原则：**按 code 分支，不按 message 分支**。文案会改，码不会。
class ErrorCodes {
  const ErrorCodes._();

  // ---- 通用 ----
  static const String ok = '0';
  static const String invalidParam = '1001';
  static const String unauthenticated = '1002';
  static const String forbidden = '1003';
  static const String notFound = '1004';
  static const String rateLimited = '1005';
  static const String conflict = '1006';
  static const String internalError = '1007';
  static const String serviceUnavailable = '1008';

  // ---- 认证 ----
  static const String invalidCredentials = '1103';
  static const String accountLocked = '1104';
  static const String emailNotVerified = '1105';
  /// refresh token 过期——必须回登录页，不能静默重试。
  static const String refreshTokenExpired = '1106';
  /// refresh token 重放——该 device 全部会话已被服务端吊销，必须回登录页。
  static const String refreshTokenReused = '1107';
  /// 账号处于待注销状态，拒绝登录。
  static const String accountPendingDeletion = '1113';

  // ---- 会话 ----
  static const String streamTicketInvalid = '1304';
  static const String streamTicketExpired = '1305';
  static const String streamAlreadyActive = '1306';

  // ---- 模型 ----
  static const String modelGatewayTimeout = '1603';
  static const String modelUpstreamError = '1606';

  // ---- 额度 ----
  static const String quotaInsufficient = '1702';
  static const String quotaExhausted = '1703';

  /// 这些码代表「身份已失效」，App 必须清凭据并回登录页。
  static const Set<String> authFatal = {
    unauthenticated,
    refreshTokenExpired,
    refreshTokenReused,
  };
}

/// 业务错误。所有非 0 的 `code` 都转成它，由上层决定怎么呈现。
///
/// 字段 `retryable` 来自后端（`ErrorCode.retryable()`），但它不是「可以无限重试」，
/// 而是「重试有意义」——具体退避由调用方决定。
class ApiException implements Exception {
  const ApiException({
    required this.code,
    required this.message,
    this.httpStatus,
    this.requestId,
    this.retryable = false,
    this.data,
  });

  final String code;
  final String message;
  final int? httpStatus;
  final String? requestId;
  final bool retryable;
  final Object? data;

  /// 身份失效：调用方应清 token 并跳登录，而不是提示「操作失败」。
  bool get isAuthFatal => ErrorCodes.authFatal.contains(code);

  /// 网络层失败（连不上、超时、响应不是 JSON）。
  ///
  /// 判据是「没有 HTTP 状态码且 code 为空」——服务端只要回了响应，
  /// 就一定带着状态码和业务码；两者都缺只可能是请求根本没到达或回包不可解析。
  /// 用它来决定错误态该说「连不上服务器」还是「出了点问题」。
  bool get isNetwork => httpStatus == null && code.isEmpty;

  /// 网络层失败（连不上、超时）。code 用空串而非编一个后端不存在的码，
  /// 避免上层把网络故障误判成业务错误。
  factory ApiException.network(String message, {String? requestId}) =>
      ApiException(
        code: '',
        message: message,
        requestId: requestId,
      );

  /// 响应体不是合法 JSON 或结构与约定不符。
  factory ApiException.malformed(String detail) => ApiException(
        code: '',
        message: '服务返回格式异常：$detail',
      );

  @override
  String toString() =>
      'ApiException(code=$code, http=$httpStatus, message=$message)';

  /// 用于展示给用户的短文案。带上 requestId 便于用户报障时对齐后端日志。
  String toDisplayString() {
    if (requestId == null || requestId!.isEmpty) {
      return message;
    }
    return '$message（请求号 $requestId）';
  }
}

/// JSON 便捷读取。缺字段时抛出 [ApiException.malformed] 而不是 TypeError——
/// 让「后端改了字段名」这件事在 UI 上表现为可读的错误，而不是一个红色崩溃屏。
extension JsonRead on Map<String, dynamic> {
  T require<T>(String key) {
    final v = this[key];
    if (v is T) {
      return v;
    }
    throw ApiException.malformed('字段 $key 缺失或类型不符');
  }

  T? optional<T>(String key) {
    final v = this[key];
    return v is T ? v : null;
  }

  /// 布尔字段，缺省 `false`。后端可能省掉 false 字段（`non_null` 序列化），
  /// 缺字段等价于 false，不该当错误。
  bool boolOr(String key, {bool fallback = false}) {
    final v = this[key];
    return v is bool ? v : fallback;
  }

  /// 安全转成 `Map<String, dynamic>`，`null` 返回空表。
  static Map<String, dynamic> asMap(Object? raw) {
    if (raw is Map<String, dynamic>) {
      return raw;
    }
    if (raw is String && raw.isNotEmpty) {
      final decoded = jsonDecode(raw);
      if (decoded is Map<String, dynamic>) {
        return decoded;
      }
    }
    return const <String, dynamic>{};
  }
}
