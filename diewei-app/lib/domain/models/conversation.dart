/// 会话与消息领域模型。
///
/// 字段对齐 `ConversationView` / `MessageView` / `MessagePartView` /
/// `SendMessageView`（`com.diewei.application.conversation`）。
library;

/// 一个会话（`ConversationView`）。
class Conversation {
  const Conversation({
    required this.id,
    required this.agentId,
    required this.title,
    required this.messageCount,
    required this.lastSeq,
    required this.status,
    this.lastMessageAt,
    this.lastMessagePreview,
    this.archivedAt,
    this.createdAt,
  });

  factory Conversation.fromJson(Map<String, dynamic> json) => Conversation(
        id: _int(json['id']),
        agentId: _int(json['agentId']),
        title: json['title'] as String? ?? '新对话',
        messageCount: _int(json['messageCount']),
        lastSeq: _int(json['lastSeq']),
        status: json['status'] as String? ?? 'ACTIVE',
        lastMessageAt: _time(json['lastMessageAt']),
        lastMessagePreview: json['lastMessagePreview'] as String?,
        archivedAt: _time(json['archivedAt']),
        createdAt: _time(json['createdAt']),
      );

  final int id;
  final int agentId;

  /// 标题在第一条消息落库后由服务端自动生成（截断用户首句），
  /// 用户也可以手动改。所以这里给它兜底值而不是要求非空。
  final String title;
  final int messageCount;

  /// 最后一条消息的 `seq`。用于判断「有没有新消息」和断线补拉。
  final int lastSeq;

  /// `ACTIVE` / `ARCHIVED` / `DELETED`。
  final String status;

  final DateTime? lastMessageAt;
  final String? lastMessagePreview;
  final DateTime? archivedAt;
  final DateTime? createdAt;

  bool get isArchived => status == 'ARCHIVED';

  /// 列表第二行：优先预览正文，没有就退回「N 条消息」。
  String get secondaryText {
    final preview = lastMessagePreview?.trim();
    if (preview != null && preview.isNotEmpty) {
      return preview;
    }
    return messageCount == 0 ? '还没有消息' : '$messageCount 条消息';
  }
}

/// 会话列表（`ConversationListView`，游标分页）。
class ConversationList {
  const ConversationList({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory ConversationList.fromJson(Map<String, dynamic> json) => ConversationList(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(Conversation.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<Conversation> items;
  final bool hasMore;
  final String? nextCursor;
}

/// 消息状态。取值与 `ck_message_status` 一致。
enum MessageStatus {
  pending('PENDING'),
  streaming('STREAMING'),
  completed('COMPLETED'),
  failed('FAILED'),
  cancelled('CANCELLED');

  const MessageStatus(this.wire);

  final String wire;

  static MessageStatus fromWire(String? raw) => MessageStatus.values.firstWhere(
        (s) => s.wire == raw,
        orElse: () => MessageStatus.completed,
      );

  /// 还在生成中（可能继续收 delta）。
  bool get isLive => this == pending || this == streaming;

  /// 已经有终态，不可能再变。
  bool get isTerminal => !isLive;
}

/// 消息的角色。`TOOL` 当前不产出，但库里允许，解析时不能崩。
enum MessageRole {
  user('USER'),
  assistant('ASSISTANT'),
  system('SYSTEM'),
  tool('TOOL');

  const MessageRole(this.wire);

  final String wire;

  static MessageRole fromWire(String? raw) => MessageRole.values.firstWhere(
        (r) => r.wire == raw,
        orElse: () => MessageRole.assistant,
      );

  bool get isUser => this == MessageRole.user;
}

/// 一条消息（`MessageView`）。
class ChatMessage {
  const ChatMessage({
    required this.id,
    required this.conversationId,
    required this.seq,
    required this.role,
    required this.status,
    required this.content,
    this.parts = const [],
    this.modelCode,
    this.promptTokens,
    this.completionTokens,
    this.latencyMs,
    this.errorCode,
    this.createdAt,
    this.finishedAt,
  });

  factory ChatMessage.fromJson(Map<String, dynamic> json) => ChatMessage(
        id: _int(json['id']),
        conversationId: _int(json['conversationId']),
        seq: _int(json['seq']),
        role: MessageRole.fromWire(json['role'] as String?),
        status: MessageStatus.fromWire(json['status'] as String?),
        content: json['content'] as String? ?? '',
        parts: (json['parts'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(MessagePart.fromJson)
            .toList(growable: false),
        modelCode: json['modelCode'] as String?,
        promptTokens: _intOrNull(json['promptTokens']),
        completionTokens: _intOrNull(json['completionTokens']),
        latencyMs: _intOrNull(json['latencyMs']),
        errorCode: json['errorCode'] as String?,
        createdAt: _time(json['createdAt']),
        finishedAt: _time(json['finishedAt']),
      );

  /// 本地乐观插入的占位消息。id 用负数，`seq` 用 0——
  /// 真实消息的 id 与 seq 都由数据库生成且必定为正，不会撞。
  factory ChatMessage.optimistic({
    required int conversationId,
    required String content,
    required MessageRole role,
    required DateTime createdAt,
  }) =>
      ChatMessage(
        id: -DateTime.now().microsecondsSinceEpoch,
        conversationId: conversationId,
        seq: 0,
        role: role,
        status: MessageStatus.pending,
        content: content,
        createdAt: createdAt,
      );

  final int id;
  final int conversationId;

  /// 会话内单调递增的序号。用于排序、断点续传与「按 seq 拉一页」。
  final int seq;

  final MessageRole role;
  final MessageStatus status;

  /// 正文。流式过程中这里是**已收到的全部增量拼起来的**，不是单次增量。
  final String content;

  /// 多段内容（文本 / 图片 / 引用）。**当前后端只在消息含媒体时才产出**，
  /// 纯文本消息 `parts` 为空，正文要看 `content`。
  final List<MessagePart> parts;

  final String? modelCode;
  final int? promptTokens;
  final int? completionTokens;
  final int? latencyMs;

  /// 失败时的错误码。客户端按 `ErrorCodes` 分支处理，
  /// 不认识的码展示 `content`（服务端已写入可读文案）。
  final String? errorCode;

  final DateTime? createdAt;
  final DateTime? finishedAt;

  bool get isUser => role.isUser;
  bool get isLive => status.isLive;
  bool get isFailed => status == MessageStatus.failed;
  bool get isCancelled => status == MessageStatus.cancelled;

  /// 是否已经在本地插了乐观占位（id 为负）。
  bool get isOptimistic => id < 0;

  /// 是否是一条「空回复」——失败或取消且没有任何正文。
  /// 界面对这种消息要显示状态提示，而不是一个空白气泡。
  bool get isBlank => content.trim().isEmpty;

  ChatMessage copyWith({
    int? id,
    int? seq,
    MessageStatus? status,
    String? content,
    String? modelCode,
    int? promptTokens,
    int? completionTokens,
    int? latencyMs,
    String? errorCode,
    DateTime? finishedAt,
  }) =>
      ChatMessage(
        id: id ?? this.id,
        conversationId: conversationId,
        seq: seq ?? this.seq,
        role: role,
        status: status ?? this.status,
        content: content ?? this.content,
        parts: parts,
        modelCode: modelCode ?? this.modelCode,
        promptTokens: promptTokens ?? this.promptTokens,
        completionTokens: completionTokens ?? this.completionTokens,
        latencyMs: latencyMs ?? this.latencyMs,
        errorCode: errorCode ?? this.errorCode,
        createdAt: createdAt,
        finishedAt: finishedAt ?? this.finishedAt,
      );

  /// 追加流式增量。**返回新对象而不是原地拼接**——`ListView` 靠 `==` 判断要不要重建，
  /// 原地改字段会让界面停在旧内容上。
  ChatMessage appendDelta(String delta, {int? newId, int? newSeq}) => copyWith(
        id: newId,
        seq: newSeq,
        content: content + delta,
        status: MessageStatus.streaming,
      );
}

/// 消息的一段内容（`MessagePartView`）。
class MessagePart {
  const MessagePart({
    required this.partIndex,
    required this.partType,
    this.text,
    this.mediaId,
    this.mediaUrl,
    this.metadata,
  });

  factory MessagePart.fromJson(Map<String, dynamic> json) => MessagePart(
        partIndex: _int(json['partIndex']),
        partType: json['partType'] as String? ?? 'TEXT',
        text: json['text'] as String?,
        mediaId: _intOrNull(json['mediaId']),
        mediaUrl: json['mediaUrl'] as String?,
        metadata: json['metadata'] is Map<String, dynamic>
            ? json['metadata'] as Map<String, dynamic>
            : null,
      );

  final int partIndex;

  /// `TEXT` / `IMAGE` / `CITATION`。
  final String partType;
  final String? text;
  final int? mediaId;
  final String? mediaUrl;
  final Map<String, dynamic>? metadata;

  bool get isImage => partType == 'IMAGE';
  bool get isText => partType == 'TEXT';
}

/// 一页消息（`MessageListView`）。
class MessageList {
  const MessageList({
    required this.items,
    required this.hasMore,
    this.nextCursor,
  });

  factory MessageList.fromJson(Map<String, dynamic> json) => MessageList(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(ChatMessage.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
        nextCursor: json['nextCursor'] as String?,
      );

  final List<ChatMessage> items;
  final bool hasMore;
  final String? nextCursor;
}

/// 发送消息的返回（`SendMessageView`）。
///
/// 服务端在收到消息时就建好了助手消息占位行并预扣额度，所以这里能立刻拿到
/// `assistantMessageId`——流式过程中客户端要靠它来定位「往哪条消息里追加」。
class SendResult {
  const SendResult({
    required this.messageId,
    required this.seq,
    required this.assistantMessageId,
    this.streamTicket,
    this.streamUrl,
    this.estimatedCost,
    this.quotaBalanceAfter,
  });

  factory SendResult.fromJson(Map<String, dynamic> json) => SendResult(
        messageId: _int(json['messageId']),
        seq: _int(json['seq']),
        assistantMessageId: _int(json['assistantMessageId']),
        streamTicket: json['streamTicket'] as String?,
        streamUrl: json['streamUrl'] as String?,
        estimatedCost: _intOrNull(json['estimatedCost']),
        quotaBalanceAfter: _intOrNull(json['quotaBalanceAfter']),
      );

  /// **用户消息**的 id。名字容易误读成助手消息，注释强调一次。
  final int messageId;
  final int seq;

  /// 助手消息占位行的 id。
  final int assistantMessageId;

  /// 一次性流式票据（5 分钟有效、核销即失效）。为 null 表示本次不是流式。
  final String? streamTicket;

  /// 服务端给的流地址（可能带查询串）。
  final String? streamUrl;

  final int? estimatedCost;
  final int? quotaBalanceAfter;
}

/// 流式流里的终态。
enum FinishReason {
  stop('stop'),
  length('length'),
  cancelled('cancelled'),
  error('error');

  const FinishReason(this.wire);

  final String wire;

  static FinishReason fromWire(String? raw) => FinishReason.values.firstWhere(
        (r) => r.wire == raw,
        orElse: () => FinishReason.stop,
      );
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
