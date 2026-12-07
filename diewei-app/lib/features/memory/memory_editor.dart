import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/memory.dart';

/// 新增 / 编辑一条记忆。
///
/// 做成独立的 bottom sheet 而不是整页：记忆的字段很少（类型、内容、敏感与否），
/// 整页会把「改一句话」这件事变得比它应有的重量更重。
Future<bool?> showMemoryEditor({
  required BuildContext context,
  required AppState state,
  required int agentId,
  Memory? existing,
}) {
  return showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (sheetContext) => Padding(
      padding: EdgeInsets.only(
        bottom: MediaQuery.viewInsetsOf(sheetContext).bottom,
      ),
      child: _MemoryEditor(
        state: state,
        agentId: agentId,
        existing: existing,
      ),
    ),
  );
}

class _MemoryEditor extends StatefulWidget {
  const _MemoryEditor({
    required this.state,
    required this.agentId,
    this.existing,
  });

  final AppState state;
  final int agentId;
  final Memory? existing;

  @override
  State<_MemoryEditor> createState() => _MemoryEditorState();
}

class _MemoryEditorState extends State<_MemoryEditor> {
  late final TextEditingController _content = TextEditingController(
    text: widget.existing?.memoryContent ?? '',
  );
  late final TextEditingController _key = TextEditingController(
    text: widget.existing?.memoryKey ?? '',
  );
  late String _type = widget.existing?.memoryType ?? 'PREFERENCE';
  late bool _sensitive = widget.existing?.isSensitive ?? false;
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _content.dispose();
    _key.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final editing = widget.existing != null;
    final scheme = Theme.of(context).colorScheme;
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(
          AppTheme.gap,
          0,
          AppTheme.gap,
          AppTheme.gap,
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              editing ? '编辑记忆' : '手动添加一条记忆',
              style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 4),
            Text(
              editing
                  ? '改过之后它会立刻按新说法回答你。'
                  : '手动加的记忆不会被自动抽取覆盖，除非你另外确认。',
              style: TextStyle(
                fontSize: 12,
                height: 1.5,
                color: scheme.onSurfaceVariant,
              ),
            ),
            const SizedBox(height: AppTheme.gap),

            // 类型用 ChoiceChip 平铺而不是下拉：只有六个选项，
            // 下拉要点两次，平铺一次点到位。
            Text(
              '类型',
              style: TextStyle(fontSize: 12, color: scheme.onSurfaceVariant),
            ),
            const SizedBox(height: 6),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final entry in _types.entries)
                  ChoiceChip(
                    label: Text(entry.value),
                    selected: _type == entry.key,
                    onSelected: (_) => setState(() => _type = entry.key),
                  ),
              ],
            ),
            const SizedBox(height: AppTheme.gap),

            TextField(
              controller: _content,
              minLines: 3,
              maxLines: 6,
              maxLength: 1000,
              decoration: const InputDecoration(
                labelText: '内容',
                hintText: '例如：习惯在晚上十点之后不看工作消息',
                alignLabelWithHint: true,
              ),
            ),
            const SizedBox(height: AppTheme.gapSmall),

            TextField(
              controller: _key,
              maxLength: 64,
              decoration: const InputDecoration(
                labelText: '归类到哪个主题（可选）',
                hintText: '例如：作息',
              ),
            ),

            SwitchListTile.adaptive(
              contentPadding: EdgeInsets.zero,
              value: _sensitive,
              onChanged: (value) => setState(() => _sensitive = value),
              title: const Text('这条是敏感内容'),
              subtitle: const Text('标记后列表里只显示「敏感内容已隐藏」，需要展开才看得到'),
            ),

            if (_error != null) ...[
              const SizedBox(height: AppTheme.gapSmall),
              StateViews.inlineError(_error!),
            ],

            const SizedBox(height: AppTheme.gap),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton(
                    onPressed:
                        _busy ? null : () => Navigator.of(context).pop(false),
                    child: const Text('取消'),
                  ),
                ),
                const SizedBox(width: AppTheme.gapSmall),
                Expanded(
                  child: FilledButton(
                    onPressed: _busy ? null : _save,
                    child: _busy
                        ? const SizedBox(
                            width: 16,
                            height: 16,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          )
                        : Text(editing ? '保存' : '添加'),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _save() async {
    final content = _content.text.trim();
    if (content.isEmpty) {
      setState(() => _error = '内容不能为空');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final key = _key.text.trim();
      final existing = widget.existing;
      if (existing == null) {
        await widget.state.memories.create(
          widget.agentId,
          memoryType: _type,
          memoryContent: content,
          memoryKey: key.isEmpty ? null : key,
          isSensitive: _sensitive,
        );
      } else {
        await widget.state.memories.update(
          existing.id,
          memoryContent: content,
          memoryKey: key.isEmpty ? null : key,
          isSensitive: _sensitive,
          // 带上版本号做乐观锁：两个人（两端）同时改时，
          // 后到的会被 1204 拦下而不是静默覆盖。
          versionNo: existing.versionNo,
        );
      }
      if (mounted) {
        Navigator.of(context).pop(true);
      }
    } on ApiException catch (e) {
      if (mounted) {
        setState(() {
          _error = e.code == '1204'
              ? '这条记忆刚被别处改过，请关掉重开再编辑'
              : e.toDisplayString();
        });
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }

  static const Map<String, String> _types = {
    'FACT': '事实',
    'PREFERENCE': '偏好',
    'HABIT': '习惯',
    'RELATION': '关系',
    'EVENT': '事件',
    'GOAL': '目标',
  };
}
