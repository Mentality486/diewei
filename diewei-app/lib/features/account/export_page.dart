import 'dart:async';

import 'package:flutter/services.dart' show Clipboard, ClipboardData;
import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/billing.dart';

/// P-97 导出我的数据：发起异步导出、轮询状态、拿预签名下载链接。
///
/// 导出是**异步**的：点「发起导出」只是把任务交给后端，包在 worker 里生成；
/// 生成完状态变 READY，才有一个 10 分钟内有效的预签名下载链接。
/// 所以这一页的核心不是「一个按钮」，而是「状态机 + 轮询 + 过期说明」。
///
/// 诚实边界：这里只展示「能下载什么、什么时候过期」，不假装能自动下载到用户设备——
/// Web 端点击链接由浏览器接管，App 端需要系统浏览器（本轮不引 url_launcher，先复制链接）。
class ExportPage extends StatefulWidget {
  const ExportPage({super.key, required this.state});

  final AppState state;

  @override
  State<ExportPage> createState() => _ExportPageState();
}

class _ExportPageState extends State<ExportPage> {
  ExportRequest? _data;
  bool _loading = true;
  bool _busy = false;
  String? _error;
  Timer? _poll;

  @override
  void initState() {
    super.initState();
    _load();
  }

  @override
  void dispose() {
    _poll?.cancel();
    super.dispose();
  }

  /// 拉状态；若仍在生成中则挂一个 3 秒轮询，出结果自动停。
  Future<void> _load() async {
    try {
      final v = await widget.state.me.exportStatus();
      if (!mounted) return;
      setState(() {
        _data = v;
        _loading = false;
        _error = null;
      });
      if (v != null && v.isProcessing) {
        _schedulePoll();
      } else {
        _poll?.cancel();
      }
    } on ApiException catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _error = e.toDisplayString();
      });
    }
  }

  void _schedulePoll() {
    _poll?.cancel();
    _poll = Timer.periodic(const Duration(seconds: 3), (_) => _load());
  }

  Future<void> _start() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await widget.state.me.requestExport();
      if (!mounted) return;
      await _load();
    } on ApiException catch (e) {
      if (mounted) setState(() => _error = e.toDisplayString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _copy(String url) async {
    await Clipboard.setData(ClipboardData(text: url));
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(const SnackBar(content: Text('下载链接已复制，请在浏览器打开（10 分钟内有效）')));
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('导出我的数据')),
      body: RefreshIndicator(
        onRefresh: _load,
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            _intro(context),
            const SizedBox(height: 16),
            if (_error != null) ...[
              StateViews.inlineError(_error!),
              const SizedBox(height: 12),
            ],
            if (_loading)
              const Padding(
                padding: EdgeInsets.symmetric(vertical: 32),
                child: Center(child: CircularProgressIndicator()),
              )
            else
              _body(context),
          ],
        ),
      ),
    );
  }

  Widget _intro(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('你会导出什么', style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            Text(
              '包含：个人资料、设置、Agent、记忆、会话与消息、知识库文档清单、媒体清单。',
              style: theme.textTheme.bodyMedium,
            ),
            const SizedBox(height: 8),
            Text(
              '不含：密码、密钥等敏感凭据，以及任何其他用户的数据。\n'
              '导出包为 JSON，生成后保留 7 天，下载链接每次签发 10 分钟内有效。',
              style: theme.textTheme.bodySmall?.copyWith(
                color: theme.colorScheme.onSurfaceVariant,
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _body(BuildContext context) {
    final data = _data;
    if (data == null) {
      return StateViews.empty(
        icon: Icons.archive_outlined,
        title: '还没有导出过',
        body: '点下方按钮发起一次导出。生成在后台进行，完成后这里会出现下载链接。',
        actionLabel: '发起导出',
        onAction: _busy ? null : _start,
      );
    }
    return _statusCard(context, data);
  }

  Widget _statusCard(BuildContext context, ExportRequest data) {
    final theme = Theme.of(context);
    final ready = data.isReady;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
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
                      data.isProcessing
                          ? Icons.hourglass_top
                          : ready
                              ? Icons.check_circle_outline
                              : Icons.info_outline,
                      color: ready ? theme.colorScheme.primary : null,
                    ),
                    const SizedBox(width: 8),
                    Text(data.statusLabel, style: theme.textTheme.titleMedium),
                  ],
                ),
                if (data.requestedAt != null) ...[
                  const SizedBox(height: 8),
                  Text('发起时间：${Timestamps.dateTime(data.requestedAt!)}',
                      style: theme.textTheme.bodySmall),
                ],
                if (data.expiresAt != null) ...[
                  const SizedBox(height: 4),
                  Text('保留至：${Timestamps.dateTime(data.expiresAt!)}',
                      style: theme.textTheme.bodySmall),
                ],
                if (ready && data.sizeBytes > 0) ...[
                  const SizedBox(height: 4),
                  Text('大小：${Numbers.bytes(data.sizeBytes)}',
                      style: theme.textTheme.bodySmall),
                ],
                if (data.isProcessing) ...[
                  const SizedBox(height: 16),
                  const LinearProgressIndicator(),
                  const SizedBox(height: 8),
                  Text('正在后台生成导出包，稍候…（自动刷新）',
                      style: theme.textTheme.bodySmall),
                ],
                if (data.status == 'EXPIRED')
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text('导出包已过期（保留 7 天），可重新发起。',
                        style: theme.textTheme.bodySmall),
                  ),
                if (data.status == 'FAILED')
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text('上次生成失败，可重新发起。',
                        style: theme.textTheme.bodySmall),
                  ),
              ],
            ),
          ),
        ),
        if (ready) ...[
          const SizedBox(height: 12),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('下载链接（10 分钟内有效）', style: theme.textTheme.titleSmall),
                  const SizedBox(height: 8),
                  SelectableText(
                    data.downloadUrl!,
                    style: theme.textTheme.bodySmall,
                    maxLines: 4,
                  ),
                  const SizedBox(height: 12),
                  Align(
                    alignment: Alignment.centerRight,
                    child: FilledButton.icon(
                      onPressed: () => _copy(data.downloadUrl!),
                      icon: const Icon(Icons.copy, size: 18),
                      label: const Text('复制链接'),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ],
        const SizedBox(height: 16),
        FilledButton(
          onPressed: _busy || data.isProcessing ? null : _start,
          child: Text(data.isProcessing ? '生成中…' : '重新导出'),
        ),
      ],
    );
  }
}
