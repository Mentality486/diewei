/// Agent 领域模型。
///
/// 字段严格对齐后端出参（`AgentView` / `GrowthView` / `PersonaView`），
/// 出参来自 `com.diewei.application.agent`。**不做字段重命名**：
/// 「后端叫 interactionCount、前端叫 rounds」这类映射看起来优雅，
/// 实际会让排查线上问题时两边要在大脑里做一次翻译。
library;

/// 一个 Agent（`AgentView`）。
class Agent {
  const Agent({
    required this.id,
    required this.name,
    required this.status,
    required this.isDefault,
    required this.totalMessages,
    this.avatarUrl,
    this.shortIntro,
    this.lastActiveAt,
    this.createdAt,
    this.modelCode,
    this.personaVersion,
  });

  factory Agent.fromJson(Map<String, dynamic> json) => Agent(
        id: _int(json['id']),
        name: json['name'] as String? ?? '未命名',
        status: json['status'] as String? ?? 'ACTIVE',
        isDefault: json['isDefault'] == true,
        totalMessages: _int(json['totalMessages']),
        avatarUrl: json['avatarUrl'] as String?,
        shortIntro: json['shortIntro'] as String?,
        lastActiveAt: _time(json['lastActiveAt']),
        createdAt: _time(json['createdAt']),
        modelCode: json['modelCode'] as String?,
        personaVersion: json['personaVersion'] is int
            ? json['personaVersion'] as int
            : null,
      );

  final int id;
  final String name;

  /// `ACTIVE` / `ARCHIVED` / `DELETED`。库里是这三个值，接口只放前两个。
  final String status;
  final bool isDefault;
  final int totalMessages;
  final String? avatarUrl;
  final String? shortIntro;
  final DateTime? lastActiveAt;
  final DateTime? createdAt;
  final String? modelCode;

  /// 当前人格版本号。为 null 表示这个人格还没被编辑过（v1 是建档时生成的）。
  final int? personaVersion;

  bool get isArchived => status == 'ARCHIVED';

  /// 列表用的副标题。优先简介，没有就用最后活跃时间——
  /// 空着一行会让卡片高度不一致，滚动时更难扫读。
  String? get subtitle {
    if (shortIntro != null && shortIntro!.trim().isNotEmpty) {
      return shortIntro;
    }
    return null;
  }
}

/// `GET /agents` 的响应（`AgentListView`，无分页游标，只有 `hasMore`）。
class AgentList {
  const AgentList({required this.items, required this.hasMore});

  factory AgentList.fromJson(Map<String, dynamic> json) => AgentList(
        items: (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(Agent.fromJson)
            .toList(growable: false),
        hasMore: json['hasMore'] == true,
      );

  final List<Agent> items;
  final bool hasMore;
}

/// 成长档案（`GrowthView`）。
///
/// **刻意只有三个计数与一个文字小结**：产品红线是不做游戏化——没有等级、
/// 经验值、亲密度、进度环。一旦有「能涨的数字」，用户就会为了让数字涨而聊，
/// 那就不再是「让智能持续进化」而是养成游戏。
class Growth {
  const Growth({
    required this.agentId,
    required this.interactionCount,
    required this.memoryCount,
    required this.knowledgeDocCount,
    required this.familiarTopics,
    this.growthSummary,
    this.lastUpdatedAt,
  });

  factory Growth.fromJson(Map<String, dynamic> json) => Growth(
        agentId: _int(json['agentId']),
        interactionCount: _int(json['interactionCount']),
        memoryCount: _int(json['memoryCount']),
        knowledgeDocCount: _int(json['knowledgeDocCount']),
        familiarTopics: (json['familiarTopics'] as List<dynamic>? ?? const [])
            .whereType<String>()
            .toList(growable: false),
        growthSummary: json['growthSummary'] as String?,
        lastUpdatedAt: _time(json['lastUpdatedAt']),
      );

  final int agentId;

  /// 已完成的助手回复条数（不是「对话轮次」：一轮里可能重生成过几次）。
  final int interactionCount;

  /// 处于 `ACTIVE` 的记忆条数。待确认与已失效的不算。
  final int memoryCount;

  /// 解析就绪的知识文档数。
  final int knowledgeDocCount;

  /// 它最熟悉的话题，按权重降序，最多 10 个。
  final List<String> familiarTopics;

  /// 一句话的小结。**当前后端不产出**（没有写这个字段的 JobHandler），
  /// 所以界面上不能假设它一定有值。
  final String? growthSummary;

  final DateTime? lastUpdatedAt;

  /// 是否已经产生过任何交互。没有的话成长档案应当显示引导而不是三个 0。
  bool get hasStarted => interactionCount > 0 || memoryCount > 0;
}

/// 人格（`PersonaView`）。
class Persona {
  const Persona({
    required this.agentId,
    required this.versionNo,
    required this.personalityTraits,
    required this.behaviorRules,
    required this.isUserEdited,
    this.identityText,
    this.backgroundStory,
    this.speakingStyle,
    this.greetingText,
    this.updatedAt,
  });

  factory Persona.fromJson(Map<String, dynamic> json) => Persona(
        agentId: _int(json['agentId']),
        versionNo: _int(json['versionNo']),
        personalityTraits: _strings(json['personalityTraits']),
        behaviorRules: _strings(json['behaviorRules']),
        isUserEdited: json['isUserEdited'] == true,
        identityText: json['identityText'] as String?,
        backgroundStory: json['backgroundStory'] as String?,
        speakingStyle: json['speakingStyle'] as String?,
        greetingText: json['greetingText'] as String?,
        updatedAt: _time(json['updatedAt']),
      );

  final int agentId;
  final int versionNo;
  final List<String> personalityTraits;
  final List<String> behaviorRules;

  /// 是否被用户亲手改过。为 false 表示还是引导式生成（或建档默认）的原文。
  final bool isUserEdited;

  final String? identityText;
  final String? backgroundStory;
  final String? speakingStyle;
  final String? greetingText;
  final DateTime? updatedAt;
}

/// 一个人格版本的快照（`PersonaVersionView`）。
class PersonaVersion {
  const PersonaVersion({
    required this.versionNo,
    required this.changeType,
    required this.createdAt,
    this.changedBy,
    this.snapshot,
  });

  factory PersonaVersion.fromJson(Map<String, dynamic> json) => PersonaVersion(
        versionNo: _int(json['versionNo']),
        changeType: json['changeType'] as String? ?? 'GUIDED',
        createdAt: _time(json['createdAt']),
        changedBy: json['changedBy'] is int ? json['changedBy'] as int : null,
        snapshot: json['snapshot'] is Map<String, dynamic>
            ? json['snapshot'] as Map<String, dynamic>
            : null,
      );

  final int versionNo;

  /// `GUIDED` / `MANUAL_EDIT` / `REGENERATE` / `ROLLBACK`。
  final String changeType;
  final DateTime? createdAt;
  final int? changedBy;
  final Map<String, dynamic>? snapshot;

  /// 时间线上的一句话。版本号本身没有意义，用户关心的是「这一版发生了什么」。
  String get changeLabel => switch (changeType) {
        'GUIDED' => '按你的回答生成',
        'MANUAL_EDIT' => '你手动改过',
        'REGENERATE' => '重新生成',
        'ROLLBACK' => '回滚到这一版',
        _ => '系统更新',
      };
}

/// 版本列表（`GET /agents/{id}/persona/versions` 直接返回数组）。
class PersonaVersionList {
  const PersonaVersionList(this.items);

  factory PersonaVersionList.fromJson(Object? json) => PersonaVersionList(
        json is List
            ? json
                .whereType<Map<String, dynamic>>()
                .map(PersonaVersion.fromJson)
                .toList(growable: false)
            : const [],
      );

  final List<PersonaVersion> items;
}

/// Agent 运行参数（`GET /agents/{id}/settings`）。
class AgentSettings {
  const AgentSettings({
    this.temperature,
    this.maxOutputTokens,
    this.historyMessageLimit,
    this.memoryEnabled,
    this.knowledgeEnabled,
    this.autoTtsEnabled,
    this.extraPrompt,
  });

  factory AgentSettings.fromJson(Map<String, dynamic> json) {
    final rawTemp = json['temperature'];
    return AgentSettings(
      temperature: rawTemp is num ? rawTemp.toDouble() : null,
      maxOutputTokens: _intOrNull(json['maxOutputTokens']),
      historyMessageLimit: _intOrNull(json['historyMessageLimit']),
      memoryEnabled: json['memoryEnabled'] as bool?,
      knowledgeEnabled: json['knowledgeEnabled'] as bool?,
      autoTtsEnabled: json['autoTtsEnabled'] as bool?,
      extraPrompt: json['extraPrompt'] as String?,
    );
  }

  final double? temperature;
  final int? maxOutputTokens;
  final int? historyMessageLimit;
  final bool? memoryEnabled;
  final bool? knowledgeEnabled;
  final bool? autoTtsEnabled;
  final String? extraPrompt;
}

/// 平台模型目录项（`ModelView`）。
class ModelInfo {
  const ModelInfo({
    required this.id,
    required this.code,
    required this.displayName,
    required this.modelType,
    this.providerCode,
    this.contextWindow,
    this.maxOutputTokens,
    this.capabilities = const [],
    this.inputPricePer1k,
    this.outputPricePer1k,
    this.currency,
    this.isDefault = false,
    this.credentialMode = 'PLATFORM',
  });

  factory ModelInfo.fromJson(Map<String, dynamic> json) => ModelInfo(
        id: _int(json['id']),
        code: json['code'] as String? ?? '',
        displayName: json['displayName'] as String? ?? '',
        modelType: json['modelType'] as String? ?? 'LLM',
        providerCode: json['providerCode'] as String?,
        contextWindow: _intOrNull(json['contextWindow']),
        maxOutputTokens: _intOrNull(json['maxOutputTokens']),
        capabilities: (json['capabilities'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(ModelCapability.fromJson)
            .toList(growable: false),
        inputPricePer1k: _doubleOrNull(json['inputPricePer1k']),
        outputPricePer1k: _doubleOrNull(json['outputPricePer1k']),
        currency: json['currency'] as String?,
        isDefault: json['isDefault'] == true,
        credentialMode: json['credentialMode'] as String? ?? 'PLATFORM',
      );

  final int id;
  final String code;
  final String displayName;
  final String modelType;
  final String? providerCode;
  final int? contextWindow;
  final int? maxOutputTokens;
  final List<ModelCapability> capabilities;
  final double? inputPricePer1k;
  final double? outputPricePer1k;
  final String? currency;
  final bool isDefault;

  /// `PLATFORM` / `BYOK` / `BOTH`。只有 `BOTH` 的模型能用用户自己的 Key。
  final String credentialMode;

  bool get allowsByok => credentialMode == 'BYOK' || credentialMode == 'BOTH';

  /// 是否具备某项能力。能力名形如 `CHAT` / `VISION` / `EMBEDDING`。
  bool supports(String capability) =>
      capabilities.any((c) => c.capability == capability);
}

/// 模型能力项（`ModelCapabilityView`）。
class ModelCapability {
  const ModelCapability({
    required this.capability,
    this.level,
    this.remark,
  });

  factory ModelCapability.fromJson(Map<String, dynamic> json) => ModelCapability(
        capability: json['capability'] as String? ?? '',
        level: json['level'] as String?,
        remark: json['remark'] as String?,
      );

  final String capability;

  /// `FULL` / `PARTIAL` / `NONE`。同一个 `VISION`，有的模型只是能读图不能画图。
  final String? level;
  final String? remark;
}

/// 模型目录响应（`ModelListView`）。
class ModelList {
  const ModelList(this.items);

  factory ModelList.fromJson(Map<String, dynamic> json) => ModelList(
        (json['items'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(ModelInfo.fromJson)
            .toList(growable: false),
      );

  final List<ModelInfo> items;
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

double? _doubleOrNull(Object? raw) {
  if (raw is num) {
    return raw.toDouble();
  }
  if (raw is String) {
    return double.tryParse(raw);
  }
  return null;
}

DateTime? _time(Object? raw) {
  if (raw is String && raw.isNotEmpty) {
    return DateTime.tryParse(raw);
  }
  return null;
}

List<String> _strings(Object? raw) {
  if (raw is List) {
    return raw.whereType<String>().toList(growable: false);
  }
  return const [];
}
