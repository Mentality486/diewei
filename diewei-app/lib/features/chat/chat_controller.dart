/// 对话页的状态与流式编排。
///
/// 这一层是**唯一**知道「怎么把一条消息变成一串 delta」的地方：
/// repository 只管发请求，`SseClient` 只管读事件，粘合与状态收敛都在这里。
library;

import 'dart:async';
import 'dart:math';

import 'package:material_ui/material_ui.dart';

import '../../core/error/api_exception.dart';
import '../../core/network/sse_client.dart';
import '../../data/repositories/conversation_repository.dart';
import '../../domain/models/agent.dart';
import '../../domain/models/conversation.dart';

/// 对话页的可变状态。
///
/// 用 `ChangeNotifier` 而不是引 provider/riverpod：整个 App 只有这一处需要
/// 跨 widget 共享的可变状态（AppState 那层更外层），引一套状态管理框架
/// 会为 200 行代码拖进一整个生态。
class ChatController extends ChangeNotifier {
  ChatController({
    required this.conversations,
    required this.sse,
    required this.agent,
  });

  final ConversationRepository conversations;
  final SseClient sse;
  final Agent agent;

  // ── 会话列表 ────────────────────────────────────────────────
  List<Conversation> _sessions = const [];
  List<Conversation> get sessions => _sessions;

  bool _loadingSessions = true;
  bool get loadingSessions => _loadingSessions;

  Object? _sessionsError;
  Object? get sessionsError => _sessionsError;

  // ── 当前会话 ────────────────────────────────────────────────
  Conversation? _current;
  Conversation? get current => _current;

  List<ChatMessage> _messages = const [];
  List<ChatMessage> get messages => _messages;

  bool _loadingMessages = false;
  bool get loadingMessages => _loadingMessages;

  Object? _messagesError;
  Object? get messagesError => _messagesError;

  // ── 流式 ────────────────────────────────────────────────────
  bool _sending = false;
  bool get sending => _sending;

  /// 正在生成的那条助手消息 id（负数是本地占位）。
  int? _streamingId;
  int? get streamingId => _streamingId;

  String? _streamError;
  String? get streamError => _streamError;

  SseConnection? _connection;
  StreamSubscription<SseEvent>? _subscription;

  /// 当前回合的幂等键。
  ///
  /// **同一条用户消息的重发必须复用**——换一个键后端会当成两条新消息，
  /// 各预扣一份额度。所以它存在控制器里，重试时读它而不是重新生成。
  String? _turnKey;

  bool _disposed = false;

  @override
  void dispose() {
    _disposed = true;
    _subscription?.cancel();
    _connection?.close();
    super.dispose();
  }

  void _notify() {
    if (!_disposed) {
      notifyListeners();
    }
  }

  // ── 会话 ────────────────────────────────────────────────────

  Future<void> loadSessions({bool archived = false}) async {
    _loadingSessions = true;
    _sessionsError = null;
    _notify();
    try {
      final page = await conversations.list(agentId: agent.id, archived: archived);
      _sessions = page.items;
    } on ApiException catch (e) {
      _sessionsError = e;
    } finally {
      _loadingSessions = false;
      _notify();
    }
  }

  Future<Conversation?> createSession({String? title}) async {
    try {
      final created = await conversations.create(agentId: agent.id, title: title);
      final conv = created;
      _sessions = <Conversation>[conv, ..._sessions];
      _current = conv;
      _messages = const [];
      _messagesError = null;
      _notify();
      return conv;
    } on ApiException catch (e) {
      _sessionsError = e;
      _notify();
      return null;
    }
  }

  Future<void> openSession(Conversation conv) async {
    if (_current?.id == conv.id) {
      return;
    }
    await _cancelStream(silent: true);
    _current = conv;
    _messages = const [];
    _messagesError = null;
    _loadingMessages = true;
    _notify();
    try {
      final page = await conversations.messages(conv.id, order: 'asc', limit: 50);
      _messages = page.items;
    } on ApiException catch (e) {
      _messagesError = e;
    } finally {
      _loadingMessages = false;
      _notify();
    }
  }

  void closeSession() {
    _cancelStream(silent: true);
    _current = null;
    _messages = const [];
    _notify();
  }

  Future<void> renameSession(Conversation conv, String title) async {
    try {
      final updated = await conversations.rename(conv.id, title) ;
      _replaceSession(updated);
      if (_current?.id == updated.id) {
        _current = updated;
      }
      _notify();
    } on ApiException catch (e) {
      _sessionsError = e;
      _notify();
    }
  }

  Future<void> archiveSession(Conversation conv) async {
    try {
      await conversations.archive(conv.id);
      _sessions = _sessions.where((s) => s.id != conv.id).toList(growable: false);
      if (_current?.id == conv.id) {
        _current = null;
        _messages = const [];
      }
      _notify();
    } on ApiException catch (e) {
      _sessionsError = e;
      _notify();
    }
  }

  Future<void> deleteSession(Conversation conv, {String mode = 'soft'}) async {
    try {
      await conversations.delete(conv.id, mode: mode);
      _sessions = _sessions.where((s) => s.id != conv.id).toList(growable: false);
      if (_current?.id == conv.id) {
        _current = null;
        _messages = const [];
      }
      _notify();
    } on ApiException catch (e) {
      _sessionsError = e;
      _notify();
    }
  }

  void _replaceSession(Conversation updated) {
    _sessions = _sessions
        .map((s) => s.id == updated.id ? updated : s)
        .toList(growable: false);
  }

  // ── 发送 ────────────────────────────────────────────────────

  /// 发送一条消息并接流。
  ///
  /// 顺序是刻意的：先本地插占位 → 再发请求 → 拿到 id 后把占位换成真消息 →
  /// 再连 SSE。**不能等 SSE 才显示用户自己那句话**，那会在慢网络上让
  /// 用户以为发送失败而重复点。
  Future<void> send(String text, {List<int> mediaAssetIds = const []}) async {
    final trimmed = text.trim();
    if ((trimmed.isEmpty && mediaAssetIds.isEmpty) || _sending) {
      return;
    }
    final conv = _current ?? await createSession();
    if (conv == null) {
      return;
    }

    _sending = true;
    _streamError = null;
    _turnKey = _newIdempotencyKey();

    final now = DateTime.now();
    final placeholder = ChatMessage.optimistic(
      conversationId: conv.id,
      content: trimmed,
      role: MessageRole.user,
      createdAt: now,
    );
    final assistantPlaceholder = ChatMessage.optimistic(
      conversationId: conv.id,
      content: '',
      role: MessageRole.assistant,
      createdAt: now,
    );
    _messages = <ChatMessage>[..._messages, placeholder, assistantPlaceholder];
    _notify();

    try {
      final result = await conversations.send(
        conv.id,
        content: trimmed,
        idempotencyKey: _turnKey!,
        clientMessageId: 'app-${now.microsecondsSinceEpoch}',
        mediaAssetIds: mediaAssetIds,
        stream: true,
      );
      final sent = result;

      // 占位换成真消息：id/seq 换成服务端给的，正文仍用本地那份
      // （服务端返回的是同一段文本，但会有 trim 差异）。
      //
      // **`status` 必须一起改**：占位是 `pending`（`isLive`），不改的话这条
      // 用户消息会永远停在「生成中」——长按菜单里的「删除这条消息」要求
      // `status.isTerminal`，于是对用户自己那句永久置灰，直到重进会话。
      // 用户消息在服务端落库时就是 `COMPLETED`（它不是流式产出的那一条）。
      _replaceMessage(
        placeholder.id,
        placeholder.copyWith(
          id: sent.messageId,
          seq: sent.seq,
          status: MessageStatus.completed,
        ),
      );
      final assistantRealId = sent.assistantMessageId;
      _replaceMessage(
        assistantPlaceholder.id,
        assistantPlaceholder.copyWith(id: assistantRealId, seq: sent.seq + 1),
      );
      _streamingId = assistantRealId;
      _notify();

      final ticket = sent.streamTicket;
      if (ticket == null || ticket.isEmpty) {
        // 非流式或后端没发票据：直接拉一次真消息，不做假动画。
        await _reloadMessage(assistantRealId);
        return;
      }
      await _attachStream(conv.id, assistantRealId, ticket);
    } on ApiException catch (e) {
      _streamError = e.toDisplayString();
      // 失败时把两条占位都撤掉：留着会让用户以为发出去了，
      // 而下一次进入会话它们又消失，非常困惑。
      _messages = _messages
          .where((m) => m.id != placeholder.id && m.id != assistantPlaceholder.id)
          .toList(growable: false);
      _notify();
    } finally {
      _sending = false;
      _streamingId = null;
      _notify();
    }
  }

  Future<void> _attachStream(int convId, int messageId, String ticket) {
    final completer = Completer<void>();
    final url = _streamUri(convId, ticket);
    final connection = sse.connect(url);
    _connection = connection;
    _subscription = connection.events.listen(
      (event) => _onEvent(messageId, event),
      onError: (Object error) {
        _streamError = error is ApiException
            ? error.toDisplayString()
            : '连接中断，已生成的内容保留';
        _notify();
      },
      onDone: () {
        if (!completer.isCompleted) {
          completer.complete();
        }
      },
      cancelOnError: true,
    );
    return completer.future;
  }

  Uri _streamUri(int convId, String ticket) {
    // 流地址由后端在 `streamUrl` 里给（含 ticket），但仓库层没透出，
    // 这里按契约拼一份：与 `streamUrl` 等价，且不依赖它是否带前缀。
    final base = sse.baseUri;
    return base.replace(
      path: '/api/v1/conversations/$convId/messages/stream',
      queryParameters: {'ticket': ticket},
    );
  }

  void _onEvent(int messageId, SseEvent event) {
    switch (event.event) {
      case 'meta':
        final realId = event.data['messageId'];
        if (realId is int && realId != messageId) {
          // 极端情况：占位 id 与后端不一致时以 meta 为准。
          _streamingId = realId;
        }
      case 'delta':
        final text = event.data['text'] as String? ?? '';
        if (text.isNotEmpty) {
          _appendDelta(messageId, text);
        }
      case 'usage':
        // 用量只用于展示，不参与终态判断；后端在 done 里也会带。
        break;
      case 'error':
        final code = event.data['code'];
        final message = event.data['message'] as String? ?? '生成失败';
        _markFailed(messageId, code?.toString(), message);
      case 'done':
        final reason = FinishReason.fromWire(event.data['finishReason'] as String?);
        _finish(messageId, reason);
        // 收尾后回拉一次真消息：流里只有正文增量，`modelCode`、`promptTokens`、
        // `completionTokens`、`latencyMs` 都只在落库行上。不回拉的话气泡上
        // 的「模型 + 用量」那一行永远不会出现，要退出会话再进来才看得到。
        unawaited(_reloadMessage(messageId));
      default:
        // 未知事件直接忽略：后端加新事件时老客户端不该崩。
        break;
    }
  }

  void _appendDelta(int messageId, String delta) {
    final index = _messages.indexWhere((m) => m.id == messageId);
    if (index < 0) {
      return;
    }
    final updated = _messages[index].appendDelta(delta);
    final next = <ChatMessage>[..._messages];
    next[index] = updated;
    _messages = next;
    _notify();
  }

  void _markFailed(int messageId, String? code, String message) {
    final index = _messages.indexWhere((m) => m.id == messageId);
    if (index < 0) {
      return;
    }
    final current = _messages[index];
    final next = <ChatMessage>[..._messages];
    next[index] = current.copyWith(
      status: MessageStatus.failed,
      errorCode: code,
      // 正文为空时把服务端文案填进去：界面靠它显示「为什么失败」，
      // 而不是一个空气泡加一个没人看得懂的错误码。
      content: current.content.isEmpty ? message : current.content,
    );
    _messages = next;
    _streamError = null;
    _notify();
  }

  void _finish(int messageId, FinishReason reason) {
    final index = _messages.indexWhere((m) => m.id == messageId);
    if (index < 0) {
      return;
    }
    final current = _messages[index];
    final status = switch (reason) {
      FinishReason.cancelled => MessageStatus.cancelled,
      FinishReason.error => MessageStatus.failed,
      _ => MessageStatus.completed,
    };
    final next = <ChatMessage>[..._messages];
    next[index] = current.copyWith(status: status, finishedAt: DateTime.now());
    _messages = next;
    _notify();
  }

  void _replaceMessage(int oldId, ChatMessage replacement) {
    final index = _messages.indexWhere((m) => m.id == oldId);
    if (index < 0) {
      return;
    }
    final next = <ChatMessage>[..._messages];
    next[index] = replacement;
    _messages = next;
  }

  Future<void> _reloadMessage(int id) async {
    try {
      final fresh = await conversations.message(id) ;
      _replaceMessage(id, fresh);
      _notify();
    } on ApiException {
      // 拉不到就保持占位内容，不弹错误——用户已经看到正文了。
    }
  }

  // ── 停止 / 重试 / 重新生成 ───────────────────────────────────

  /// 停止生成。
  ///
  /// 先断流再调接口：反过来的话，流可能在你调接口的几百毫秒里又推了几个
  /// delta 进来，界面会「停了又动一下」。
  Future<void> stop() async {
    final id = _streamingId;
    await _cancelStream(silent: true);
    if (id == null) {
      return;
    }
    try {
      final updated = await conversations.cancel(id) ;
      _replaceMessage(id, updated);
    } on ApiException catch (e) {
      _streamError = e.toDisplayString();
    } finally {
      _streamingId = null;
      _notify();
    }
  }

  /// 重新生成最后一条助手消息。
  Future<void> regenerateLast() async {
    final last = _messages.isEmpty ? null : _messages.last;
    if (last == null || last.isUser || !last.status.isTerminal) {
      return;
    }
    _sending = true;
    _streamError = null;
    final key = _newIdempotencyKey();
    final placeholder = ChatMessage.optimistic(
      conversationId: last.conversationId,
      content: '',
      role: MessageRole.assistant,
      createdAt: DateTime.now(),
    );
    _messages = <ChatMessage>[..._messages, placeholder];
    _notify();
    try {
      final result = await conversations.regenerate(last.id, idempotencyKey: key)
          ;
      _replaceMessage(
        placeholder.id,
        placeholder.copyWith(id: result.assistantMessageId),
      );
      _streamingId = result.assistantMessageId;
      _notify();
      final ticket = result.streamTicket;
      if (ticket != null && ticket.isNotEmpty) {
        await _attachStream(last.conversationId, result.assistantMessageId, ticket);
      } else {
        await _reloadMessage(result.assistantMessageId);
      }
    } on ApiException catch (e) {
      _streamError = e.toDisplayString();
      _messages =
          _messages.where((m) => m.id != placeholder.id).toList(growable: false);
      _notify();
    } finally {
      _sending = false;
      _streamingId = null;
      _notify();
    }
  }

  Future<void> deleteMessage(ChatMessage message) async {
    if (!message.status.isTerminal || message.isOptimistic) {
      return;
    }
    try {
      await conversations.deleteMessage(message.id);
      _messages =
          _messages.where((m) => m.id != message.id).toList(growable: false);
      _notify();
    } on ApiException catch (e) {
      _streamError = e.toDisplayString();
      _notify();
    }
  }

  Future<void> _cancelStream({required bool silent}) async {
    await _subscription?.cancel();
    _subscription = null;
    await _connection?.close();
    _connection = null;
    if (!silent) {
      _notify();
    }
  }

  /// 生成幂等键。
  ///
  /// 用时间戳 + 随机数而不是 UUID 包：`Idempotency-Key` 只要在本租户内
  /// 唯一且不重复即可（后端有唯一索引兜底），没必要为此引一个依赖。
  String _newIdempotencyKey() {
    final rand = Random();
    final salt = rand.nextInt(1 << 32).toRadixString(16).padLeft(8, '0');
    return 'app-${DateTime.now().millisecondsSinceEpoch}-$salt';
  }

  /// 供界面判断「这条消息是不是正在生成的那条」。
  bool isStreaming(ChatMessage message) =>
      _streamingId != null && message.id == _streamingId;
}
