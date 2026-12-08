/// 媒体领域模型。
///
/// 对齐 `MediaPresignRequest` / `MediaPresignResponse` / `MediaDto`
/// / `MediaCompleteRequest`（`com.diewei.application.media`，见
/// `docs/04-api/API_SPEC.md` §15）。图片对话（P-34）走这条链路：
/// 先向后端要预签名 → 把字节 PUT 到对象存储 → 回后端「我传完了」→
/// 拿到 `assetId` 后随消息 `mediaAssetIds` 一起发。
library;

/// 媒体类型。契约里的 `type` 取值。
enum MediaType {
  image('IMAGE'),
  audio('AUDIO'),
  file('FILE');

  const MediaType(this.wire);

  final String wire;
}

/// 媒体状态。取值与 `media_asset.status` 一致。
enum MediaStatus {
  pending('PENDING'),
  uploading('UPLOADING'),
  ready('READY'),
  failed('FAILED'),
  deleted('DELETED');

  const MediaStatus(this.wire);

  final String wire;

  static MediaStatus fromWire(String? raw) => MediaStatus.values.firstWhere(
        (s) => s.wire == raw,
        orElse: () => MediaStatus.pending,
      );

  bool get isReady => this == MediaStatus.ready;
}

/// 一条媒体（`MediaDto`）。
class MediaAsset {
  const MediaAsset({
    required this.id,
    required this.mediaType,
    required this.mimeType,
    required this.fileSize,
    required this.status,
    this.url,
    this.fileName,
    this.width,
    this.height,
    this.durationMs,
    this.expiresAt,
    this.createdAt,
  });

  factory MediaAsset.fromJson(Map<String, dynamic> json) => MediaAsset(
        id: _int(json['id']),
        mediaType: json['mediaType'] as String? ?? 'IMAGE',
        mimeType: json['mimeType'] as String? ?? '',
        fileSize: _int(json['fileSize']),
        status: MediaStatus.fromWire(json['status'] as String?),
        url: json['url'] as String?,
        fileName: json['fileName'] as String?,
        width: _intOrNull(json['width']),
        height: _intOrNull(json['height']),
        durationMs: _intOrNull(json['durationMs']),
        expiresAt: _time(json['expiresAt']),
        createdAt: _time(json['createdAt']),
      );

  final int id;
  final String mediaType;
  final String mimeType;
  final int fileSize;
  final MediaStatus status;

  /// 短期签名访问 URL。**会过期**，不要缓存太久。
  final String? url;
  final String? fileName;
  final int? width;
  final int? height;
  final int? durationMs;
  final DateTime? expiresAt;
  final DateTime? createdAt;
}

/// 上传预签名结果（`MediaPresignResponse`）。
class MediaPresign {
  const MediaPresign({
    required this.assetId,
    required this.uploadUrl,
    required this.expiresIn,
    required this.method,
    this.headers = const <String, String>{},
  });

  factory MediaPresign.fromJson(Map<String, dynamic> json) => MediaPresign(
        assetId: _int(json['assetId']),
        uploadUrl: json['uploadUrl'] as String? ?? '',
        expiresIn: _int(json['expiresIn']),
        method: json['method'] as String? ?? 'PUT',
        headers: json['headers'] is Map<String, dynamic>
            ? Map<String, String>.from(
                (json['headers'] as Map<String, dynamic>)
                    .map((k, v) => MapEntry(k, '$v')),
              )
            : const <String, String>{},
      );

  final int assetId;

  /// 预签名 PUT 地址。**不能加 Authorization 头**——它自带了签名，
  /// 多一个头会让 S3 的签名校验失败（400 SignatureDoesNotMatch）。
  final String uploadUrl;
  final int expiresIn;
  final String method;
  final Map<String, String> headers;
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

int? _intOrNull(Object? raw) {
  if (raw is int) {
    return raw;
  }
  if (raw is num) {
    return raw.toInt();
  }
  return null;
}

DateTime? _time(Object? raw) {
  if (raw is String && raw.isNotEmpty) {
    return DateTime.tryParse(raw);
  }
  return null;
}
