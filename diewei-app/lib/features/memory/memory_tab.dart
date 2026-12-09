import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/memory.dart';
import 'memory_detail_page.dart';
import 'memory_editor.dart';

/// 记忆页签。
///
/// 三块内容：概览（P-40）、待确认（P-42）、冲突（P-45），用顶部 TabBar 切。
/// **默认落在概览**而不是待确认——待确认是「需要你动手」的事，
/// 一进页面就给用户派任务会让他觉得这是个工作台而不是伴侣。
class MemoryTab extends StatefulWidget {
  const MemoryTab({super.key, required this.state});

  final AppState state;

  @override
  State<MemoryTab> createState() => _MemoryTabState();
}

class _MemoryTabState extends State<MemoryTab>
    with SingleTickerProviderStateMixin {
  late final TabController _tabs = TabController(length: 3, vsync: this);

  MemoryPage? _page;
  Object? _error;
  bool _loading = false;
  PendingMemoryList? _pending;
  ConflictList? _conflicts;
  String? _searchQuery;
  MemorySearchPage? _searchHits;

  /// 「全部」标签页里当前选中的类型筛选（null = 全部类型）。
  String? _typeFilter;

  /// 当前数据对应的 Agent（见 growth_tab 里同名字段的说明）。
  int? _boundAgentId;

  @override
  void initState() {
    super.initState();
    _reload();
  }

  @override
  void didUpdateWidget(MemoryTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (_boundAgentId != widget.state.currentAgent?.id) {
      _page = null;
      _pending = null;
      _conflicts = null;
      _searchHits = null;
      _reload();
    }
  }

  @override
  void dispose() {
    _tabs.dispose();
    super.dispose();
  }

  Future<void> _reload() async {
    final agent = widget.state.currentAgent;
    _boundAgentId = agent?.id;
    if (agent == null) {
      return;
    }
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final results = await Future.wait([
        widget.state.memories.list(agent.id, limit: 50),
        widget.state.memories.pending(agent.id),
        widget.state.memories.conflicts(agent.id),
      ]);
      if (!mounted) {
        return;
      }
      setState(() {
        _page = results[0] as MemoryPage;
        _pending = results[1] as PendingMemoryList;
        _conflicts = results[2] as ConflictList;
      });
    } catch (e) {
      if (!mounted) {
        return;
      }
      setState(() => _error = e);
    } finally {
      if (mounted) {
        setState(() => _loading = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final agent = widget.state.currentAgent;
    if (agent == null) {
      return Scaffold(
        appBar: AppBar(title: const Text('记忆')),
        body: StateViews.empty(
          icon: Icons.psychology_outlined,
          title: '还没有 Agent',
          body: '记忆是挂在 Agent 身上的。先创建一个，它才会开始记事。',
        ),
      );
    }

    final pendingCount = _pending?.items.length ?? 0;
    final conflictCount = _conflicts?.items.length ?? 0;

    return Scaffold(
      appBar: AppBar(
        title: const Text('记忆'),
        bottom: TabBar(
          controller: _tabs,
          tabs: [
            const Tab(text: '全部'),
            Tab(
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text('待确认'),
                  if (pendingCount > 0) ...[
                    const SizedBox(width: 4),
                    _Dot(count: pendingCount),
                  ],
                ],
              ),
            ),
            Tab(
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text('冲突'),
                  if (conflictCount > 0) ...[
                    const SizedBox(width: 4),
                    _Dot(count: conflictCount, warn: true),
                  ],
                ],
              ),
            ),
          ],
        ),
        actions: [
          IconButton(
            tooltip: '搜索记忆',
            icon: const Icon(Icons.search),
            onPressed: () => _showSearch(context, agent.id),
          ),
          IconButton(
            tooltip: '手动添加一条记忆',
            icon: const Icon(Icons.add),
            onPressed: () => _openEditor(context, agent.id),
          ),
          const SizedBox(width: 4),
        ],
      ),
      body: _loading && _page == null
          ? StateViews.loading(hint: '正在读取记忆…')
          : _error != null && _page == null
              ? StateViews.error(_error!, onRetry: _reload)
              : TabBarView(
                  controller: _tabs,
                  children: [
                    _buildAll(context, agent.id),
                    _buildPending(context, agent.id),
                    _buildConflicts(context, agent.id),
                  ],
                ),
    );
  }

  // ── 全部 ────────────────────────────────────────────────────

  Widget _buildAll(BuildContext context, int agentId) {
    final page = _page;
    if (page == null || page.items.isEmpty) {
      return StateViews.empty(
        icon: Icons.psychology_outlined,
        title: '它还没记住什么',
        body: '多聊几轮，反复出现的偏好会被自动沉淀成记忆。你也可以直接手动加一条。',
        actionLabel: '手动添加',
        onAction: () => _openEditor(context, agentId),
      );
    }

    // 按类型分组（用于筛选栏与分组标题）。
    final grouped = <String, List<Memory>>{};
    for (final memory in page.items) {
      grouped.putIfAbsent(memory.typeLabel, () => <Memory>[]).add(memory);
    }

    // 有多个类型时才给筛选栏：只有一个类型时筛选毫无意义，只会占地方。
    final showFilter = grouped.length > 1;
    // 选中的类型可能因为数据刷新而消失，此时回落到「全部」。
    final activeFilter =
        (_typeFilter != null && grouped.containsKey(_typeFilter))
            ? _typeFilter
            : null;

    final visible = activeFilter == null
        ? page.items
        : grouped[activeFilter] ?? const <Memory>[];

    return RefreshIndicator(
      onRefresh: _reload,
      child: ListView(
        padding: const EdgeInsets.symmetric(vertical: AppTheme.gapSmall),
        children: [
          if (showFilter)
            SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              padding: const EdgeInsets.fromLTRB(
                AppTheme.gap,
                0,
                AppTheme.gap,
                AppTheme.gapSmall,
              ),
              child: Row(
                children: [
                  _TypeChip(
                    label: '全部',
                    count: page.items.length,
                    selected: activeFilter == null,
                    onTap: () => setState(() => _typeFilter = null),
                  ),
                  for (final entry in grouped.entries) ...[
                    const SizedBox(width: 8),
                    _TypeChip(
                      label: entry.key,
                      count: entry.value.length,
                      selected: activeFilter == entry.key,
                      onTap: () => setState(() => _typeFilter = entry.key),
                    ),
                  ],
                ],
              ),
            ),
          // 有筛选栏且选了具体类型时，不再重复分组标题——筛选本身就是分组。
          if (!showFilter || activeFilter == null)
            for (final entry in grouped.entries) ...[
              if (activeFilter == null && grouped.length > 1)
                Padding(
                  padding: const EdgeInsets.fromLTRB(
                    AppTheme.gap,
                    AppTheme.gap,
                    AppTheme.gap,
                    6,
                  ),
                  child: Text(
                    entry.key,
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                    ),
                  ),
                ),
              for (final memory in entry.value) _tile(context, agentId, memory),
            ]
          else
            for (final memory in visible) _tile(context, agentId, memory),
          const SizedBox(height: 72),
        ],
      ),
    );
  }

  Widget _tile(BuildContext context, int agentId, Memory memory) {
    return _MemoryTile(
      memory: memory,
      onTap: () => _openDetail(context, agentId, memory),
      onEdit: () => _openEditor(context, agentId, existing: memory),
      onToggleLock: () async {
        await widget.state.memories.lock(agentId, [memory.id], !memory.isLocked);
        await _reload();
      },
      onDelete: () => _confirmDelete(context, memory),
    );
  }

  Future<void> _openDetail(
    BuildContext context,
    int agentId,
    Memory memory,
  ) async {
    await Navigator.of(context).push<void>(
      MaterialPageRoute(
        builder: (_) => MemoryDetailPage(
          state: widget.state,
          agentId: agentId,
          memory: memory,
          onChanged: _reload,
        ),
      ),
    );
  }

  // ── 待确认 ──────────────────────────────────────────────────

  Widget _buildPending(BuildContext context, int agentId) {
    final pending = _pending;
    if (pending == null || pending.items.isEmpty) {
      return StateViews.empty(
        icon: Icons.task_alt,
        title: '没有待确认的记忆',
        body: '当它从对话里听出一些还不确定的偏好时，会放在这里问你一句。'
            '你确认后才会写进长期记忆。',
      );
    }
    return RefreshIndicator(
      onRefresh: _reload,
      child: ListView.separated(
        padding: const EdgeInsets.all(AppTheme.gap),
        itemCount: pending.items.length,
        separatorBuilder: (_, _) => const SizedBox(height: AppTheme.gapSmall),
        itemBuilder: (context, index) {
          final item = pending.items[index];
          return _PendingCard(
            item: item,
            onConfirm: () async {
              await widget.state.memories
                  .confirm(item.memory.id, editedContent: null);
              await _reload();
            },
            onReject: () async {
              await widget.state.memories.reject(item.memory.id);
              await _reload();
            },
            onEdit: () => _openEditor(
              context,
              agentId,
              existing: item.memory,
            ),
          );
        },
      ),
    );
  }

  // ── 冲突 ────────────────────────────────────────────────────

  Widget _buildConflicts(BuildContext context, int agentId) {
    final conflicts = _conflicts;
    if (conflicts == null || conflicts.items.isEmpty) {
      return StateViews.empty(
        icon: Icons.compare_arrows,
        title: '没有冲突',
        body: '如果它听到两种互相矛盾的说法（比如你换了工作），会放在这里让你裁决。',
      );
    }
    return RefreshIndicator(
      onRefresh: _reload,
      child: ListView.separated(
        padding: const EdgeInsets.all(AppTheme.gap),
        itemCount: conflicts.items.length,
        separatorBuilder: (_, _) => const SizedBox(height: AppTheme.gapSmall),
        itemBuilder: (context, index) => _ConflictCard(
          conflict: conflicts.items[index],
          onResolve: (winnerMemoryId, decision, corrected) async {
            await widget.state.memories.resolve(
              conflicts.items[index].id,
              winnerMemoryId: winnerMemoryId,
              decision: decision,
              correctedValue: corrected,
            );
            await _reload();
          },
        ),
      ),
    );
  }

  // ── 动作 ────────────────────────────────────────────────────

  Future<void> _openEditor(
    BuildContext context,
    int agentId, {
    Memory? existing,
  }) async {
    final saved = await showMemoryEditor(
      context: context,
      state: widget.state,
      agentId: agentId,
      existing: existing,
    );
    if (saved == true) {
      await _reload();
    }
  }

  Future<void> _confirmDelete(BuildContext context, Memory memory) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('删掉这条记忆？'),
        content: const Text(
          '删掉之后它不会再据此回答你。删除要走后台任务清理向量，'
          '可能需要几秒钟才彻底生效。',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: const Text('删除'),
          ),
        ],
      ),
    );
    if (confirmed != true) {
      return;
    }
    try {
      final task = await widget.state.memories.delete(memory.id);
      if (!context.mounted) {
        return;
      }
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            task.status == 'PENDING' ? '已提交删除，正在清理' : '已删除',
          ),
        ),
      );
      await _reload();
    } catch (e) {
      if (!context.mounted) {
        return;
      }
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('删除失败：$e')),
      );
    }
  }

  void _showSearch(BuildContext context, int agentId) {
    final input = TextEditingController();
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) => StatefulBuilder(
        builder: (sheetContext, setSheetState) {
          final hits = _searchHits;
          return Padding(
            padding: EdgeInsets.only(
              bottom: MediaQuery.viewInsetsOf(sheetContext).bottom,
            ),
            child: SizedBox(
              height: MediaQuery.sizeOf(sheetContext).height * 0.7,
              child: Column(
                children: [
                  Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: AppTheme.gap,
                    ),
                    child: TextField(
                      controller: input,
                      autofocus: true,
                      decoration: const InputDecoration(
                        hintText: '搜它记住的东西…',
                        prefixIcon: Icon(Icons.search),
                      ),
                      onSubmitted: (value) async {
                        if (_searchQuery == value) {
                          return;
                        }
                        _searchQuery = value;
                        final result =
                            await widget.state.memories.search(agentId, value);
                        if (sheetContext.mounted) {
                          setSheetState(() => _searchHits = result);
                        }
                      },
                    ),
                  ),
                  const SizedBox(height: AppTheme.gapSmall),
                  Expanded(
                    child: hits == null
                        ? StateViews.empty(
                            icon: Icons.search,
                            title: '输入关键词后回车',
                            body: '搜索走的是语义匹配，不必记得原话。',
                          )
                        : hits.items.isEmpty
                            ? StateViews.empty(
                                icon: Icons.search_off,
                                title: '没有匹配的记忆',
                                body: '换个说法试试，或者直接手动加一条。',
                              )
                            : ListView.separated(
                                padding: const EdgeInsets.all(AppTheme.gap),
                                itemCount: hits.items.length,
                                separatorBuilder: (_, _) =>
                                    const SizedBox(height: 6),
                                itemBuilder: (context, index) {
                                  final hit = hits.items[index];
                                  return ListTile(
                                    contentPadding: EdgeInsets.zero,
                                    title: Text(
                                      hit.memory.memoryContent,
                                      maxLines: 3,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    subtitle: Text(
                                      '${hit.memory.typeLabel} · 相关度 '
                                      '${Numbers.confidence(hit.score)}',
                                    ),
                                  );
                                },
                              ),
                  ),
                ],
              ),
            ),
          );
        },
      ),
    ).whenComplete(input.dispose);
  }
}

class _TypeChip extends StatelessWidget {
  const _TypeChip({
    required this.label,
    required this.count,
    required this.selected,
    required this.onTap,
  });

  final String label;
  final int count;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(16),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
        decoration: BoxDecoration(
          color: selected ? scheme.primary : scheme.surfaceContainerHighest,
          borderRadius: BorderRadius.circular(16),
          border: Border.all(
            color: selected ? scheme.primary : scheme.outlineVariant,
          ),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              label,
              style: TextStyle(
                fontSize: 12.5,
                fontWeight: selected ? FontWeight.w600 : FontWeight.normal,
                color: selected ? scheme.onPrimary : scheme.onSurface,
              ),
            ),
            const SizedBox(width: 4),
            Text(
              '$count',
              style: TextStyle(
                fontSize: 11,
                color: selected
                    ? scheme.onPrimary.withValues(alpha: 0.8)
                    : scheme.onSurfaceVariant,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _Dot extends StatelessWidget {
  const _Dot({required this.count, this.warn = false});

  final int count;
  final bool warn;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    // 只显示数字不显示「99+」：这个产品不会一次积压上百条待确认，
    // 真到那个量说明抽取策略有问题，而不是 UI 要撑住。
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 1),
      decoration: BoxDecoration(
        color: warn ? scheme.tertiary : scheme.primary,
        borderRadius: BorderRadius.circular(8),
      ),
      child: Text(
        '$count',
        style: TextStyle(
          fontSize: 10,
          fontWeight: FontWeight.w600,
          color: warn ? scheme.onTertiary : scheme.onPrimary,
        ),
      ),
    );
  }
}

class _MemoryTile extends StatelessWidget {
  const _MemoryTile({
    required this.memory,
    required this.onTap,
    required this.onEdit,
    required this.onToggleLock,
    required this.onDelete,
  });

  final Memory memory;
  final VoidCallback onTap;
  final VoidCallback onEdit;
  final VoidCallback onToggleLock;
  final VoidCallback onDelete;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return InkWell(
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(
          horizontal: AppTheme.gap,
          vertical: 10,
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    memory.isMasked ? '[敏感内容已隐藏]' : memory.memoryContent,
                    style: TextStyle(
                      fontSize: 14.5,
                      height: 1.55,
                      fontStyle: memory.isMasked ? FontStyle.italic : null,
                      color: memory.isMasked
                          ? scheme.onSurfaceVariant
                          : scheme.onSurface,
                    ),
                  ),
                  const SizedBox(height: 4),
                  Wrap(
                    spacing: 6,
                    runSpacing: 4,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      if (memory.memoryKey != null)
                        _Chip(text: memory.memoryKey!),
                      _Chip(text: '置信度 ${memory.confidenceLabel}'),
                      if (memory.isSensitive) const _Chip(text: '敏感', warn: true),
                      if (memory.isLocked) const _Chip(text: '已锁定'),
                      Text(
                        Timestamps.relative(memory.updatedAt ?? memory.createdAt),
                        style: TextStyle(
                          fontSize: 11,
                          color: scheme.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            PopupMenuButton<String>(
              icon: const Icon(Icons.more_horiz, size: 18),
              onSelected: (value) {
                switch (value) {
                  case 'edit':
                    onEdit();
                  case 'lock':
                    onToggleLock();
                  case 'delete':
                    onDelete();
                }
              },
              itemBuilder: (context) => [
                const PopupMenuItem(value: 'edit', child: Text('编辑')),
                PopupMenuItem(
                  value: 'lock',
                  child: Text(memory.isLocked ? '解锁' : '锁定'),
                ),
                const PopupMenuItem(value: 'delete', child: Text('删除')),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _Chip extends StatelessWidget {
  const _Chip({required this.text, this.warn = false});

  final String text;
  final bool warn;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1),
      decoration: BoxDecoration(
        color: (warn ? scheme.tertiaryContainer : scheme.surfaceContainerHighest)
            .withValues(alpha: 0.7),
        borderRadius: BorderRadius.circular(4),
      ),
      child: Text(
        text,
        style: TextStyle(
          fontSize: 10.5,
          color: warn ? scheme.onTertiaryContainer : scheme.onSurfaceVariant,
        ),
      ),
    );
  }
}

class _PendingCard extends StatelessWidget {
  const _PendingCard({
    required this.item,
    required this.onConfirm,
    required this.onReject,
    required this.onEdit,
  });

  final PendingMemory item;
  final VoidCallback onConfirm;
  final VoidCallback onReject;
  final VoidCallback onEdit;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.all(AppTheme.gap),
      decoration: BoxDecoration(
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            item.questionText ?? '它想记住这件事：',
            style: const TextStyle(fontSize: 14.5, height: 1.55),
          ),
          const SizedBox(height: AppTheme.gapSmall),
          Container(
            width: double.infinity,
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: scheme.surfaceContainerHighest.withValues(alpha: 0.6),
              borderRadius: BorderRadius.circular(8),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  item.memory.memoryContent,
                  style: const TextStyle(fontSize: 14, height: 1.55),
                ),
                if (item.sourceExcerpt != null) ...[
                  const SizedBox(height: 6),
                  Text(
                    // 出处是让用户判断「该不该信」的唯一依据，必须给。
                    '出处：「${item.sourceExcerpt}」',
                    style: TextStyle(
                      fontSize: 11.5,
                      height: 1.5,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(height: 6),
          Text(
            '${item.memory.typeLabel} · 可信度 ${item.memory.confidenceLabel}',
            style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
          ),
          const SizedBox(height: AppTheme.gapSmall),
          Row(
            children: [
              TextButton(onPressed: onEdit, child: const Text('改一下')),
              const Spacer(),
              TextButton(onPressed: onReject, child: const Text('不用记')),
              const SizedBox(width: 4),
              FilledButton(
                onPressed: onConfirm,
                style: FilledButton.styleFrom(
                  minimumSize: const Size(88, 40),
                ),
                child: const Text('记住'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _ConflictCard extends StatefulWidget {
  const _ConflictCard({required this.conflict, required this.onResolve});

  final MemoryConflict conflict;
  final Future<void> Function(int winnerMemoryId, String decision, String? corrected)
      onResolve;

  @override
  State<_ConflictCard> createState() => _ConflictCardState();
}

class _ConflictCardState extends State<_ConflictCard> {
  bool _busy = false;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final conflict = widget.conflict;
    return Container(
      padding: const EdgeInsets.all(AppTheme.gap),
      decoration: BoxDecoration(
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            '关于「${conflict.typeLabel}」，你前后说了两样',
            style: const TextStyle(fontSize: 14.5, fontWeight: FontWeight.w500),
          ),
          const SizedBox(height: AppTheme.gapSmall),
          _Side(
            label: '之前',
            content: conflict.existing.content,
            confidence: conflict.existing.confidence,
          ),
          const SizedBox(height: 6),
          _Side(
            label: '刚才',
            content: conflict.incoming.content,
            confidence: conflict.incoming.confidence,
          ),
          const SizedBox(height: AppTheme.gapSmall),
          Row(
            children: [
              Expanded(
                child: OutlinedButton(
                  onPressed: _busy
                      ? null
                      : () => _resolve(conflict.existing.memoryId, 'KEEP_EXISTING'),
                  child: const Text('以之前的为准'),
                ),
              ),
              const SizedBox(width: AppTheme.gapSmall),
              Expanded(
                child: FilledButton(
                  onPressed: _busy
                      ? null
                      // incoming.memoryId == 0 表示新说法还没入库，
                      // 后端用 0 当哨兵（D 记录里写明这是合法值）。
                      // 取值必须是 KEEP_EXISTING / TAKE_INCOMING / MERGE
                      // （`MemoryConfirmService.requireDecision` 只认这三个）。
                      : () => _resolve(conflict.incoming.memoryId, 'TAKE_INCOMING'),
                  child: const Text('以刚才的为准'),
                ),
              ),
            ],
          ),
          const SizedBox(height: 4),
          SizedBox(
            width: double.infinity,
            child: TextButton.icon(
              onPressed: _busy ? null : _merge,
              icon: const Icon(Icons.merge_type, size: 18),
              label: const Text('两句都对，合并成一条'),
            ),
          ),
        ],
      ),
    );
  }

  /// 合并：两句话都保留，用户可编辑成一句再保存。
  /// 后端 `MERGE` 把合并后的内容落在「既有那条」上（新说法没有可落库的归属行），
  /// 因此 winnerMemoryId 传 existing.memoryId，correctedValue 必填
  /// （见 `MemoryConfirmService` requireDecision）。
  Future<void> _merge() async {
    final conflict = widget.conflict;
    final controller = TextEditingController(
      text: '${conflict.existing.content}\n${conflict.incoming.content}',
    );
    final text = await showDialog<String>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('合并成一条'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              '两句话都会保留。你可以把合并后的说法改得顺口、准确，再保存。',
              style: TextStyle(fontSize: 12, height: 1.5),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: controller,
              minLines: 3,
              maxLines: 6,
              maxLength: 1000,
              autofocus: true,
              decoration: const InputDecoration(
                hintText: '合并后的说法',
                alignLabelWithHint: true,
              ),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () =>
                Navigator.of(dialogContext).pop(controller.text.trim()),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    controller.dispose();
    if (text == null || text.isEmpty) {
      return;
    }
    await _resolve(conflict.existing.memoryId, 'MERGE', corrected: text);
  }

  Future<void> _resolve(
    int winnerMemoryId,
    String decision, {
    String? corrected,
  }) async {
    setState(() => _busy = true);
    try {
      await widget.onResolve(winnerMemoryId, decision, corrected);
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }
}

class _Side extends StatelessWidget {
  const _Side({
    required this.label,
    required this.content,
    required this.confidence,
  });

  final String label;
  final String content;
  final double confidence;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        SizedBox(
          width: 40,
          child: Text(
            label,
            style: TextStyle(fontSize: 11.5, color: scheme.onSurfaceVariant),
          ),
        ),
        Expanded(
          child: Text(
            content,
            style: const TextStyle(fontSize: 14, height: 1.5),
          ),
        ),
        const SizedBox(width: 6),
        Text(
          Numbers.confidence(confidence),
          style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
        ),
      ],
    );
  }
}
