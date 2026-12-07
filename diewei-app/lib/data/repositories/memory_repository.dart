/// 记忆的仓库。
///
/// 记忆是这个产品的核心资产，所以这一层的每个方法都对应一个用户可见的动作：
/// 看、改、删、搜、确认、裁决冲突。没有「后台批量操作」的入口。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/memory.dart';

class MemoryRepository {
  const MemoryRepository(this._client);

  final ApiClient _client;

  Future<MemoryPage> list(
    int agentId, {
    String? memoryType,
    String? factStatus,
    String? layerType,
    String? cursor,
    int limit = 20,
  }) async {
    final json = await _client.get(
      '/agents/$agentId/memories',
      query: compactQuery({
        'memoryType': memoryType,
        'factStatus': factStatus,
        'layerType': layerType,
        'cursor': cursor,
        'limit': limit,
      }),
    );
    return MemoryPage.fromJson(json);
  }

  Future<Memory> get(int id) async =>
      Memory.fromJson(await _client.get('/memories/$id'));

  Future<Memory> create(
    int agentId, {
    required String memoryType,
    required String memoryContent,
    String? memoryKey,
    String? layerType,
    bool isSensitive = false,
  }) async {
    final json = await _client.post(
      '/agents/$agentId/memories',
      body: compact({
        'agentId': agentId,
        'memoryType': memoryType,
        'memoryContent': memoryContent,
        'memoryKey': memoryKey,
        'layerType': layerType,
        'isSensitive': isSensitive,
      }),
    );
    return Memory.fromJson(json);
  }

  /// 修改一条记忆。`versionNo` 是乐观锁：传了就必须与库里一致，否则 1204。
  Future<Memory> update(
    int id, {
    String? memoryContent,
    String? memoryKey,
    String? layerType,
    bool? isSensitive,
    int? versionNo,
  }) async {
    final json = await _client.patch(
      '/memories/$id',
      body: compact({
        'memoryContent': memoryContent,
        'memoryKey': memoryKey,
        'layerType': layerType,
        'isSensitive': isSensitive,
        'versionNo': versionNo,
      }),
    );
    return Memory.fromJson(json);
  }

  /// 删除一条记忆。**返回的是异步任务**，不是「已删除」——
  /// 向量与摘要的级联要走队列，界面上要说「正在删除」而不是「已删除」。
  Future<DeletionTask> delete(int id) async =>
      DeletionTask.fromJson(await _client.delete('/memories/$id'));

  Future<MemorySearchPage> search(
    int agentId,
    String query, {
    String? cursor,
    int limit = 20,
  }) async {
    final json = await _client.post(
      '/agents/$agentId/memories/search',
      body: compact({'query': query, 'cursor': cursor, 'limit': limit}),
    );
    return MemorySearchPage.fromJson(json);
  }

  /// 批量锁定 / 解锁。锁定后自动抽取不会改动这些条目。
  Future<Memory> lock(int agentId, List<int> memoryIds, bool locked) async {
    final json = await _client.post(
      '/agents/$agentId/memories/lock',
      body: {'memoryIds': memoryIds, 'locked': locked},
    );
    return Memory.fromJson(json);
  }

  Future<PendingMemoryList> pending(int agentId) async =>
      PendingMemoryList.fromJson(
        await _client.get('/agents/$agentId/memories/pending'),
      );

  /// 确认一条待确认记忆。`editedContent` 是用户在确认前顺手改过的版本。
  Future<Memory> confirm(int id, {String? editedContent}) async {
    final json = await _client.post(
      '/memories/$id/confirm',
      body: compact({'editedContent': editedContent}),
    );
    return Memory.fromJson(json);
  }

  Future<Memory> reject(int id) async =>
      Memory.fromJson(await _client.post('/memories/$id/reject'));

  Future<ConflictList> conflicts(
    int agentId, {
    bool includeResolved = false,
  }) async =>
      ConflictList.fromJson(await _client.get(
        '/agents/$agentId/memories/conflicts',
        query: {'includeResolved': '$includeResolved'},
      ));

  /// 裁决一条冲突。
  ///
  /// `winnerMemoryId` 传 **0** 表示采用 `correctedValue`
  /// （那条新说法还没入库，所以没有 id）。
  Future<MemoryConflict> resolve(
    int conflictId, {
    required int winnerMemoryId,
    required String decision,
    String? correctedValue,
  }) async {
    final json = await _client.post(
      '/memories/conflicts/$conflictId/resolve',
      body: compact({
        'winnerMemoryId': winnerMemoryId,
        'decision': decision,
        'correctedValue': correctedValue,
      }),
    );
    return MemoryConflict.fromJson(json);
  }
}
