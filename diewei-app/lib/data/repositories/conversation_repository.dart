/// 会话与消息的仓库。
///
/// 这里只有「请求—响应」的部分；流式输出在 `SseClient` 里，
/// 由 `ChatController`（feature 层）把两者串起来，本层不做状态管理。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/conversation.dart';

class ConversationRepository {
  const ConversationRepository(this._client);

  final ApiClient _client;

  Future<ConversationList> list({
    int? agentId,
    bool? archived,
    String? cursor,
    int limit = 20,
  }) async {
    final json = await _client.get(
      '/conversations',
      query: compactQuery({
        'agentId': agentId,
        'archived': archived,
        'cursor': cursor,
        'limit': limit,
      }),
    );
    return ConversationList.fromJson(json);
  }

  Future<Conversation> create({required int agentId, String? title}) async {
    final json = await _client.post(
      '/conversations',
      body: compact({'agentId': agentId, 'title': title?.trim()}),
    );
    return Conversation.fromJson(json);
  }

  Future<Conversation> get(int id) async =>
      Conversation.fromJson(await _client.get('/conversations/$id'));

  Future<Conversation> rename(int id, String title) async {
    final json = await _client.patch(
      '/conversations/$id',
      body: {'title': title},
    );
    return Conversation.fromJson(json);
  }

  Future<Conversation> archive(int id) async =>
      Conversation.fromJson(await _client.post('/conversations/$id/archive'));

  Future<Conversation> unarchive(int id) async =>
      Conversation.fromJson(await _client.post('/conversations/$id/unarchive'));

  /// 删除会话。`soft` 是归档式删除（可被清理任务彻底回收），
  /// `hard` 立即物理删除并级联到消息与向量。
  Future<void> delete(int id, {String mode = 'soft'}) =>
      _client.delete('/conversations/$id?mode=$mode');

  Future<MessageList> messages(
    int conversationId, {
    String order = 'asc',
    int? beforeSeq,
    int? afterSeq,
    int limit = 30,
  }) async {
    final json = await _client.get(
      '/conversations/$conversationId/messages',
      query: compactQuery({
        'order': order,
        'beforeSeq': beforeSeq,
        'afterSeq': afterSeq,
        'limit': limit,
      }),
    );
    return MessageList.fromJson(json);
  }

  /// 发送一条消息。
  ///
  /// `idempotencyKey` 必须由调用方生成并**在重试时复用同一个值**——
  /// 它不是防重复点击的装饰：断线重发若换了键，后端会当成两条新消息，
  /// 预扣两份额度。
  Future<SendResult> send(
    int conversationId, {
    required String content,
    required String idempotencyKey,
    String? clientMessageId,
    List<int> mediaAssetIds = const [],
    bool useKnowledge = false,
    int? spaceId,
    bool stream = true,
  }) async {
    final json = await _client.post(
      '/conversations/$conversationId/messages',
      headers: {'Idempotency-Key': idempotencyKey},
      body: compact({
        'content': content,
        'clientMessageId': clientMessageId,
        'mediaAssetIds': mediaAssetIds.isEmpty ? null : mediaAssetIds,
        'useKnowledge': useKnowledge ? true : null,
        'spaceId': spaceId,
        'stream': stream,
      }),
    );
    return SendResult.fromJson(json);
  }

  Future<ChatMessage> message(int id) async =>
      ChatMessage.fromJson(await _client.get('/messages/$id'));

  /// 停止生成。已经产出的内容保留，标记为 `CANCELLED`。
  Future<ChatMessage> cancel(int id) async =>
      ChatMessage.fromJson(await _client.post('/messages/$id/cancel'));

  /// 重新生成。后端会新建一条助手消息，旧的那条保留。
  Future<SendResult> regenerate(int id, {required String idempotencyKey}) async {
    final json = await _client.post(
      '/messages/$id/regenerate',
      headers: {'Idempotency-Key': idempotencyKey},
    );
    return SendResult.fromJson(json);
  }

  Future<void> deleteMessage(int id) => _client.delete('/messages/$id');
}
