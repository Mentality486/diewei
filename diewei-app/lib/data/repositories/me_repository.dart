/// 账号相关的仓库：资料、设置、额度、订阅、BYOK。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/api_key.dart';
import '../../domain/models/me.dart';

class MeRepository {
  const MeRepository(this._client);

  final ApiClient _client;

  /// 一次拿全：用户、资料、设置、额度、订阅。
  Future<MeDetail> detail() async => MeDetail.fromJson(await _client.get('/me'));

  /// 改资料。`preferredName` 是 Agent 平时怎么称呼用户。
  Future<Profile> updateProfile({
    String? nickname,
    String? preferredName,
    String? bio,
    String? occupation,
    String? timezone,
    String? locale,
  }) async {
    final json = await _client.patch(
      '/me/profile',
      body: compact({
        'nickname': nickname,
        'preferredName': preferredName,
        'bio': bio,
        'occupation': occupation,
        'timezone': timezone,
        'locale': locale,
      }),
    );
    return Profile.fromJson(json);
  }

  Future<UserSettings> settings() async =>
      UserSettings.fromJson(await _client.get('/me/settings'));

  /// 改设置。传什么就改什么，没传的字段保持原值（后端按三态补丁处理）。
  Future<UserSettings> updateSettings(Map<String, Object?> patch) async =>
      UserSettings.fromJson(
        await _client.patch('/me/settings', body: compact(patch)),
      );

  Future<ApiKeyList> apiKeys() async =>
      ApiKeyList.fromJson(await _client.get('/api-keys'));

  /// 添加一把 Key。明文只在这一个请求里出现一次，之后永远拿不回。
  Future<void> createApiKey({
    required String provider,
    required String apiKey,
    String? label,
  }) =>
      _client.post(
        '/api-keys',
        body: compact({
          'provider': provider,
          'apiKey': apiKey,
          'label': label?.trim(),
        }),
      );

  Future<void> deleteApiKey(int id) => _client.delete('/api-keys/$id');

  Future<ApiKeyTestResult> testApiKey(int id) async =>
      ApiKeyTestResult.fromJson(await _client.post('/api-keys/$id/test'));
}
