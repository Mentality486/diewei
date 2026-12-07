/// Agent 相关的仓库。
///
/// 一个 Agent 就是用户的那个长期伙伴：它有人格、成长档案、模型配置、
/// 行为设置。这个仓库把 `AgentController` 的全部方法包成 Dart 调用。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/agent.dart';

class AgentRepository {
  const AgentRepository(this._client);

  final ApiClient _client;

  /// `GET /agents`。`status` 只接受 `ACTIVE` / `ARCHIVED`。
  Future<AgentList> list({String? status}) async {
    final json = await _client.get(
      '/agents',
      query: compactQuery({'status': status}),
    );
    return AgentList.fromJson(json);
  }

  Future<Agent> get(int id) async =>
      Agent.fromJson(await _client.get('/agents/$id'));

  /// 创建 Agent。返回新建的那一个。
  ///
  /// `identityText` 是人格的起点；`personalityTraits` 最多 8 个。
  Future<Agent> create({
    required String name,
    String? identityText,
    List<String> personalityTraits = const [],
    String? greetingText,
    int? avatarMediaId,
  }) async {
    final json = await _client.post(
      '/agents',
      body: compact({
        'name': name,
        'identityText': identityText,
        'personalityTraits':
            personalityTraits.isEmpty ? null : personalityTraits,
        'greetingText': greetingText,
        'avatarMediaId': avatarMediaId,
      }),
    );
    return Agent.fromJson(json);
  }

  /// 改名 / 改简介。传空串表示清空简介。
  Future<Agent> update(
    int id, {
    String? name,
    String? shortIntro,
    bool clearAvatar = false,
    int? avatarMediaId,
  }) async {
    final body = compact({
      'name': name,
      'shortIntro': shortIntro,
      'avatarMediaId': clearAvatar ? null : avatarMediaId,
    });
    if (clearAvatar) {
      // 显式写 null 才是「清空」：后端用三态补丁区分「没提这个字段」
      // 与「明确要清空」。compact 会丢掉 null，所以这里补回去。
      body['avatarMediaId'] = null;
    }
    final json = await _client.patch('/agents/$id', body: body);
    return Agent.fromJson(json);
  }

  Future<void> delete(int id) => _client.delete('/agents/$id');

  Future<Agent> archive(int id) async =>
      Agent.fromJson(await _client.post('/agents/$id/archive'));

  Future<Agent> restore(int id) async =>
      Agent.fromJson(await _client.post('/agents/$id/restore'));

  Future<Persona> persona(int id) async =>
      Persona.fromJson(await _client.get('/agents/$id/persona'));

  Future<Persona> updatePersona(
    int id, {
    int? versionNo,
    String? identityText,
    List<String>? personalityTraits,
    String? backgroundStory,
    String? speakingStyle,
    List<String>? behaviorRules,
    String? greetingText,
  }) async {
    final json = await _client.put(
      '/agents/$id/persona',
      body: compact({
        'versionNo': versionNo,
        'identityText': identityText,
        'personalityTraits': personalityTraits,
        'backgroundStory': backgroundStory,
        'speakingStyle': speakingStyle,
        'behaviorRules': behaviorRules,
        'greetingText': greetingText,
      }),
    );
    return Persona.fromJson(json);
  }

  Future<PersonaVersionList> personaVersions(int id, {int? cursor}) async {
    final json = await _client.get(
      '/agents/$id/persona/versions',
      query: compactQuery({'cursor': cursor}),
    );
    return PersonaVersionList.fromJson(json);
  }

  Future<Persona> rollbackPersona(int id, int versionNo) async =>
      Persona.fromJson(
        await _client.post('/agents/$id/persona/versions/$versionNo/rollback'),
      );

  Future<Growth> growth(int id) async =>
      Growth.fromJson(await _client.get('/agents/$id/growth'));

  Future<AgentSettings> settings(int id) async =>
      AgentSettings.fromJson(await _client.get('/agents/$id/settings'));

  Future<AgentSettings> updateSettings(
    int id, {
    double? temperature,
    int? maxOutputTokens,
    int? historyMessageLimit,
    bool? memoryEnabled,
    bool? knowledgeEnabled,
    bool? autoTtsEnabled,
    String? extraPrompt,
  }) async {
    final json = await _client.patch(
      '/agents/$id/settings',
      body: compact({
        'temperature': temperature,
        'maxOutputTokens': maxOutputTokens,
        'historyMessageLimit': historyMessageLimit,
        'memoryEnabled': memoryEnabled,
        'knowledgeEnabled': knowledgeEnabled,
        'autoTtsEnabled': autoTtsEnabled,
        'extraPrompt': extraPrompt,
      }),
    );
    return AgentSettings.fromJson(json);
  }

  /// `GET /models`。`modelType` 常见值 `CHAT` / `EMBEDDING` / `VISION`。
  Future<ModelList> models({String? modelType}) async {
    final json = await _client.get(
      '/models',
      query: compactQuery({'modelType': modelType}),
    );
    return ModelList.fromJson(json);
  }
}
