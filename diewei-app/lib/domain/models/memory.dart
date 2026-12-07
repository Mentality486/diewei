/// 记忆领域模型。
///
/// 对齐 `MemoryView` / `PendingMemoryView` / `ConflictView` /
/// `DeletionTaskView` / `MemorySearchHitView`（`com.diewei.application.memory`）。
library;

/// 一条长期记忆（`MemoryView`）。
///
/// **列表里的 `memoryContent` 可能已被服务端替换成占位符**：
/// `is_sensitive=true` 的条目在列表接口里只给类型不回正文（D-096），
/// 要看正文得单独 `GET /memories/{id}`。所以界面上不能假设 `memoryContent`
/// 一定是真内容——`isMasked` 就是判据。
class Memory {
  const Memory({
    required this.id,
    required this.agentId,
    required this.memoryType,
    required this.memoryContent,
    required this.confidence,
    required this.factStatus,
    required this.versionNo,
    this.memoryKey,
    this.layerType,
    this.confirmationStatus,
    this.sourceType,
    this.isLocked = false,
    this.isSensitive = false,
    this.reinforceCount = 0,
    this.lastReinforcedAt,
    this.createdAt,
    this.updatedAt,
  });

  factory Memory.fromJson(Map<String, dynamic> json) => Memory(
        id: _int(json['id']),
        agentId: _int(json['agentId']),
        memoryType: json['memoryType'] as String? ?? 'FACT',
        memoryContent: json['memoryContent'] as String? ?? '',
        confidence: _double(json['confidence']),
        factStatus: json['factStatus'] as String? ?? 'ACTIVE',
        versionNo: _int(json['versionNo']),
        memoryKey: json['memoryKey'] as String?,
        layerType: json['layerType'] as String?,
        confirmationStatus: json['confirmationStatus'] as String?,
        sourceType: json['sourceType'] as String?,
        isLocked: json['isLocked'] == true,
        isSensitive: json['isSensitive'] == true,
        reinforceCount: _int(json['reinforceCount']),
        lastReinforcedAt: _time(json['lastReinforcedAt']),
        createdAt: _time(json['createdAt']),
        updatedAt: _time(json['updatedAt']),
      );

  final int id;
  final int agentId;

  /// `FACT` / `PREFERENCE` / `HABIT` / `RELATION` / `EVENT` / `GOAL`。
  final String memoryType;

  /// 正文。敏感条目在列表里是占位符。
  final String memoryContent;

  /// 0~1。低于用户设定的阈值才需要确认（默认 0.7）。
  final double confidence;

  /// `ACTIVE` / `EXPIRED` / `DELETED` / `SUPERSEDED`。
  final String factStatus;

  final int versionNo;

  /// 槽位键。同类型下同一槽位只保留一条有效记忆（如 `occupation`）。
  final String? memoryKey;

  /// `SHORT_TERM` / `LONG_TERM`。
  final String? layerType;

  /// `CONFIRMED` / `PENDING` / `REJECTED` / `AUTO`。
  final String? confirmationStatus;

  /// `USER_SAID` / `USER_CONFIRMED` / `INFERRED` / `MANUAL`。
  final String? sourceType;

  /// 用户锁定后不会被新信息覆盖。
  final bool isLocked;

  /// 敏感条目：列表里不回正文。
  final bool isSensitive;

  /// 被重复提及的次数。越高说明这条记忆越被反复印证，越不该轻易丢。
  final int reinforceCount;

  final DateTime? lastReinforcedAt;
  final DateTime? createdAt;
  final DateTime? updatedAt;

  /// 列表里的正文是否是占位符。服务端把敏感条目的正文换成了固定文案，
  /// 而正文首字符是「该」字的正常记忆极少，用长度 + 敏感标记一起判更稳。
  bool get isMasked => isSensitive && memoryContent.contains('已隐藏');

  /// 类型的中文名。
  String get typeLabel => switch (memoryType) {
        'FACT' => '事实',
        'PREFERENCE' => '偏好',
        'HABIT' => '习惯',
        'RELATION' => '关系',
        'EVENT' => '事件',
        'GOAL' => '目标',
        _ => '记忆',
      };

  /// 置信度的定性描述。给用户看 0.82 没有意义，但给「较高」又无法比较两条，
  /// 所以两者都给：分档文案 + 悬浮时看具体数值。
  String get confidenceLabel {
    if (confidence >= 0.9) {
      return '很确定';
    }
    if (confidence >= 0.7) {
      return '较确定';
    }
    if (confidence >= 0.5) {
      return '不太确定';
    }
    return '需要确认';
  }
}

/// 一条待确认记忆（`PendingMemoryView`）。
class PendingMemory {
  const PendingMemory({
    required this.memory,
    this.confirmationId,
    this.questionText,
    this.sourceExcerpt,
    this.sourceMessageId,
    this.expiresAt,
  });

  factory PendingMemory.fromJson(Map<String, dynamic> json) => PendingMemory(
        memory: Memory.fromJson(
          json['memory'] is Map<String, dynamic>
              ? json['memory'] as Map<String, dynamic>
              : const {},
        ),
        confirmationId: json['confirmationId'] is int
            ? json['confirmationId'] as int
            : null,
        questionText: json['questionText'] as String?,
        sourceExcerpt: json['sourceExcerpt'] as String?,
        sourceMessageId: json['sourceMessageId'] is int
            ? json['sourceMessageId'] as int
            : null,
        expiresAt: _time(json['expiresAt']),
      );

  final Memory memory;
  final int? confirmationId;

  /// 建议问用户的问题，由抽取时生成（「你最近是不是在换工作？」）。
  final String? questionText;

  /// 从哪句话里抽出来的。**这是用户信任这套系统的关键**：
  /// 没有出处的待确认记忆，用户只能凭感觉点「确认」。
  final String? sourceExcerpt;

  final int? sourceMessageId;
  final DateTime? expiresAt;
}

/// 待确认列表（`PendingMemoryList`）。
class PendingMemoryList {
  const PendingMemoryList(this.items);

  factory PendingMemoryList.fromJson(Map<String, dynamic> json) =>
      PendingMemoryList(
        (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(PendingMemory.fromJson)
            .toList(growable: false),
      );

  final List<PendingMemory> items;
}

/// 冲突的一方（`ConflictSideView`）。
class ConflictSide {
  const ConflictSide({
    required this.memoryId,
    required this.content,
    required this.confidence,
    this.sourceExcerpt,
  });

  factory ConflictSide.fromJson(Map<String, dynamic> json) => ConflictSide(
        memoryId: _int(json['memoryId']),
        content: json['content'] as String? ?? '',
        confidence: _double(json['confidence']),
        sourceExcerpt: json['sourceExcerpt'] as String?,
      );

  /// `0` 表示「还没入库的新说法」（契约约定的哨兵）。
  final int memoryId;
  final String content;
  final double confidence;
  final String? sourceExcerpt;

  bool get isIncoming => memoryId == 0;
}

/// 一条记忆冲突（`ConflictView`）。
class MemoryConflict {
  const MemoryConflict({
    required this.id,
    required this.conflictType,
    required this.existing,
    required this.incoming,
    required this.createdAt,
    this.resolution,
  });

  factory MemoryConflict.fromJson(Map<String, dynamic> json) => MemoryConflict(
        id: _int(json['id']),
        conflictType: json['conflictType'] as String? ?? 'SAME_SLOT',
        existing: ConflictSide.fromJson(
          json['existing'] is Map<String, dynamic>
              ? json['existing'] as Map<String, dynamic>
              : const {},
        ),
        incoming: ConflictSide.fromJson(
          json['incoming'] is Map<String, dynamic>
              ? json['incoming'] as Map<String, dynamic>
              : const {},
        ),
        createdAt: _time(json['createdAt']),
        resolution: json['resolution'] as String?,
      );

  final int id;

  /// `SAME_SLOT` / `NEGATION` / `TEMPORAL`。
  final String conflictType;
  final ConflictSide existing;
  final ConflictSide incoming;
  final DateTime? createdAt;

  /// 裁决结果，未裁决时为 null。
  final String? resolution;

  bool get isResolved => resolution != null;

  String get typeLabel => switch (conflictType) {
        'SAME_SLOT' => '同一个槽位有两种说法',
        'NEGATION' => '前后说法相反',
        'TEMPORAL' => '可能只是时间变了',
        _ => '说法不一致',
      };
}

/// 冲突列表（`ConflictList`）。
class ConflictList {
  const ConflictList(this.items);

  factory ConflictList.fromJson(Map<String, dynamic> json) => ConflictList(
        (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(MemoryConflict.fromJson)
            .toList(growable: false),
      );

  final List<MemoryConflict> items;
}

/// 删除任务（`DeletionTaskView`）。
class DeletionTask {
  const DeletionTask({
    required this.id,
    required this.scopeType,
    required this.status,
    this.deletedMemoryCount,
    this.deletedMessageCount,
    this.deletedVectorCount,
    this.executeAt,
    this.startedAt,
    this.finishedAt,
    this.errorMessage,
  });

  factory DeletionTask.fromJson(Map<String, dynamic> json) => DeletionTask(
        id: _int(json['id']),
        scopeType: json['scopeType'] as String? ?? 'SINGLE_MEMORY',
        status: json['status'] as String? ?? 'PENDING',
        deletedMemoryCount: _intOrNull(json['deletedMemoryCount']),
        deletedMessageCount: _intOrNull(json['deletedMessageCount']),
        deletedVectorCount: _intOrNull(json['deletedVectorCount']),
        executeAt: _time(json['executeAt']),
        startedAt: _time(json['startedAt']),
        finishedAt: _time(json['finishedAt']),
        errorMessage: json['errorMessage'] as String?,
      );

  final int id;

  /// `SINGLE_MEMORY` / `MESSAGE_RANGE` / `FULL_ACCOUNT`。
  final String scopeType;

  /// `PENDING` / `RUNNING` / `SUCCEEDED` / `FAILED`。
  final String status;

  final int? deletedMemoryCount;
  final int? deletedMessageCount;
  final int? deletedVectorCount;
  final DateTime? executeAt;
  final DateTime? startedAt;
  final DateTime? finishedAt;
  final String? errorMessage;

  bool get isDone => status == 'SUCCEEDED';
  bool get isFailed => status == 'FAILED';

  String get statusLabel => switch (status) {
        'PENDING' => '等待执行',
        'RUNNING' => '正在删除',
        'SUCCEEDED' => '已删除',
        'FAILED' => '删除失败',
        _ => status,
      };
}

/// 删除任务列表（`GET /memory-deletion-tasks`，游标分页）。
class DeletionTaskList {
  const DeletionTaskList({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory DeletionTaskList.fromJson(Map<String, dynamic> json) => DeletionTaskList(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(DeletionTask.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<DeletionTask> items;
  final bool hasMore;
  final String? nextCursor;
}

/// 语义检索的一条命中（`MemorySearchHitView`）。
class MemorySearchHit {
  const MemorySearchHit({required this.memory, required this.score});

  factory MemorySearchHit.fromJson(Map<String, dynamic> json) => MemorySearchHit(
        memory: Memory.fromJson(
          json['memory'] is Map<String, dynamic>
              ? json['memory'] as Map<String, dynamic>
              : const {},
        ),
        score: _double(json['score']),
      );

  final Memory memory;
  final double score;
}

/// 检索结果页。
class MemorySearchPage {
  const MemorySearchPage({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory MemorySearchPage.fromJson(Map<String, dynamic> json) =>
      MemorySearchPage(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(MemorySearchHit.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<MemorySearchHit> items;
  final bool hasMore;
  final String? nextCursor;
}

/// 记忆的通用分页响应（`CursorPage<MemoryView>`）。
class MemoryPage {
  const MemoryPage({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory MemoryPage.fromJson(Map<String, dynamic> json) => MemoryPage(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(Memory.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<Memory> items;
  final bool hasMore;
  final String? nextCursor;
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
