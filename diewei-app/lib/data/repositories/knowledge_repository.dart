/// 知识库的仓库。
///
/// 上传是「预签名直传」：先向后端要一个带签名的上传地址，
/// 把文件 PUT 到对象存储，再回后端「我传完了」触发解析。
/// 三步都经过这里，但中间那步打的是对象存储，不是我们的 API。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/knowledge.dart';

class KnowledgeRepository {
  const KnowledgeRepository(this._client);

  final ApiClient _client;

  /// 某个 Agent 的知识空间。不传 `agentId` 时返回全部（按创建时间）。
  Future<KnowledgeSpaceList> spaces({int? agentId}) async {
    final json = await _client.get(
      '/knowledge/spaces',
      query: compactQuery({'agentId': agentId}),
    );
    return KnowledgeSpaceList.fromJson(json);
  }

  Future<KnowledgeSpace> space(int id) async =>
      KnowledgeSpace.fromJson(await _client.get('/knowledge/spaces/$id'));

  Future<KnowledgeSpace> createSpace({
    required int agentId,
    required String name,
    String? description,
  }) async {
    final json = await _client.post(
      '/knowledge/spaces',
      body: compact({
        'agentId': agentId,
        'name': name,
        'description': description?.trim(),
      }),
    );
    return KnowledgeSpace.fromJson(json);
  }

  Future<void> deleteSpace(int id) => _client.delete('/knowledge/spaces/$id');

  Future<DocumentPage> documents(
    int spaceId, {
    String? status,
    String? cursor,
    int limit = 20,
  }) async {
    final json = await _client.get(
      '/knowledge/spaces/$spaceId/documents',
      query: compactQuery({
        'status': status,
        'cursor': cursor,
        'limit': limit,
      }),
    );
    return DocumentPage.fromJson(json);
  }

  /// 要一个上传票据。`sha256` 必须是 64 位十六进制，
  /// 后端用它做秒传判定与完整性校验。
  Future<PresignTicket> presign({
    required int spaceId,
    required String fileName,
    required int size,
    required String mime,
    required String sha256,
  }) async {
    final json = await _client.post('/knowledge/documents/presign', body: {
      'spaceId': spaceId,
      'fileName': fileName,
      'size': size,
      'mime': mime,
      'sha256': sha256,
    });
    return PresignTicket.fromJson(json);
  }

  /// 把文件字节直传到预签名地址（对象存储）。
  ///
  /// 返回对象存储回包里的 `ETag`（去掉两侧引号）；拿不到就返回空串——
  /// `complete` 的 etag 字段在后端只用于二次校验，缺失不应阻断上传。
  /// **这个 PUT 不能带 Authorization 头**（签名在 URL query 里）。
  Future<String> uploadBytes(PresignTicket ticket, List<int> bytes) async {
    final etag = await _client.putBytes(
      ticket.uploadUrl,
      bytes,
      headers: ticket.headers,
    );
    return etag;
  }

  /// 上传完成后通知后端。**只有这一步之后文档才会进解析队列。**
  Future<KnowledgeDocument> complete(
    int documentId,
    String etag,
    String sha256,
  ) async {
    final json = await _client.post(
      '/knowledge/documents/$documentId/complete',
      body: {'etag': etag, 'sha256': sha256},
    );
    return KnowledgeDocument.fromJson(json);
  }

  Future<KnowledgeDocument> document(int id) async =>
      KnowledgeDocument.fromJson(await _client.get('/knowledge/documents/$id'));

  Future<void> deleteDocument(int id) =>
      _client.delete('/knowledge/documents/$id');

  /// 重新解析并重建索引。返回的文档状态会回到 `PENDING`。
  Future<KnowledgeDocument> reindex(int id) async =>
      KnowledgeDocument.fromJson(
        await _client.post('/knowledge/documents/$id/reindex'),
      );

  /// 检索。`spaceId` 必填，`topK` 1~20。
  Future<KnowledgeSearchPage> search(
    int spaceId,
    String query, {
    int topK = 8,
  }) async {
    final json = await _client.post('/knowledge/search', body: {
      'spaceId': spaceId,
      'query': query,
      'topK': topK,
    });
    return KnowledgeSearchPage.fromJson(json);
  }
}
