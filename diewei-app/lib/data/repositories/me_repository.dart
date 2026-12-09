/// 账号相关的仓库：资料、设置、额度、订阅、BYOK。
library;

import '../../core/network/api_client.dart';
import '../../core/network/payload.dart';
import '../../domain/models/api_key.dart';
import '../../domain/models/billing.dart';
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
    String? baseUrl,
    String? label,
  }) =>
      _client.post(
        '/api-keys',
        body: compact({
          'provider': provider,
          'apiKey': apiKey,
          'baseUrl': baseUrl,
          'label': label?.trim(),
        }),
      );

  Future<void> deleteApiKey(int id) => _client.delete('/api-keys/$id');

  /// 我的模型（平台 + 自建）。
  Future<UserModelList> myModels() async =>
      UserModelList.fromJson(await _client.get('/me/models'));

  /// 新建自定义模型（需要先有一把自定义服务 Key）。
  Future<void> createMyModel({
    required String code,
    required String displayName,
    required String modelType,
    String? upstreamName,
  }) async {
    await _client.post(
      '/me/models',
      body: compact({
        'code': code,
        'displayName': displayName,
        'modelType': modelType,
        'upstreamName': upstreamName,
      }),
    );
  }

  Future<void> deleteMyModel(int id) => _client.delete('/me/models/$id');

  Future<ApiKeyTestResult> testApiKey(int id) async =>
      ApiKeyTestResult.fromJson(await _client.post('/api-keys/$id/test'));

  // -------------------------------------------------------------------------
  // 用量 / 额度流水 / 套餐 / 订阅 / 设备 / 注销
  // -------------------------------------------------------------------------

  String _dateOnly(DateTime d) =>
      '${d.year.toString().padLeft(4, '0')}-'
      '${d.month.toString().padLeft(2, '0')}-'
      '${d.day.toString().padLeft(2, '0')}';

  /// 用量汇总。`from`/`to` 缺省时后端按最近 30 天（上限 366 天）。
  Future<UsageSummary> usageSummary({DateTime? from, DateTime? to}) async {
    final json = await _client.get(
      '/usage/summary',
      query: compactQuery({
        'from': from == null ? null : _dateOnly(from),
        'to': to == null ? null : _dateOnly(to),
      }),
    );
    return UsageSummary.fromJson(json);
  }

  Future<UsageByModelList> usageByModel({DateTime? from, DateTime? to}) async {
    final json = await _client.get(
      '/usage/by-model',
      query: compactQuery({
        'from': from == null ? null : _dateOnly(from),
        'to': to == null ? null : _dateOnly(to),
      }),
    );
    return UsageByModelList.fromJson(json);
  }

  /// 额度流水，游标分页（`nextCursor` 空即到底）。
  Future<QuotaTransactionPage> quotaTransactions({
    String? quotaType,
    String? cursor,
    int? limit,
  }) async {
    final json = await _client.get(
      '/quota/transactions',
      query: compactQuery({
        'quotaType': quotaType,
        'cursor': cursor,
        'limit': limit,
      }),
    );
    return QuotaTransactionPage.fromJson(json);
  }

  /// 当前套餐目录（公开端点，未登录也可读）。
  Future<PlanList> plans() async => PlanList.fromJson(await _client.get('/plans'));

  /// 当前订阅。免费版没有订阅记录，后端 `data` 为 null → 解包成空 map → 返回 null。
  Future<Subscription?> subscription() async {
    final json = await _client.get('/subscription');
    return json.isEmpty ? null : Subscription.fromJson(json);
  }

  /// 变更订阅。付费档未接支付时后端返 1706；此处原样抛出，由页面解释。
  Future<Subscription?> changeSubscription({
    required String planCode,
    required String billingCycle,
    required String idempotencyKey,
  }) async {
    final json = await _client.post(
      '/subscription/change',
      headers: {'Idempotency-Key': idempotencyKey},
      body: {
        'planCode': planCode,
        'billingCycle': billingCycle,
        'idempotencyKey': idempotencyKey,
      },
    );
    return json.isEmpty ? null : Subscription.fromJson(json);
  }

  Future<Subscription?> cancelSubscription() async {
    final json = await _client.post('/subscription/cancel');
    return json.isEmpty ? null : Subscription.fromJson(json);
  }

  Future<List<Device>> devices() async {
    final json = await _client.get('/devices');
    final raw = json['items'];
    if (raw is! List) return const [];
    return raw
        .whereType<Map<String, dynamic>>()
        .map(Device.fromJson)
        .toList();
  }

  Future<void> unbindDevice(int id) => _client.delete('/devices/$id');

  /// 注销申请状态。未申请时后端 `data` 为 null → 返回 null。
  Future<AccountDeletion?> deletionStatus() async {
    final json = await _client.get('/account/deletion-request');
    return json.isEmpty ? null : AccountDeletion.fromJson(json);
  }

  /// 提交注销申请（7 天冷静期）。密码错误 1907、已在冷静期 1906 都会抛 ApiException。
  Future<AccountDeletion> requestDeletion({
    required String password,
    String? reason,
  }) async {
    final json = await _client.post(
      '/account/deletion-request',
      body: compact({'password': password, 'reason': reason}),
    );
    return AccountDeletion.fromJson(json);
  }

  Future<AccountDeletion> cancelDeletion() async {
    final json = await _client.post('/account/deletion-request/cancel');
    return AccountDeletion.fromJson(json);
  }

  // -------------------------------------------------------------------------
  // 数据导出（异步生成 JSON 包）
  // -------------------------------------------------------------------------

  /// 最近一次数据导出状态；从未发起过时后端 data 为 null → 返回 null。
  Future<ExportRequest?> exportStatus() async {
    final json = await _client.get('/account/export-request');
    return json.isEmpty ? null : ExportRequest.fromJson(json);
  }

  /// 发起数据导出（异步）。已有进行中任务时后端会返回该任务（不重复创建）。
  Future<ExportRequest> requestExport() async =>
      ExportRequest.fromJson(await _client.post('/account/export-request'));
}
