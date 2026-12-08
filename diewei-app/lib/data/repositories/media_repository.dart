/// 媒体的仓库。
///
/// 图片对话（P-34）与知识库上传（P-62）都走「预签名直传」：
///   1. 向后端要预签名（`POST /media/presign`）——后端登记一行 UPLOADING 并给地址；
///   2. 把字节 PUT 到对象存储（`ApiClient.putBytes`）——这一步不打我们的 API；
///   3. 回后端确认（`POST /media/{id}/complete`）——服务端回源校验、剥离 EXIF、
///      置 READY，返回签名 URL。
/// 三步都在这里；中间那步只认 URL，不认后端。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/media.dart';

class MediaRepository {
  const MediaRepository(this._client);

  final ApiClient _client;

  /// 要一个上传票据。图片走 `type=IMAGE`，`size` 是字节数。
  Future<MediaPresign> presign({
    required String type,
    required String mime,
    required int size,
    int? durationMs,
  }) async {
    final json = await _client.post(
      '/media/presign',
      body: compact({
        'type': type,
        'mime': mime,
        'size': size,
        'durationMs': durationMs,
      }),
    );
    return MediaPresign.fromJson(json);
  }

  /// 上传完成确认。`size` 与 `sha256` 用于服务端对账。
  Future<MediaAsset> complete(
    int id, {
    required int size,
    required String sha256,
  }) async {
    final json = await _client.post(
      '/media/$id/complete',
      body: {'size': size, 'sha256': sha256},
    );
    return MediaAsset.fromJson(json);
  }

  /// 把字节直传到预签名地址（对象存储）。
  Future<void> upload(MediaPresign ticket, List<int> bytes) =>
      _client.putBytes(ticket.uploadUrl, bytes, headers: ticket.headers);

  /// 一步到位：presign → PUT → complete。返回 READY 的媒体。
  ///
  /// 常用于图片。`sha256` 由调用方算好传入（64 位小写十六进制）。
  Future<MediaAsset> uploadImage({
    required String mime,
    required int size,
    required List<int> bytes,
    required String sha256,
    String? fileName,
  }) async {
    final ticket = await presign(type: 'IMAGE', mime: mime, size: size);
    await upload(ticket, bytes);
    return complete(ticket.assetId, size: size, sha256: sha256);
  }

  Future<MediaAsset> get(int id) async =>
      MediaAsset.fromJson(await _client.get('/media/$id'));

  Future<void> delete(int id) => _client.delete('/media/$id');
}
