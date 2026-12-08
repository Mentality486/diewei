import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/billing.dart';

/// P-98 账号注销：提交注销申请（7 天冷静期，可撤销）。
///
/// 破坏性操作，二次确认 + 必填密码 + 冷静期说明。后端真执行时会清理数据、
/// 不可恢复，所以文案必须把后果讲清楚，不能用“注销”两个字糊过去。
class DeletionPage extends StatefulWidget {
  const DeletionPage({super.key, required this.state});

  final AppState state;

  @override
  State<DeletionPage> createState() => _DeletionPageState();
}

class _DeletionPageState extends State<DeletionPage> {
  late Future<AccountDeletion?> _future;
  final _password = TextEditingController();
  final _reason = TextEditingController();
  bool _busy = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    _future = widget.state.me.deletionStatus();
  }

  @override
  void dispose() {
    _password.dispose();
    _reason.dispose();
    super.dispose();
  }

  void _reload() => setState(() => _future = widget.state.me.deletionStatus());

  Future<void> _submit() async {
    setState(() => _error = null);
    if (_password.text.isEmpty) {
      setState(() => _error = '请输入当前账号密码以确认身份');
      return;
    }
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('确认申请注销？'),
        content: const Text(
          '提交后账号进入 7 天冷静期，期间可随时撤销。\n'
          '冷静期结束后将**永久删除**你的 Agent、会话、记忆、知识库与全部数据，'
          '此操作不可恢复。',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('确认注销')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;

    setState(() => _busy = true);
    try {
      await widget.state.me.requestDeletion(
        password: _password.text,
        reason: _reason.text.trim().isEmpty ? null : _reason.text.trim(),
      );
      if (!mounted) return;
      _password.clear();
      _reason.clear();
      _snack('注销申请已提交，7 天内可撤销');
      _reload();
    } on ApiException catch (e) {
      if (!mounted) return;
      setState(() => _error = e.toDisplayString());
    } catch (e) {
      if (mounted) setState(() => _error = '提交失败：$e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _cancel() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('撤销注销申请？'),
        content: const Text('撤销后账号恢复正常，数据不会被删除。'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('不撤销')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('确认撤销')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _busy = true);
    try {
      await widget.state.me.cancelDeletion();
      if (!mounted) return;
      _snack('已撤销注销申请');
      _reload();
    } on ApiException catch (e) {
      if (mounted) _snack(e.toDisplayString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _snack(String text) {
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(text)));
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('注销账号')),
      body: FutureBuilder<AccountDeletion?>(
        future: _future,
        builder: (context, snapshot) {
          if (snapshot.connectionState != ConnectionState.done) {
            return StateViews.loading(hint: '正在读取注销状态…');
          }
          if (snapshot.hasError) {
            return StateViews.error(snapshot.error!, onRetry: _reload);
          }
          final deletion = snapshot.data;
          if (deletion != null) return _statusView(context, deletion);
          return _formView(context);
        },
      ),
    );
  }

  Widget _formView(BuildContext context) {
    final theme = Theme.of(context);
    return ListView(
      padding: const EdgeInsets.all(16),
      children: [
        Card(
          color: theme.colorScheme.errorContainer,
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(Icons.warning_amber_rounded, color: theme.colorScheme.onErrorContainer),
                    const SizedBox(width: 8),
                    Text('注销前请知悉', style: theme.textTheme.titleMedium),
                  ],
                ),
                const SizedBox(height: 8),
                Text(
                  '· 提交后有 7 天冷静期，期间可随时撤销；\n'
                  '· 冷静期结束将永久删除全部数据，无法恢复；\n'
                  '· 请确认已导出需要保留的内容。',
                  style: theme.textTheme.bodyMedium,
                ),
              ],
            ),
          ),
        ),
        const SizedBox(height: 20),
        TextField(
          controller: _password,
          obscureText: true,
          enabled: !_busy,
          decoration: const InputDecoration(
            labelText: '当前密码',
            helperText: '为确认是你本人，请输入登录密码',
            border: OutlineInputBorder(),
          ),
        ),
        const SizedBox(height: 16),
        TextField(
          controller: _reason,
          enabled: !_busy,
          maxLines: 3,
          decoration: const InputDecoration(
            labelText: '注销原因（选填）',
            helperText: '你的反馈会帮助我们改进产品',
            border: OutlineInputBorder(),
          ),
        ),
        if (_error != null) ...[
          const SizedBox(height: 12),
          Text(_error!, style: TextStyle(color: theme.colorScheme.error)),
        ],
        const SizedBox(height: 20),
        FilledButton(
          style: FilledButton.styleFrom(backgroundColor: theme.colorScheme.error),
          onPressed: _busy ? null : _submit,
          child: _busy
              ? const SizedBox(
                  height: 20, width: 20, child: CircularProgressIndicator(strokeWidth: 2))
              : const Text('申请注销账号'),
        ),
      ],
    );
  }

  Widget _statusView(BuildContext context, AccountDeletion deletion) {
    final theme = Theme.of(context);
    final countdown = Timestamps.countdown(deletion.executeAt);
    return ListView(
      padding: const EdgeInsets.all(16),
      children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(
                      deletion.isCooling ? Icons.hourglass_top : Icons.lock_clock,
                      color: theme.colorScheme.primary,
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text('注销申请${deletion.statusLabel}',
                          style: theme.textTheme.titleMedium),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                if (deletion.executeAt != null)
                  Text('预计执行时间：${Timestamps.dateTime(deletion.executeAt)}'
                      '${countdown == null ? '' : '（$countdown）'}'),
                if (deletion.reason != null && deletion.reason!.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text('注销原因：${deletion.reason}'),
                ],
              ],
            ),
          ),
        ),
        const SizedBox(height: 20),
        if (deletion.cancellable)
          FilledButton.tonal(
            onPressed: _busy ? null : _cancel,
            child: const Text('撤销注销申请'),
          )
        else
          Text(
            '申请已进入执行阶段，无法撤销。如需帮助请联系客服。',
            style: theme.textTheme.bodyMedium,
          ),
      ],
    );
  }
}
