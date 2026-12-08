import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/knowledge.dart';

/// 文档详情（原型 P-63）。
///
/// 展示元信息、解析状态、错误原因、切片数，并给出「删除 / 重新解析」入口。
/// 片段预览走检索接口（用文件名当查询词）——后端没有「列出某文档的切片」端点，
/// 而检索是该文档内容最贴近的可见形态。无向量模型时检索会返 1509，
/// 这里**明确解释**而不是空着让人以为坏了。
class DocumentDetailPage extends StatefulWidget {
  const DocumentDetailPage({
    super.key,
    required this.state,
    required this.documentId,
    required this.spaceId,
    this.initial,
  });

  final AppState state;
  final int documentId;
  final int spaceId;

  /// 从列表带进来的快照，先渲染出来避免白屏；随后用接口刷新到最新状态。
  final KnowledgeDocument? initial;

  @override
  State<DocumentDetailPage> createState() => _DocumentDetailPageState();
}

class _DocumentDetailPageState extends State<DocumentDetailPage> {
  KnowledgeDocument? _document;
  Object? _error;
  bool _loading = false;
  Timer? _poll;

  // 片段预览状态
  List<KnowledgeHit>? _hits;
  Object? _hitsError;
  bool _hitsLoading = false;
  bool _noVector = false;

  @override
  void initState() {
    super.initState();
    _document = widget.initial;
    _load();
  }

  @override
  void dispose() {
    _poll?.cancel();
    super.dispose();
  }

  Future<void> _load() async {
    setState(() {
      _loading = _document == null;
      _error = null;
    });
    try {
      final doc = await widget.state.knowledge.document(widget.documentId);
      if (!mounted) {
        return;
      }
      setState(() => _document = doc);
      _poll?.cancel();
      // 还在解析/索引就继续轮询，直到终态。
      if (doc.status.isBusy) {
        _poll = Timer(const Duration(seconds: 5), _load);
      } else if (doc.status == DocumentStatus.ready && _hits == null) {
        unawaited(_loadPreview());
      }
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

  Future<void> _loadPreview() async {
    setState(() {
      _hitsLoading = true;
      _hitsError = null;
    });
    try {
      final page = await widget.state.knowledge.search(
        widget.spaceId,
        _document?.fileName ?? '',
        topK: 5,
      );
      if (!mounted) {
        return;
      }
      setState(() {
        // 只保留这份文档自己的片段，其它文档的命中与「本文档详情」无关。
        _hits = page.items
            .where((h) => h.documentId == widget.documentId)
            .toList(growable: false);
      });
    } on ApiException catch (e) {
      if (!mounted) {
        return;
      }
      setState(() {
        if (e.code == '1509') {
          _noVector = true;
        } else {
          _hitsError = e;
        }
      });
    } catch (e) {
      if (mounted) {
        setState(() => _hitsError = e);
      }
    } finally {
      if (mounted) {
        setState(() => _hitsLoading = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final doc = _document;
    return Scaffold(
      appBar: AppBar(
        title: const Text('文档详情'),
        actions: [
          if (doc != null)
            PopupMenuButton<String>(
              onSelected: _onAction,
              itemBuilder: (_) => [
                if (doc.status == DocumentStatus.ready ||
                    doc.status == DocumentStatus.failed)
                  const PopupMenuItem(value: 'reindex', child: Text('重新解析')),
                const PopupMenuItem(value: 'delete', child: Text('删除')),
              ],
            ),
        ],
      ),
      body: doc == null
          ? (_loading
              ? StateViews.loading(hint: '正在读取文档…')
              : StateViews.error(_error ?? '文档不存在', onRetry: _load))
          : RefreshIndicator(
              onRefresh: _load,
              child: ListView(
                padding: const EdgeInsets.all(AppTheme.gap),
                children: [
                  _Header(document: doc),
                  const SizedBox(height: AppTheme.gap),
                  if (doc.status == DocumentStatus.failed &&
                      (doc.parseError ?? '').trim().isNotEmpty)
                    _ErrorPanel(message: doc.parseError!.trim()),
                  _MetaTable(document: doc),
                  const SizedBox(height: AppTheme.gap),
                  _previewSection(context, doc),
                  const SizedBox(height: 40),
                ],
              ),
            ),
    );
  }

  Widget _previewSection(BuildContext context, KnowledgeDocument doc) {
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          '片段预览',
          style: TextStyle(fontSize: 14, fontWeight: FontWeight.w600),
        ),
        const SizedBox(height: 6),
        Text(
          '下面是这份文档被检索命中的片段，用来确认「它真的读到了这些内容」。',
          style: TextStyle(
            fontSize: 12,
            height: 1.5,
            color: scheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(height: AppTheme.gapSmall),
        if (doc.status != DocumentStatus.ready)
          _Hint(
            icon: Icons.hourglass_top,
            text: doc.status == DocumentStatus.failed
                ? '文档解析失败，没有可预览的片段。可以先重新解析。'
                : '文档还在解析/建索引，完成后这里会显示片段。',
          )
        else if (_noVector)
          const _Hint(
            icon: Icons.info_outline,
            text: '当前环境没有向量模型，检索返回 1509。片段预览依赖检索，'
                '所以这里暂时看不了；文档本身已解析成功，接入向量模型后即可。',
          )
        else if (_hitsLoading)
          const Padding(
            padding: EdgeInsets.symmetric(vertical: 16),
            child: Center(
              child: SizedBox(
                width: 20,
                height: 20,
                child: CircularProgressIndicator(strokeWidth: 2),
              ),
            ),
          )
        else if (_hitsError != null)
          StateViews.error(_hitsError!, onRetry: _loadPreview)
        else if ((_hits ?? const []).isEmpty)
          const _Hint(
            icon: Icons.search_off,
            text: '没有命中这份文档的片段。可能是因为它没有切出可检索的内容，'
                '或者检索词太偏。',
          )
        else
          for (final hit in _hits!)
            Container(
              margin: const EdgeInsets.only(bottom: AppTheme.gapSmall),
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: scheme.surfaceContainerHighest.withValues(alpha: 0.4),
                borderRadius: BorderRadius.circular(AppTheme.radius),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    hit.content,
                    maxLines: 6,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(fontSize: 13, height: 1.55),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    '${hit.location} · ${hit.relevanceLabel}',
                    style: TextStyle(
                      fontSize: 11,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ),
            ),
      ],
    );
  }

  Future<void> _onAction(String action) async {
    if (action == 'delete') {
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (dialogContext) => AlertDialog(
          title: const Text('删除这份文档？'),
          content: Text(
            '「${_document?.fileName ?? ''}」的正文、切块和向量都会一起删掉，'
            '之后它回答时不再引用这份文件。',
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
        await widget.state.knowledge.deleteDocument(widget.documentId);
        if (mounted) {
          Navigator.of(context).pop();
        }
      } on ApiException catch (e) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text(e.toDisplayString())),
          );
        }
      }
      return;
    }
    try {
      await widget.state.knowledge.reindex(widget.documentId);
      unawaited(_load());
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(e.toDisplayString())),
        );
      }
    }
  }
}

class _Header extends StatelessWidget {
  const _Header({required this.document});

  final KnowledgeDocument document;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final statusColor = switch (document.status) {
      DocumentStatus.ready => scheme.primary,
      DocumentStatus.failed => scheme.error,
      _ => scheme.onSurfaceVariant,
    };
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Icon(Icons.description_outlined, color: scheme.primary, size: 28),
        const SizedBox(width: 12),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                document.fileName,
                style: const TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.w600,
                  height: 1.4,
                ),
              ),
              const SizedBox(height: 4),
              Row(
                children: [
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 7,
                      vertical: 2,
                    ),
                    decoration: BoxDecoration(
                      color: statusColor.withValues(alpha: 0.12),
                      borderRadius: BorderRadius.circular(4),
                    ),
                    child: Text(
                      document.status.label,
                      style: TextStyle(
                        fontSize: 11,
                        color: statusColor,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                  if (document.status.isBusy) ...[
                    const SizedBox(width: 8),
                    const SizedBox(
                      width: 12,
                      height: 12,
                      child: CircularProgressIndicator(strokeWidth: 1.6),
                    ),
                  ],
                ],
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _ErrorPanel extends StatelessWidget {
  const _ErrorPanel({required this.message});

  final String message;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      margin: const EdgeInsets.only(bottom: AppTheme.gap),
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: scheme.errorContainer.withValues(alpha: 0.4),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(Icons.error_outline, size: 18, color: scheme.error),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              message,
              style: const TextStyle(fontSize: 13, height: 1.5),
            ),
          ),
        ],
      ),
    );
  }
}

class _MetaTable extends StatelessWidget {
  const _MetaTable({required this.document});

  final KnowledgeDocument document;

  @override
  Widget build(BuildContext context) {
    final rows = <(String, String)>[
      if (document.fileExt != null) ('格式', document.fileExt!.toUpperCase()),
      if (document.fileSize != null)
        ('大小', Numbers.bytes(document.fileSize!)),
      ('切片数', '${document.chunkCount} 段'),
      if (document.tokenCount > 0)
        ('分词数', Numbers.grouped(document.tokenCount)),
      if (document.indexedAt != null)
        ('建索引于', Timestamps.dateTime(document.indexedAt)),
      if (document.createdAt != null)
        ('上传于', Timestamps.dateTime(document.createdAt)),
    ];
    final scheme = Theme.of(context).colorScheme;
    return Container(
      decoration: BoxDecoration(
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Column(
        children: [
          for (var i = 0; i < rows.length; i++)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
              child: Row(
                children: [
                  SizedBox(
                    width: 72,
                    child: Text(
                      rows[i].$1,
                      style: TextStyle(
                        fontSize: 12.5,
                        color: scheme.onSurfaceVariant,
                      ),
                    ),
                  ),
                  Expanded(
                    child: Text(
                      rows[i].$2,
                      style: const TextStyle(fontSize: 13),
                    ),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}

class _Hint extends StatelessWidget {
  const _Hint({required this.icon, required this.text});

  final IconData icon;
  final String text;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerHighest.withValues(alpha: 0.4),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 16, color: scheme.onSurfaceVariant),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              text,
              style: TextStyle(
                fontSize: 12.5,
                height: 1.55,
                color: scheme.onSurfaceVariant,
              ),
            ),
          ),
        ],
      ),
    );
  }
}
