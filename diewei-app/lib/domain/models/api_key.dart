/// 用户自带 Key（BYOK）的模型。
///
/// 对齐 `ApiKeyService.ApiKeyView` / `ApiKeyTestResult`
/// （`com.diewei.application.chat.ApiKeyService`）。
library;

/// 一个已保存的 Key。
///
/// **永远拿不到明文**：后端只回 `****` + 后四位，库里存的是 AES-GCM 密文。
/// 所以界面上也不能提供「查看」按钮——那个按钮点了只能报错。
class ApiKeyEntry {
  const ApiKeyEntry({
    required this.id,
    required this.providerCode,
    required this.masked,
    required this.status,
    this.keyAlias,
    this.lastVerifiedAt,
    this.verifyError,
    this.createdAt,
  });

  factory ApiKeyEntry.fromJson(Map<String, dynamic> json) => ApiKeyEntry(
        id: _int(json['id']),
        providerCode: json['providerCode'] as String? ?? '',
        masked: json['masked'] as String? ?? '****',
        status: json['status'] as String? ?? 'UNVERIFIED',
        keyAlias: json['keyAlias'] as String?,
        lastVerifiedAt: _time(json['lastVerifiedAt']),
        verifyError: json['verifyError'] as String?,
        createdAt: _time(json['createdAt']),
      );

  final int id;
  final String providerCode;

  /// `****abcd`。库里只有后四位，前端拼不出更多。
  final String masked;

  /// `UNVERIFIED` / `VERIFIED` / `INVALID`。
  /// 测试时的 `UNREACHABLE` **不会**写进库（网络抖动不代表 Key 坏了）,
  /// 所以列表里永远不会有这个值。
  final String status;

  final String? keyAlias;
  final DateTime? lastVerifiedAt;

  /// 上次验证失败的原因（已截断到 200 字）。
  final String? verifyError;

  final DateTime? createdAt;

  String get statusLabel => switch (status) {
        'VERIFIED' => '已验证',
        'INVALID' => '不可用',
        _ => '未验证',
      };

  bool get isVerified => status == 'VERIFIED';
  bool get isInvalid => status == 'INVALID';

  /// 列表标题：优先别名，退回供应商名 + 掩码。
  String get title {
    final alias = keyAlias?.trim();
    if (alias != null && alias.isNotEmpty) {
      return alias;
    }
    return '$providerCode $masked';
  }
}

/// `GET /api-keys` 的响应。后端返回的是裸 Map（`{items: [...]}`），
/// 这里做一次防御性解析：`items` 缺失时给空列表而不是抛异常。
class ApiKeyList {
  const ApiKeyList(this.items);

  factory ApiKeyList.fromJson(Object? json) {
    if (json is Map<String, dynamic>) {
      final raw = json['items'];
      if (raw is List) {
        return ApiKeyList(raw
            .whereType<Map<String, dynamic>>()
            .map(ApiKeyEntry.fromJson)
            .toList(growable: false));
      }
    }
    if (json is List) {
      return ApiKeyList(json
          .whereType<Map<String, dynamic>>()
          .map(ApiKeyEntry.fromJson)
          .toList(growable: false));
    }
    return const ApiKeyList([]);
  }

  final List<ApiKeyEntry> items;
}

/// 连通性测试的结果（`ApiKeyTestResult`）。
class ApiKeyTestResult {
  const ApiKeyTestResult({
    required this.status,
    this.latencyMs,
    this.models = const [],
    this.message,
  });

  factory ApiKeyTestResult.fromJson(Map<String, dynamic> json) => ApiKeyTestResult(
        status: json['status'] as String? ?? 'UNREACHABLE',
        latencyMs: json['latencyMs'] is int ? json['latencyMs'] as int : null,
        models: (json['models'] as List<dynamic>? ?? const [])
            .whereType<String>()
            .toList(growable: false),
        message: json['message'] as String?,
      );

  /// `VERIFIED` / `INVALID` / `UNREACHABLE`。**第三种不改库里的状态**。
  final String status;
  final int? latencyMs;

  /// 上游 `/models` 返回的模型 id 列表。可以用来提示「这把钥匙能用哪些模型」。
  final List<String> models;

  final String? message;

  bool get ok => status == 'VERIFIED';

  /// 结果的一句话说明。
  String get detail {
    final note = message?.trim();
    switch (status) {
      case 'VERIFIED':
        final count = models.length;
        return count > 0 ? '连接正常，可用 $count 个模型' : '连接正常';
      case 'INVALID':
        return note != null && note.isNotEmpty ? note : 'Key 无效或已被供应商收回';
      default:
        return note != null && note.isNotEmpty
            ? '连接不上上游：$note'
            : '连接不上上游，可能是网络问题，请稍后再试';
    }
  }
}

int _int(Object? raw) {
  if (raw is int) {
    return raw;
  }
  if (raw is num) {
    return raw.toInt();
  }
  if (raw is String) {
    return int.tryParse(raw) ?? 0;
  }
  return 0;
}

DateTime? _time(Object? raw) {
  if (raw is String && raw.isNotEmpty) {
    return DateTime.tryParse(raw);
  }
  return null;
}
