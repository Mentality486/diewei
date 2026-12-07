/// 知识库领域模型。
///
/// 对齐 `SpaceView` / `SpaceList` / `DocumentView` / `SearchHitView` /
/// `StorageView` / `PresignView`（`com.diewei.application.knowledge`）。
library;

/// 一个知识空间（`SpaceView`）。
///
/// 空间属于某个 Agent，不属于用户 —— 每个 Agent 的知识库互不可见。
/// 所以所有空间相关请求都必须带 `agentId`，界面上也要一直显示是哪个 Agent 的。
class KnowledgeSpace {
  const KnowledgeSpace({
    required this.id,
    required this.agentId,
    required this.name,
    required this.docCount,
    required this.chunkCount,
    required this.totalBytes,
    required this.status,
    this.description,
    this.createdAt,
  });

  factory KnowledgeSpace.fromJson(Map<String, dynamic> json) => KnowledgeSpace(
        id: _int(json['id']),
        agentId: _int(json['agentId']),
        name: json['name'] as String? ?? '未命名空间',
        docCount: _int(json['docCount']),
        chunkCount: _int(json['chunkCount']),
        totalBytes: _int(json['totalBytes']),
        status: json['status'] as String? ?? 'ACTIVE',
        description: json['description'] as String?,
        createdAt: _time(json['createdAt']),
      );

  final int id;
  final int agentId;
  final String name;
  final int docCount;
  final int chunkCount;
  final int totalBytes;

  /// `ACTIVE` / `DISABLED`。
  final String status;

  final String? description;
  final DateTime? createdAt;
}

/// 空间列表（`SpaceList`，无分页）。
class KnowledgeSpaceList {
  const KnowledgeSpaceList(this.items);

  factory KnowledgeSpaceList.fromJson(Map<String, dynamic> json) =>
      KnowledgeSpaceList(
        (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(KnowledgeSpace.fromJson)
            .toList(growable: false),
      );

  final List<KnowledgeSpace> items;
}

/// 文档解析状态。取值与 `ck_knowledge_document_status` 一致。
enum DocumentStatus {
  pending('PENDING', '等待解析'),
  parsing('PARSING', '正在解析'),
  indexing('INDEXING', '正在建立索引'),
  ready('READY', '可检索'),
  failed('FAILED', '解析失败'),
  deleted('DELETED', '已删除');

  const DocumentStatus(this.wire, this.label);

  final String wire;
  final String label;

  static DocumentStatus fromWire(String? raw) => DocumentStatus.values.firstWhere(
        (s) => s.wire == raw,
        orElse: () => DocumentStatus.pending,
      );

  /// 还在处理中（需要轮询或等通知）。
  bool get isBusy => this == pending || this == parsing || this == indexing;
}

/// 一份知识文档（`DocumentView`）。
class KnowledgeDocument {
  const KnowledgeDocument({
    required this.id,
    required this.spaceId,
    required this.fileName,
    required this.status,
    required this.chunkCount,
    required this.tokenCount,
    this.fileExt,
    this.mimeType,
    this.fileSize,
    this.parseError,
    this.indexedAt,
    this.createdAt,
  });

  factory KnowledgeDocument.fromJson(Map<String, dynamic> json) =>
      KnowledgeDocument(
        id: _int(json['id']),
        spaceId: _int(json['spaceId']),
        fileName: json['fileName'] as String? ?? '未命名文件',
        status: DocumentStatus.fromWire(json['status'] as String?),
        chunkCount: _int(json['chunkCount']),
        tokenCount: _int(json['tokenCount']),
        fileExt: json['fileExt'] as String?,
        mimeType: json['mimeType'] as String?,
        fileSize: _intOrNull(json['fileSize']),
        parseError: json['parseError'] as String?,
        indexedAt: _time(json['indexedAt']),
        createdAt: _time(json['createdAt']),
      );

  final int id;
  final int spaceId;
  final String fileName;
  final DocumentStatus status;
  final int chunkCount;
  final int tokenCount;
  final String? fileExt;
  final String? mimeType;
  final int? fileSize;

  /// 解析失败的原因。**这里可以出现「可能是扫描件」这类猜测**，
  /// 因为它来自解析器自己的判断，不是客户端编的。
  final String? parseError;

  final DateTime? indexedAt;
  final DateTime? createdAt;

  /// 状态一句话说明。失败时带上解析器给的原因。
  String get statusDetail {
    if (status == DocumentStatus.failed) {
      final reason = parseError?.trim();
      return reason != null && reason.isNotEmpty ? reason : '解析失败，可以重试';
    }
    if (status == DocumentStatus.ready) {
      return chunkCount > 0 ? '已切成 $chunkCount 段，可检索' : '可检索';
    }
    return status.label;
  }
}

/// 文档列表（`CursorPage<DocumentView>`）。
class DocumentPage {
  const DocumentPage({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory DocumentPage.fromJson(Map<String, dynamic> json) => DocumentPage(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(KnowledgeDocument.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<KnowledgeDocument> items;
  final bool hasMore;
  final String? nextCursor;
}

/// 一条检索命中（`SearchHitView`）。
class KnowledgeHit {
  const KnowledgeHit({
    required this.chunkId,
    required this.documentId,
    required this.documentName,
    required this.content,
    required this.score,
    this.pageFrom,
    this.pageTo,
    this.headingPath,
  });

  factory KnowledgeHit.fromJson(Map<String, dynamic> json) => KnowledgeHit(
        chunkId: _int(json['chunkId']),
        documentId: _int(json['documentId']),
        documentName: json['documentName'] as String? ?? '',
        content: json['content'] as String? ?? '',
        score: _double(json['score']),
        pageFrom: _intOrNull(json['pageFrom']),
        pageTo: _intOrNull(json['pageTo']),
        headingPath: json['headingPath'] as String?,
      );

  final int chunkId;
  final int documentId;
  final String documentName;
  final String content;
  final double score;
  final int? pageFrom;
  final int? pageTo;

  /// 章节路径，如「第 3 章 > 3.2 付款条件」。
  final String? headingPath;

  /// 出处的可读形式。页码比 chunkId 有用得多。
  String get location {
    final parts = <String>[];
    if (pageFrom != null) {
      parts.add(pageTo != null && pageTo != pageFrom
          ? '第 $pageFrom–$pageTo 页'
          : '第 $pageFrom 页');
    }
    final heading = headingPath?.trim();
    if (heading != null && heading.isNotEmpty) {
      parts.add(heading);
    }
    return parts.isEmpty ? '全文' : parts.join(' · ');
  }

  /// 相关度的定性档位。给用户看 0.73 没有意义。
  String get relevanceLabel {
    if (score >= 0.75) {
      return '高度相关';
    }
    if (score >= 0.5) {
      return '相关';
    }
    return '可能相关';
  }
}

/// 检索结果页（`CursorPage<SearchHitView>`）。
class KnowledgeSearchPage {
  const KnowledgeSearchPage({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory KnowledgeSearchPage.fromJson(Map<String, dynamic> json) =>
      KnowledgeSearchPage(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(KnowledgeHit.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<KnowledgeHit> items;
  final bool hasMore;
  final String? nextCursor;
}

/// 存储用量（`StorageView`）。
class StorageUsage {
  const StorageUsage({
    required this.spaceId,
    required this.spaceName,
    required this.agentId,
    required this.docCount,
    required this.chunkCount,
    required this.totalBytes,
    this.updatedAt,
  });

  factory StorageUsage.fromJson(Map<String, dynamic> json) => StorageUsage(
        spaceId: _int(json['spaceId']),
        spaceName: json['spaceName'] as String? ?? '',
        agentId: _int(json['agentId']),
        docCount: _int(json['docCount']),
        chunkCount: _int(json['chunkCount']),
        totalBytes: _int(json['totalBytes']),
        updatedAt: _time(json['updatedAt']),
      );

  final int spaceId;
  final String spaceName;
  final int agentId;
  final int docCount;
  final int chunkCount;
  final int totalBytes;
  final DateTime? updatedAt;
}

/// 上传预签名（`PresignView`）。
class PresignTicket {
  const PresignTicket({
    required this.documentId,
    required this.uploadUrl,
    required this.expiresIn,
    this.objectKey,
    this.method,
    this.headers = const <String, String>{},
  });

  factory PresignTicket.fromJson(Map<String, dynamic> json) => PresignTicket(
        documentId: _int(json['documentId']),
        uploadUrl: json['uploadUrl'] as String? ?? '',
        expiresIn: _int(json['expiresIn']),
        objectKey: json['objectKey'] as String?,
        method: json['method'] as String?,
        headers: json['headers'] is Map<String, dynamic>
            ? Map<String, String>.from(
                (json['headers'] as Map<String, dynamic>)
                    .map((k, v) => MapEntry(k, '$v')),
              )
            : const <String, String>{},
      );

  final int documentId;

  /// 直传地址（S3 预签名 PUT）。**这个 URL 不能加 Authorization 头**，
  /// 它自己带了签名，多一个头反而会让签名校验失败。
  final String uploadUrl;

  final int expiresIn;
  final String? objectKey;
  final String? method;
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

double _double(Object? raw) {
  if (raw is num) {
    return raw.toDouble();
  }
  if (raw is String) {
    return double.tryParse(raw) ?? 0;
  }
  return 0;
}

DateTime? _time(Object? raw) {
  if (raw is String && raw.isNotEmpty) {
    return DateTime.tryParse(raw);
  }
  return null;
}
