import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../domain/models/memory.dart';
import 'memory_editor.dart';

/// 记忆详情（原型 P-43）。
///
/// 详情页回答一个问题：「它到底记住了什么，凭什么这么信，什么时候记的」。
/// 因此除了正文，还要露出置信度、来源、层级、版本号、被强化次数——
/// 这些是用户判断「该改还是该删」的依据，藏在编辑框里就看不到了。
///
/// 动作：编辑（走 P-44 编辑）、锁定/解锁、删除。删除后回上一页刷新。
class MemoryDetailPage extends StatefulWidget {
  const MemoryDetailPage({
    super.key,
    required this.state,
    required this.agentId,
    required this.memory,
    required this.onChanged,
  });

  final AppState state;
  final int agentId;
  final Memory memory;

  /// 详情页里改了/删了，通知列表刷新（详情页自己也会就地更新）。
  final Future<void> Function() onChanged;

  @override
  State<MemoryDetailPage> createState() => _MemoryDetailPageState();
}

class _MemoryDetailPageState extends State<MemoryDetailPage> {
  late final Memory _memory = widget.memory;
  late bool _locked = widget.memory.isLocked;
  bool _busy = false;

  Future<void> _edit() async {
    final saved = await showMemoryEditor(
      context: context,
      state: widget.state,
      agentId: widget.agentId,
      existing: _memory,
    );
    if (saved == true) {
      // 编辑器保存的是新版本，本地缓存的 _memory 已经过时——让列表刷新，
      // 同时把详情页关掉（版本变了，没必要留在一个旧快照上）。
      await widget.onChanged();
      if (mounted) {
        Navigator.of(context).pop();
      }
    }
  }

  Future<void> _toggleLock() async {
    setState(() => _busy = true);
    try {
      await widget.state.memories.lock(widget.agentId, [_memory.id], !_locked);
      await widget.onChanged();
      if (mounted) {
        setState(() => _locked = !_locked);
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }

  Future<void> _delete() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('删掉这条记忆？'),
        content: const Text(
          '删掉之后它不会再据此回答你。删除要走后台任务清理向量，可能几秒钟才彻底生效。',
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
    setState(() => _busy = true);
    try {
      final task = await widget.state.memories.delete(_memory.id);
      await widget.onChanged();
      if (mounted) {
        Navigator.of(context).pop();
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(task.status == 'PENDING' ? '已提交删除，正在清理' : '已删除'),
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        setState(() => _busy = false);
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('删除失败：$e')));
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final memory = _memory;
    return Scaffold(
      appBar: AppBar(
        title: const Text('记忆详情'),
        actions: [
          TextButton.icon(
            onPressed: _busy ? null : _edit,
            icon: const Icon(Icons.edit_outlined, size: 18),
            label: const Text('编辑'),
          ),
          const SizedBox(width: 4),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(AppTheme.gap),
        children: [
          if (memory.isMasked)
            _Section(
              title: '内容',
              child: Text(
                '[敏感内容已隐藏]',
                style: TextStyle(
                  fontSize: 15,
                  height: 1.6,
                  fontStyle: FontStyle.italic,
                  color: scheme.onSurfaceVariant,
                ),
              ),
            )
          else
            _Section(
              title: '内容',
              child: SelectableText(
                memory.memoryContent,
                style: const TextStyle(fontSize: 16, height: 1.7),
              ),
            ),
          const SizedBox(height: AppTheme.gap),
          _Section(
            title: '它怎么知道的',
            child: Column(
              children: [
                _InfoRow(label: '类型', value: memory.typeLabel),
                if (memory.memoryKey != null)
                  _InfoRow(label: '键', value: memory.memoryKey!),
                _InfoRow(label: '置信度', value: memory.confidenceLabel),
                _InfoRow(
                  label: '来源',
                  value: _sourceLabel(memory.sourceType),
                ),
                if (memory.layerType != null)
                  _InfoRow(label: '层级', value: _layerLabel(memory.layerType!)),
                _InfoRow(label: '版本', value: 'v${memory.versionNo}'),
                if (memory.reinforceCount > 0)
                  _InfoRow(label: '被强化', value: '${memory.reinforceCount} 次'),
                if (memory.isSensitive)
                  const _InfoRow(label: '敏感', value: '是（内容对管理员隐藏）'),
                if (_locked)
                  const _InfoRow(label: '状态', value: '已锁定，抽取不会覆盖'),
              ],
            ),
          ),
          const SizedBox(height: AppTheme.gap),
          _Section(
            title: '时间',
            child: Column(
              children: [
                if (memory.createdAt != null)
                  _InfoRow(
                    label: '记于',
                    value: Timestamps.dateTime(memory.createdAt),
                  ),
                if (memory.updatedAt != null)
                  _InfoRow(
                    label: '更新于',
                    value: Timestamps.dateTime(memory.updatedAt),
                  ),
                if (memory.lastReinforcedAt != null)
                  _InfoRow(
                    label: '最近强化',
                    value: Timestamps.dateTime(memory.lastReinforcedAt),
                  ),
              ],
            ),
          ),
          const SizedBox(height: AppTheme.gapLarge),
          Row(
            children: [
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: _busy ? null : _toggleLock,
                  icon: Icon(
                    _locked ? Icons.lock_open : Icons.lock_outline,
                    size: 18,
                  ),
                  label: Text(_locked ? '解锁' : '锁定'),
                ),
              ),
              const SizedBox(width: AppTheme.gapSmall),
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: _busy ? null : _delete,
                  style: OutlinedButton.styleFrom(
                    foregroundColor: scheme.error,
                  ),
                  icon: const Icon(Icons.delete_outline, size: 18),
                  label: const Text('删除'),
                ),
              ),
            ],
          ),
          const SizedBox(height: 40),
        ],
      ),
    );
  }

  static String _sourceLabel(String? source) {
    switch (source) {
      case 'USER_SAID':
        return '你在对话里说过';
      case 'USER_CONFIRMED':
        return '你确认过的';
      case 'INFERRED':
        return '从对话里推断的';
      case 'MANUAL':
        return '你手动添加';
      case null:
        return '未知';
      default:
        return source;
    }
  }

  static String _layerLabel(String layer) {
    switch (layer) {
      case 'LONG_TERM':
        return '长期';
      case 'WORKING':
        return '工作记忆';
      case 'SHORT_TERM':
        return '短期';
      default:
        return layer;
    }
  }
}

class _Section extends StatelessWidget {
  const _Section({required this.title, required this.child});

  final String title;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(AppTheme.gap),
      decoration: BoxDecoration(
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: TextStyle(
              fontSize: 12,
              fontWeight: FontWeight.w600,
              color: scheme.onSurfaceVariant,
            ),
          ),
          const SizedBox(height: 8),
          child,
        ],
      ),
    );
  }
}

class _InfoRow extends StatelessWidget {
  const _InfoRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 72,
            child: Text(
              label,
              style: TextStyle(fontSize: 12.5, color: scheme.onSurfaceVariant),
            ),
          ),
          Expanded(
            child: Text(value, style: const TextStyle(fontSize: 13.5, height: 1.4)),
          ),
        ],
      ),
    );
  }
}
