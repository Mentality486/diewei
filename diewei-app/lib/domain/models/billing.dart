/// 用量 / 额度流水 / 套餐 / 订阅变更 / 设备 / 账号注销 的只读模型。
///
/// 这些页面此前在「我的」里是禁用的占位（“接口未实现（第8批）”），
/// 但后端第 8 批就已经把端点做出来了。本文件把对应视图从 JSON 解出来。
///
/// 约定：所有 `fromJson` 对缺失/类型不符一律给零值，不抛异常 ——
/// 单个字段的服务端口径变化不应该让整页白屏，缺什么就显示什么。
library;

int _int(Object? v) {
  if (v is num) return v.toInt();
  if (v is String) return int.tryParse(v) ?? 0;
  return 0;
}

double _double(Object? v) {
  if (v is num) return v.toDouble();
  if (v is String) return double.tryParse(v) ?? 0;
  return 0;
}

DateTime? _time(Object? v) {
  if (v is String && v.isNotEmpty) return DateTime.tryParse(v)?.toLocal();
  return null;
}

// ---------------------------------------------------------------------------
// 用量
// ---------------------------------------------------------------------------
/// 一段时间内的用量汇总（GET /usage/summary）。
class UsageSummary {
  const UsageSummary({
    required this.from,
    required this.to,
    required this.requestCount,
    required this.promptTokens,
    required this.completionTokens,
    required this.totalTokens,
    required this.failedCount,
    required this.estimatedCost,
    required this.currency,
  });

  factory UsageSummary.fromJson(Map<String, dynamic> json) => UsageSummary(
        from: _time(json['from']),
        to: _time(json['to']),
        requestCount: _int(json['requestCount']),
        promptTokens: _int(json['promptTokens']),
        completionTokens: _int(json['completionTokens']),
        totalTokens: _int(json['totalTokens']),
        failedCount: _int(json['failedCount']),
        estimatedCost: _double(json['estimatedCost']),
        currency: (json['currency'] as String?) ?? 'CNY',
      );

  final DateTime? from;
  final DateTime? to;
  final int requestCount;
  final int promptTokens;
  final int completionTokens;
  final int totalTokens;
  final int failedCount;
  final double estimatedCost;
  final String currency;

  bool get isEmpty => requestCount == 0 && totalTokens == 0;
}

/// 单个模型维度的用量（GET /usage/by-model）。
class UsageByModel {
  const UsageByModel({
    required this.modelCode,
    required this.modelName,
    required this.requestCount,
    required this.promptTokens,
    required this.completionTokens,
    required this.totalTokens,
    required this.estimatedCost,
  });

  factory UsageByModel.fromJson(Map<String, dynamic> json) => UsageByModel(
        modelCode: (json['modelCode'] as String?) ?? '',
        modelName: (json['modelName'] as String?) ?? '',
        requestCount: _int(json['requestCount']),
        promptTokens: _int(json['promptTokens']),
        completionTokens: _int(json['completionTokens']),
        totalTokens: _int(json['totalTokens']),
        estimatedCost: _double(json['estimatedCost']),
      );

  final String modelCode;
  final String modelName;
  final int requestCount;
  final int promptTokens;
  final int completionTokens;
  final int totalTokens;
  final double estimatedCost;

  String get title => modelName.isNotEmpty ? modelName : modelCode;
}

class UsageByModelList {
  const UsageByModelList(this.items);
  factory UsageByModelList.fromJson(Map<String, dynamic> json) {
    final raw = json['items'];
    final items = raw is List
        ? raw
            .whereType<Map<String, dynamic>>()
            .map(UsageByModel.fromJson)
            .toList()
        : <UsageByModel>[];
    return UsageByModelList(items);
  }
  final List<UsageByModel> items;
}

// ---------------------------------------------------------------------------
// 额度流水
// ---------------------------------------------------------------------------

/// 一条额度变更流水（GET /quota/transactions）。
class QuotaTransaction {
  const QuotaTransaction({
    required this.id,
    required this.quotaType,
    required this.txType,
    required this.amount,
    required this.balanceAfter,
    required this.refType,
    required this.refId,
    required this.remark,
    required this.createdAt,
  });

  factory QuotaTransaction.fromJson(Map<String, dynamic> json) => QuotaTransaction(
        id: _int(json['id']),
        quotaType: (json['quotaType'] as String?) ?? '',
        txType: (json['txType'] as String?) ?? '',
        amount: _int(json['amount']),
        balanceAfter: _int(json['balanceAfter']),
        refType: json['refType'] as String?,
        refId: json['refId'] is num ? (json['refId'] as num).toInt() : null,
        remark: json['remark'] as String?,
        createdAt: _time(json['createdAt']),
      );

  final int id;
  final String quotaType;
  final String txType;
  final int amount;
  final int balanceAfter;
  final String? refType;
  final int? refId;
  final String? remark;
  final DateTime? createdAt;

  bool get isCredit => amount >= 0;

  String get txLabel => switch (txType) {
        'GRANT' => '额度发放',
        'RESERVE' => '预扣',
        'SETTLE' => '结算',
        'CONSUME' => '消耗',
        'REFUND' => '退还',
        'ADMIN_ADJUST' => '运营调整',
        'ADJUST' => '运营调整',
        'EXPIRE' => '过期清零',
        _ => txType.isEmpty ? '额度变更' : txType,
      };

  String get quotaLabel => switch (quotaType) {
        'TOKEN' => 'Token',
        'STORAGE' => '存储',
        _ => quotaType,
      };
}

class QuotaTransactionPage {
  const QuotaTransactionPage({
    required this.items,
    required this.nextCursor,
    required this.hasMore,
  });

  factory QuotaTransactionPage.fromJson(Map<String, dynamic> json) {
    final raw = json['items'];
    final items = raw is List
        ? raw
            .whereType<Map<String, dynamic>>()
            .map(QuotaTransaction.fromJson)
            .toList()
        : <QuotaTransaction>[];
    return QuotaTransactionPage(
      items: items,
      nextCursor: json['nextCursor'] as String?,
      hasMore: json['hasMore'] == true,
    );
  }

  final List<QuotaTransaction> items;
  final String? nextCursor;
  final bool hasMore;
}

// ---------------------------------------------------------------------------
// 套餐
// ---------------------------------------------------------------------------

class Plan {
  const Plan({
    required this.code,
    required this.name,
    required this.tier,
    required this.priceMonthly,
    required this.priceYearly,
    required this.currency,
    required this.monthlyTokenQuota,
    required this.storageQuotaBytes,
    required this.knowledgeDocLimit,
    required this.agentLimit,
    required this.description,
  });

  factory Plan.fromJson(Map<String, dynamic> json) => Plan(
        code: (json['code'] as String?) ?? '',
        name: (json['name'] as String?) ?? '',
        tier: (json['tier'] as String?) ?? '',
        priceMonthly: json['priceMonthly'] == null ? null : _double(json['priceMonthly']),
        priceYearly: json['priceYearly'] == null ? null : _double(json['priceYearly']),
        currency: (json['currency'] as String?) ?? 'CNY',
        monthlyTokenQuota: _int(json['monthlyTokenQuota']),
        storageQuotaBytes: _int(json['storageQuotaBytes']),
        knowledgeDocLimit: _int(json['knowledgeDocLimit']),
        agentLimit: _int(json['agentLimit']),
        description: json['description'] as String?,
      );

  final String code;
  final String name;
  final String tier;
  final double? priceMonthly;
  final double? priceYearly;
  final String currency;
  final int monthlyTokenQuota;
  final int storageQuotaBytes;
  final int knowledgeDocLimit;
  final int agentLimit;
  final String? description;

  bool get isFree => (priceMonthly ?? 0) <= 0 && (priceYearly ?? 0) <= 0;

  String get priceLabel {
    if (isFree) return '免费';
    final m = priceMonthly;
    if (m != null) return '¥${m.toStringAsFixed(0)}/月';
    final y = priceYearly;
    if (y != null) return '¥${y.toStringAsFixed(0)}/年';
    return '—';
  }
}

class PlanList {
  const PlanList(this.items);
  factory PlanList.fromJson(Map<String, dynamic> json) {
    final raw = json['items'];
    final items = raw is List
        ? raw.whereType<Map<String, dynamic>>().map(Plan.fromJson).toList()
        : <Plan>[];
    return PlanList(items);
  }
  final List<Plan> items;
}

// ---------------------------------------------------------------------------
// 设备
// ---------------------------------------------------------------------------

class Device {
  const Device({
    required this.id,
    required this.deviceId,
    required this.platform,
    required this.deviceModel,
    required this.osVersion,
    required this.appVersion,
    required this.lastActiveAt,
    required this.current,
  });

  factory Device.fromJson(Map<String, dynamic> json) => Device(
        id: _int(json['id']),
        deviceId: (json['deviceId'] as String?) ?? '',
        platform: (json['platform'] as String?) ?? '',
        deviceModel: json['deviceModel'] as String?,
        osVersion: json['osVersion'] as String?,
        appVersion: json['appVersion'] as String?,
        lastActiveAt: _time(json['lastActiveAt']),
        current: json['current'] == true,
      );

  final int id;
  final String deviceId;
  final String platform;
  final String? deviceModel;
  final String? osVersion;
  final String? appVersion;
  final DateTime? lastActiveAt;
  final bool current;

  String get platformLabel => switch (platform.toUpperCase()) {
        'ANDROID' => 'Android',
        'IOS' => 'iOS',
        'WEB' => '网页',
        'WINDOWS' => 'Windows',
        'MACOS' => 'macOS',
        _ => platform.isEmpty ? '未知设备' : platform,
      };

  String get title {
    final model = deviceModel;
    if (model != null && model.isNotEmpty) return '$platformLabel · $model';
    return platformLabel;
  }

  /// 形如 `Android 14 · App 1.0.0`，缺字段的片段自动省略。
  String get detailLine {
    final parts = <String>[];
    final os = osVersion;
    if (os != null && os.isNotEmpty) parts.add(os);
    final app = appVersion;
    if (app != null && app.isNotEmpty) parts.add('App $app');
    return parts.join(' · ');
  }
}

// ---------------------------------------------------------------------------
// 账号注销
// ---------------------------------------------------------------------------

class AccountDeletion {
  const AccountDeletion({
    required this.requestId,
    required this.status,
    required this.executeAt,
    required this.requestedAt,
    required this.cancellable,
    required this.reason,
  });

  factory AccountDeletion.fromJson(Map<String, dynamic> json) => AccountDeletion(
        requestId: _int(json['requestId']),
        status: (json['status'] as String?) ?? '',
        executeAt: _time(json['executeAt']),
        requestedAt: _time(json['requestedAt']),
        cancellable: json['cancellable'] == true,
        reason: json['reason'] as String?,
      );

  final int requestId;
  final String status;
  final DateTime? executeAt;
  final DateTime? requestedAt;
  final bool cancellable;
  final String? reason;

  bool get isCooling => cancellable || status == 'COOLING';

  String get statusLabel => switch (status) {
        'COOLING' => '冷静期（可撤销）',
        'PENDING' => '待执行',
        'RUNNING' => '正在执行',
        'SUCCEEDED' => '已完成',
        'FAILED' => '执行失败',
        'CANCELLED' => '已撤销',
        _ => status,
      };
}

// ---------------------------------------------------------------------------
// 数据导出（异步生成 JSON 包）
// ---------------------------------------------------------------------------
/// 数据导出任务状态（GET/POST /account/export-request）。
class ExportRequest {
  const ExportRequest({
    required this.requestId,
    required this.status,
    required this.requestedAt,
    required this.expiresAt,
    required this.sizeBytes,
    required this.downloadUrl,
  });

  factory ExportRequest.fromJson(Map<String, dynamic> json) => ExportRequest(
        requestId: _int(json['requestId']),
        status: (json['status'] as String?) ?? '',
        requestedAt: _time(json['requestedAt']),
        expiresAt: _time(json['expiresAt']),
        sizeBytes: json['sizeBytes'] == null ? 0 : _int(json['sizeBytes']),
        downloadUrl: json['downloadUrl'] as String?,
      );

  final int requestId;
  final String status;
  final DateTime? requestedAt;
  final DateTime? expiresAt;
  final int sizeBytes;
  final String? downloadUrl;

  bool get isReady => status == 'READY' && (downloadUrl?.isNotEmpty ?? false);
  bool get isProcessing => status == 'PROCESSING';

  String get statusLabel => switch (status) {
        'PROCESSING' => '生成中',
        'READY' => '可下载',
        'EXPIRED' => '已过期',
        'FAILED' => '生成失败',
        _ => status,
      };
}
