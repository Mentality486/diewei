import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/agent.dart';

/// 成长页签（原型 P-50 / P-51 / P-52）。
///
/// 这里刻意**没有任何可以增长的数字游戏化元素**：没有等级、没有经验值、
/// 没有进度环、没有称号、没有亲密度。只有三个真实计数（对话轮次、记忆条数、
/// 文档数）、它熟悉的主题、以及人格版本的时间线。
///
/// 理由写进 DECISION_LOG 的是这一句：一旦界面上有能涨的数字，用户就会为了让
/// 数字涨而说话，这会把「记得你」变成「刷分」，性质就变了。
class GrowthTab extends StatefulWidget {
  const GrowthTab({super.key, required this.state});

  final AppState state;

  @override
  State<GrowthTab> createState() => _GrowthTabState();
}

class _GrowthTabState extends State<GrowthTab> {
  Future<Growth>? _growth;
  Future<Persona>? _persona;
  Future<PersonaVersionList>? _versions;

  /// 当前数据对应的 Agent。
  ///
  /// 不能拿 `oldWidget.state.currentAgent` 与 `widget.state.currentAgent` 比：
  /// 两者是同一个 `AppState`，读到的永远是最新值，比较恒为「没变」。
  int? _boundAgentId;

  @override
  void initState() {
    super.initState();
    _bind();
  }

  @override
  void didUpdateWidget(GrowthTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (_boundAgentId != widget.state.currentAgent?.id) {
      _bind();
    }
  }

  void _bind() {
    final agent = widget.state.currentAgent;
    _boundAgentId = agent?.id;
    if (agent == null) {
      _growth = null;
      _persona = null;
      _versions = null;
      return;
    }
    _growth = widget.state.agents.growth(agent.id);
    _persona = widget.state.agents.persona(agent.id);
    _versions = widget.state.agents.personaVersions(agent.id);
  }

  void _reload() {
    setState(_bind);
  }

  @override
  Widget build(BuildContext context) {
    final agent = widget.state.currentAgent;
    if (agent == null) {
      return Scaffold(
        appBar: AppBar(title: const Text('成长')),
        body: StateViews.empty(
          icon: Icons.eco_outlined,
          title: '还没有 Agent',
          body: '先创建一个 Agent，它才开始积累与你有关的记忆。',
        ),
      );
    }
    return Scaffold(
      appBar: AppBar(
        title: const Text('成长'),
        actions: [
          IconButton(
            onPressed: _reload,
            icon: const Icon(Icons.refresh),
            tooltip: '刷新',
          ),
        ],
      ),
      body: RefreshIndicator(
        onRefresh: () async => _reload(),
        child: ListView(
          padding: const EdgeInsets.all(AppTheme.gap),
          children: [
            _GrowthCard(agent: agent, growth: _growth!, onRetry: _reload),
            const SizedBox(height: AppTheme.gap),
            _PersonaCard(
              state: widget.state,
              agentId: agent.id,
              persona: _persona!,
              onChanged: _reload,
            ),
            const SizedBox(height: AppTheme.gap),
            _VersionCard(
              state: widget.state,
              agentId: agent.id,
              versions: _versions!,
              onRolledBack: _reload,
            ),
            const SizedBox(height: AppTheme.gapLarge),
            const _GrowthDisclaimer(),
          ],
        ),
      ),
    );
  }
}

class _GrowthCard extends StatelessWidget {
  const _GrowthCard({
    required this.agent,
    required this.growth,
    required this.onRetry,
  });

  final Agent agent;
  final Future<Growth> growth;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<Growth>(
      future: growth,
      builder: (context, snapshot) {
        final scheme = Theme.of(context).colorScheme;
        if (snapshot.connectionState == ConnectionState.waiting) {
          return SizedBox(
            height: 180,
            child: StateViews.loading(hint: '正在读取成长档案…'),
          );
        }
        if (snapshot.hasError) {
          return StateViews.error(snapshot.error!, onRetry: onRetry);
        }
        final data = snapshot.requireData;
        return Card(
          child: Padding(
            padding: const EdgeInsets.all(AppTheme.gap),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    _Avatar(name: agent.name, url: agent.avatarUrl),
                    const SizedBox(width: AppTheme.gapSmall),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            agent.name,
                            style: const TextStyle(
                              fontSize: 16,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          Text(
                            data.hasStarted
                                ? '我们从 ${Timestamps.relative(agent.createdAt)}开始聊'
                                : '还没开始聊',
                            style: TextStyle(
                              fontSize: 12,
                              color: scheme.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: AppTheme.gap),
                const Divider(),
                const SizedBox(height: AppTheme.gapSmall),
                Row(
                  children: [
                    _Stat(label: '对话轮次', value: data.interactionCount),
                    _Stat(label: '记住的事', value: data.memoryCount),
                    _Stat(label: '知识文档', value: data.knowledgeDocCount),
                  ],
                ),
                if (data.familiarTopics.isNotEmpty) ...[
                  const SizedBox(height: AppTheme.gap),
                  Text(
                    '它熟悉的主题',
                    style: TextStyle(
                      fontSize: 12,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    children: [
                      for (final topic in data.familiarTopics)
                        Chip(
                          label: Text(topic),
                          visualDensity: VisualDensity.compact,
                        ),
                    ],
                  ),
                ],
                if ((data.growthSummary ?? '').trim().isNotEmpty) ...[
                  const SizedBox(height: AppTheme.gap),
                  Container(
                    width: double.infinity,
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: scheme.primaryContainer.withValues(alpha: 0.4),
                      borderRadius: BorderRadius.circular(AppTheme.radius),
                    ),
                    child: Text(
                      data.growthSummary!.trim(),
                      style: const TextStyle(fontSize: 13, height: 1.6),
                    ),
                  ),
                ],
              ],
            ),
          ),
        );
      },
    );
  }
}

class _Stat extends StatelessWidget {
  const _Stat({required this.label, required this.value});

  final String label;
  final int value;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Expanded(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            Numbers.grouped(value),
            style: const TextStyle(fontSize: 24, fontWeight: FontWeight.w600),
          ),
          Text(
            label,
            style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
          ),
        ],
      ),
    );
  }
}

class _PersonaCard extends StatelessWidget {
  const _PersonaCard({
    required this.state,
    required this.agentId,
    required this.persona,
    required this.onChanged,
  });

  final AppState state;
  final int agentId;
  final Future<Persona> persona;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<Persona>(
      future: persona,
      builder: (context, snapshot) {
        final scheme = Theme.of(context).colorScheme;
        if (snapshot.connectionState == ConnectionState.waiting) {
          return SizedBox(
            height: 140,
            child: StateViews.loading(hint: '正在读取它现在的样子…'),
          );
        }
        if (snapshot.hasError) {
          return StateViews.error(snapshot.error!, onRetry: onChanged);
        }
        final data = snapshot.requireData;
        return Card(
          child: Padding(
            padding: const EdgeInsets.all(AppTheme.gap),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const Expanded(
                      child: Text(
                        '它现在是这样',
                        style: TextStyle(
                          fontSize: 15,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                    Text(
                      '第 ${data.versionNo} 版',
                      style: TextStyle(
                        fontSize: 12,
                        color: scheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: AppTheme.gapSmall),
                if ((data.identityText ?? '').trim().isNotEmpty) ...[
                  Text(
                    data.identityText!.trim(),
                    style: const TextStyle(fontSize: 13, height: 1.7),
                  ),
                  const SizedBox(height: AppTheme.gapSmall),
                ],
                if (data.personalityTraits.isNotEmpty) ...[
                  Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    children: [
                      for (final trait in data.personalityTraits)
                        Chip(
                          label: Text(trait),
                          visualDensity: VisualDensity.compact,
                        ),
                    ],
                  ),
                  const SizedBox(height: AppTheme.gapSmall),
                ],
                if (data.behaviorRules.isNotEmpty) ...[
                  Text(
                    '它给自己定的规矩',
                    style: TextStyle(
                      fontSize: 12,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                  const SizedBox(height: 4),
                  for (final rule in data.behaviorRules)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 4),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '· ',
                            style: TextStyle(color: scheme.onSurfaceVariant),
                          ),
                          Expanded(
                            child: Text(
                              rule,
                              style: const TextStyle(fontSize: 13, height: 1.6),
                            ),
                          ),
                        ],
                      ),
                    ),
                ],
              ],
            ),
          ),
        );
      },
    );
  }
}

class _VersionCard extends StatelessWidget {
  const _VersionCard({
    required this.state,
    required this.agentId,
    required this.versions,
    required this.onRolledBack,
  });

  final AppState state;
  final int agentId;
  final Future<PersonaVersionList> versions;
  final VoidCallback onRolledBack;

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<PersonaVersionList>(
      future: versions,
      builder: (context, snapshot) {
        final scheme = Theme.of(context).colorScheme;
        if (snapshot.connectionState == ConnectionState.waiting) {
          return SizedBox(
            height: 120,
            child: StateViews.loading(hint: '正在读取版本记录…'),
          );
        }
        if (snapshot.hasError) {
          return StateViews.error(snapshot.error!, onRetry: onRolledBack);
        }
        final items = snapshot.requireData.items;
        return Card(
          child: Padding(
            padding: const EdgeInsets.all(AppTheme.gap),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  '它变过的样子',
                  style: TextStyle(fontSize: 15, fontWeight: FontWeight.w600),
                ),
                const SizedBox(height: 2),
                Text(
                  '每次人格变化都会留一份快照，可以退回任何一版。',
                  style: TextStyle(
                    fontSize: 12,
                    color: scheme.onSurfaceVariant,
                    height: 1.5,
                  ),
                ),
                const SizedBox(height: AppTheme.gapSmall),
                if (items.isEmpty)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 12),
                    child: Text(
                      '还没有版本记录',
                      style: TextStyle(
                        fontSize: 13,
                        color: scheme.onSurfaceVariant,
                      ),
                    ),
                  ),
                for (var i = 0; i < items.length; i++)
                  _VersionTile(
                    state: state,
                    agentId: agentId,
                    version: items[i],
                    isLatest: i == 0,
                    current: items.isEmpty ? null : items.first,
                    onRolledBack: onRolledBack,
                  ),
              ],
            ),
          ),
        );
      },
    );
  }
}

class _VersionTile extends StatelessWidget {
  const _VersionTile({
    required this.state,
    required this.agentId,
    required this.version,
    required this.isLatest,
    required this.current,
    required this.onRolledBack,
  });

  final AppState state;
  final int agentId;
  final PersonaVersion version;
  final bool isLatest;
  final PersonaVersion? current;
  final VoidCallback onRolledBack;

  /// 把本版快照与「当前版本」（时间线第一条）逐字段比对，返回变化的中文维度名。
  /// 只比较人格真正承载的字段，缺失一律按空处理，避免 null 与空串误判。
  List<String> _changesVsCurrent() {
    final cur = current;
    if (cur == null) {
      return const [];
    }
    final a = version.snapshot ?? const <String, dynamic>{};
    final b = cur.snapshot ?? const <String, dynamic>{};
    String s(Map<String, dynamic> m, String k) =>
        (m[k] as String? ?? '').trim();
    String l(Map<String, dynamic> m, String k) =>
        (m[k] as List<dynamic>? ?? []).whereType<String>().join('|');
    final out = <String>[];
    if (s(a, 'identityText') != s(b, 'identityText')) out.add('身份');
    if (s(a, 'backgroundStory') != s(b, 'backgroundStory')) out.add('背景');
    if (s(a, 'speakingStyle') != s(b, 'speakingStyle')) out.add('说话方式');
    if (s(a, 'greetingText') != s(b, 'greetingText')) out.add('开场白');
    if (l(a, 'personalityTraits') != l(b, 'personalityTraits')) out.add('性格');
    if (l(a, 'behaviorRules') != l(b, 'behaviorRules')) out.add('规矩');
    return out;
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return InkWell(
      borderRadius: BorderRadius.circular(AppTheme.radius),
      onTap: () => _showSnapshot(context),
      onLongPress: isLatest ? null : () => _confirmRollback(context),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 10),
        child: Row(
          children: [
            Container(
              width: 8,
              height: 8,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: isLatest ? scheme.primary : scheme.outlineVariant,
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '第 ${version.versionNo} 版 · ${version.changeLabel}',
                    style: const TextStyle(fontSize: 13),
                  ),
                  Text(
                    Timestamps.dateTime(version.createdAt),
                    style: TextStyle(
                      fontSize: 11,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ),
            ),
            if (!isLatest)
              TextButton(
                onPressed: () => _confirmRollback(context),
                style: TextButton.styleFrom(
                  visualDensity: VisualDensity.compact,
                  padding: const EdgeInsets.symmetric(horizontal: 10),
                  minimumSize: const Size(0, 36),
                ),
                child: const Text('退回'),
              ),
          ],
        ),
      ),
    );
  }

  void _showSnapshot(BuildContext context) {
    final snapshot = version.snapshot ?? const <String, dynamic>{};
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) {
        final scheme = Theme.of(sheetContext).colorScheme;
        final traits = (snapshot['personalityTraits'] as List<dynamic>? ?? [])
            .whereType<String>()
            .toList(growable: false);
        final rules = (snapshot['behaviorRules'] as List<dynamic>? ?? [])
            .whereType<String>()
            .toList(growable: false);
        String text(String key) => (snapshot[key] as String? ?? '').trim();
        return SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(
              AppTheme.gap,
              0,
              AppTheme.gap,
              AppTheme.gap,
            ),
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '第 ${version.versionNo} 版的样子',
                    style: const TextStyle(
                      fontSize: 17,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  Text(
                    version.changeLabel,
                    style: TextStyle(
                      fontSize: 12,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                  if (!isLatest)
                    _DiffHint(changes: _changesVsCurrent()),
                  const SizedBox(height: AppTheme.gap),
                  for (final entry in {
                    '身份': text('identityText'),
                    '背景': text('backgroundStory'),
                    '说话方式': text('speakingStyle'),
                    '开场白': text('greetingText'),
                  }.entries)
                    if (entry.value.isNotEmpty) ...[
                      _Label(entry.key),
                      Text(
                        entry.value,
                        style: const TextStyle(fontSize: 13, height: 1.7),
                      ),
                      const SizedBox(height: AppTheme.gapSmall),
                    ],
                  if (traits.isNotEmpty) ...[
                    const _Label('性格'),
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        for (final trait in traits)
                          Chip(
                            label: Text(trait),
                            visualDensity: VisualDensity.compact,
                          ),
                      ],
                    ),
                    const SizedBox(height: AppTheme.gapSmall),
                  ],
                  if (rules.isNotEmpty) ...[
                    const _Label('规矩'),
                    for (final rule in rules)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 4),
                        child: Text(
                          '· $rule',
                          style: const TextStyle(fontSize: 13, height: 1.6),
                        ),
                      ),
                  ],
                  const SizedBox(height: AppTheme.gap),
                  Text(
                    '这一版只读。要回到这一版，点时间线里的「退回」，或长按那一条。',
                    style: TextStyle(
                      fontSize: 12,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  Future<void> _confirmRollback(BuildContext context) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: Text('退回第 ${version.versionNo} 版？'),
        content: const Text(
          '现在的版本不会丢，会作为新的一版留在时间线里。'
          '退回之后，它跟你说话的方式、守的规矩都会变成那一版。',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: const Text('退回'),
          ),
        ],
      ),
    );
    if (confirmed != true || !context.mounted) {
      return;
    }
    try {
      await state.agents.rollbackPersona(agentId, version.versionNo);
      if (!context.mounted) {
        return;
      }
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('已退回第 ${version.versionNo} 版')),
      );
      onRolledBack();
    } on ApiException catch (e) {
      if (!context.mounted) {
        return;
      }
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(e.toDisplayString())),
      );
    }
  }
}

class _Label extends StatelessWidget {
  const _Label(this.text);

  final String text;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 2),
      child: Text(
        text,
        style: TextStyle(
          fontSize: 12,
          color: Theme.of(context).colorScheme.onSurfaceVariant,
        ),
      ),
    );
  }
}

class _DiffHint extends StatelessWidget {
  const _DiffHint({required this.changes});

  final List<String> changes;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      margin: const EdgeInsets.only(top: 8),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
      decoration: BoxDecoration(
        color: scheme.secondaryContainer.withValues(alpha: 0.5),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Text(
        changes.isEmpty
            ? '与当前版本相比：没有差异'
            : '与当前版本相比：${changes.join('、')} 有变化',
        style: TextStyle(
          fontSize: 12,
          color: scheme.onSecondaryContainer,
          height: 1.5,
        ),
      ),
    );
  }
}

class _GrowthDisclaimer extends StatelessWidget {
  const _GrowthDisclaimer();

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerHighest.withValues(alpha: 0.4),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Text(
        '这里没有等级、经验值或亲密度。它变得更懂你，是记忆和人格的积累，'
        '不是数值的增长——所以这里只显示能数得清的东西。',
        style: TextStyle(
          fontSize: 12,
          height: 1.7,
          color: scheme.onSurfaceVariant,
        ),
      ),
    );
  }
}

class _Avatar extends StatelessWidget {
  const _Avatar({required this.name, this.url});

  final String name;
  final String? url;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final trimmed = (url ?? '').trim();
    return CircleAvatar(
      radius: 20,
      backgroundColor: scheme.primaryContainer,
      foregroundImage: trimmed.isEmpty ? null : NetworkImage(trimmed),
      child: Text(
        name.isEmpty ? '?' : name.characters.first,
        style: TextStyle(
          fontSize: 15,
          fontWeight: FontWeight.w600,
          color: scheme.onPrimaryContainer,
        ),
      ),
    );
  }
}
