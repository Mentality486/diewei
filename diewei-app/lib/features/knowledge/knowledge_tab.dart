import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/knowledge.dart';
import 'document_detail_page.dart';
import 'search_sheet.dart';
import 'upload_sheet.dart';

/// 知识页签（原型 P-60 / P-61 / P-63）。
///
/// 三个层级：空间列表 → 空间详情（文档列表）→ 检索结果。
/// 用 Navigator 而不是页签内自绘两态，因为这一支天然是「进得去、退得回来」的树，
/// 用户会习惯性地按返回键——把它做成页签内状态会把返回键变成「退出 App」。
class KnowledgeTab extends StatefulWidget {
  const KnowledgeTab({super.key, required this.state});

  final AppState state;

  @override
  State<KnowledgeTab> createState() => _KnowledgeTabState();
}

class _KnowledgeTabState extends State<KnowledgeTab> {
  Future<KnowledgeSpaceList>? _spaces;

  /// 当前数据对应的 Agent（见 growth_tab 里同名字段的说明：
  /// `oldWidget.state` 与 `widget.state` 是同一个对象，比较恒为「没变」）。
  int? _boundAgentId;

  @override
  void initState() {
    super.initState();
    _bind();
  }

  @override
  void didUpdateWidget(KnowledgeTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (_boundAgentId != widget.state.currentAgent?.id) {
      _bind();
    }
  }

  void _bind() {
    final agent = widget.state.currentAgent;
    _boundAgentId = agent?.id;
    _spaces = agent == null ? null : widget.state.knowledge.spaces(agentId: agent.id);
  }

  void _reload() => setState(_bind);

  @override
  Widget build(BuildContext context) {
    final agent = widget.state.currentAgent;
    return Scaffold(
      appBar: AppBar(
        title: const Text('知识'),
        actions: [
          if (agent != null)
            IconButton(
              onPressed: () => _openCreate(context, agent.id),
              icon: const Icon(Icons.add),
              tooltip: '新建知识空间',
            ),
        ],
      ),
      body: agent == null
          ? StateViews.empty(
              icon: Icons.folder_off_outlined,
              title: '还没有 Agent',
              body: '知识库属于某一个 Agent。先创建 Agent，再把资料给它。',
            )
          : RefreshIndicator(
              onRefresh: () async => _reload(),
              child: FutureBuilder<KnowledgeSpaceList>(
                future: _spaces,
                builder: (context, snapshot) {
                  if (snapshot.connectionState == ConnectionState.waiting) {
                    return StateViews.loading(hint: '正在读取知识空间…');
                  }
                  if (snapshot.hasError) {
                    return ListView(
                      children: [
                        const SizedBox(height: 80),
                        StateViews.error(snapshot.error!, onRetry: _reload),
                      ],
                    );
                  }
                  final items = snapshot.requireData.items;
                  if (items.isEmpty) {
                    return ListView(
                      children: [
                        const SizedBox(height: 60),
                        StateViews.empty(
                          icon: Icons.folder_outlined,
                          title: '还没有知识空间',
                          body: '把说明书、笔记、合同丢进来，它回答时会先去这里查，'
                              '并在答案里标出出处。',
                          actionLabel: '新建空间',
                          onAction: () => _openCreate(context, agent.id),
                        ),
                      ],
                    );
                  }
                  return ListView.separated(
                    padding: const EdgeInsets.all(AppTheme.gap),
                    itemCount: items.length + 1,
                    separatorBuilder: (_, _) => const SizedBox(height: 10),
                    itemBuilder: (context, index) {
                      if (index == items.length) {
                        return Padding(
                          padding: const EdgeInsets.only(top: AppTheme.gap),
                          child: Text(
                            '若当前环境未配置向量模型，检索可能返回 1509；'
                            '文档仍可正常上传与解析。',
                            style: TextStyle(
                              fontSize: 12,
                              height: 1.6,
                              color: Theme.of(context)
                                  .colorScheme
                                  .onSurfaceVariant,
                            ),
                          ),
                        );
                      }
                      final space = items[index];
                      return _SpaceCard(
                        space: space,
                        onTap: () => _openSpace(context, space),
                        onDelete: () => _confirmDeleteSpace(context, space),
                      );
                    },
                  );
                },
              ),
            ),
    );
  }

  Future<void> _openCreate(BuildContext context, int agentId) async {
    final created = await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => _SpaceEditor(state: widget.state, agentId: agentId),
    );
    if (created == true) {
      _reload();
    }
  }

  Future<void> _openSpace(BuildContext context, KnowledgeSpace space) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => SpaceDetailPage(state: widget.state, space: space),
      ),
    );
    _reload();
  }

  Future<void> _confirmDeleteSpace(
    BuildContext context,
    KnowledgeSpace space,
  ) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('删除这个知识空间？'),
        content: Text(
          '「${space.name}」里的 ${space.docCount} 份文件、正文、切块和向量都会一起删掉，'
          '之后它回答时不再引用这些资料。此操作不可撤销。',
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
      await widget.state.knowledge.deleteSpace(space.id);
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('已删除知识空间')),
        );
      }
      _reload();
    } on ApiException catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(e.toDisplayString())),
        );
      }
    }
  }
}

class _SpaceCard extends StatelessWidget {
  const _SpaceCard({
    required this.space,
    required this.onTap,
    required this.onDelete,
  });

  final KnowledgeSpace space;
  final VoidCallback onTap;
  final VoidCallback onDelete;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.all(AppTheme.gap),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Icon(Icons.folder_outlined, color: scheme.primary),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Text(
                      space.name,
                      style: const TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                  PopupMenuButton<String>(
                    icon: const Icon(Icons.more_horiz, size: 20),
                    tooltip: '更多',
                    onSelected: (value) {
                      if (value == 'delete') {
                        onDelete();
                      }
                    },
                    itemBuilder: (_) => const [
                      PopupMenuItem(value: 'delete', child: Text('删除空间')),
                    ],
                  ),
                  const Icon(Icons.chevron_right, size: 20),
                ],
              ),
              if ((space.description ?? '').trim().isNotEmpty) ...[
                const SizedBox(height: 6),
                Text(
                  space.description!.trim(),
                  style: TextStyle(
                    fontSize: 12,
                    height: 1.5,
                    color: scheme.onSurfaceVariant,
                  ),
                ),
              ],
              const SizedBox(height: 10),
              Row(
                children: [
                  _Meta('${space.docCount} 份文件'),
                  _Meta('${Numbers.grouped(space.chunkCount)} 个片段'),
                  _Meta(Numbers.bytes(space.totalBytes)),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _Meta extends StatelessWidget {
  const _Meta(this.text);

  final String text;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(right: 14),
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

class _SpaceEditor extends StatefulWidget {
  const _SpaceEditor({required this.state, required this.agentId});

  final AppState state;
  final int agentId;

  @override
  State<_SpaceEditor> createState() => _SpaceEditorState();
}

class _SpaceEditorState extends State<_SpaceEditor> {
  final _name = TextEditingController();
  final _desc = TextEditingController();
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _name.dispose();
    _desc.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: EdgeInsets.only(
        bottom: MediaQuery.viewInsetsOf(context).bottom,
      ),
      child: SafeArea(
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
              const Text(
                '新建知识空间',
                style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 4),
              Text(
                '一个空间可以放同一类资料，比如「产品文档」或「合同」。',
                style: TextStyle(
                  fontSize: 12,
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: AppTheme.gap),
              TextField(
                controller: _name,
                maxLength: 64,
                decoration: const InputDecoration(labelText: '名称'),
              ),
              const SizedBox(height: AppTheme.gapSmall),
              TextField(
                controller: _desc,
                maxLines: 3,
                maxLength: 500,
                decoration: const InputDecoration(
                  labelText: '说明（可选）',
                  alignLabelWithHint: true,
                ),
              ),
              if (_error != null) StateViews.inlineError(_error!),
              const SizedBox(height: AppTheme.gapSmall),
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
                      onPressed: _busy ? null : _submit,
                      child: _busy
                          ? const SizedBox(
                              width: 16,
                              height: 16,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Text('创建'),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _submit() async {
    final name = _name.text.trim();
    if (name.isEmpty) {
      setState(() => _error = '名称不能为空');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final desc = _desc.text.trim();
      await widget.state.knowledge.createSpace(
        agentId: widget.agentId,
        name: name,
        description: desc.isEmpty ? null : desc,
      );
      if (mounted) {
        Navigator.of(context).pop(true);
      }
    } on ApiException catch (e) {
      if (mounted) {
        setState(() {
          _error = e.code == '1001' ? '这个名字已经用过了，换一个' : e.toDisplayString();
        });
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }
}

/// 空间详情（原型 P-61）。
class SpaceDetailPage extends StatefulWidget {
  const SpaceDetailPage({super.key, required this.state, required this.space});

  final AppState state;
  final KnowledgeSpace space;

  @override
  State<SpaceDetailPage> createState() => _SpaceDetailPageState();
}

class _SpaceDetailPageState extends State<SpaceDetailPage>
    with WidgetsBindingObserver {
  Future<DocumentPage>? _documents;
  Timer? _poll;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _load();
  }

  @override
  void dispose() {
    _poll?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  /// 回到前台时立刻刷一次：文档在后台上传/解析，
  /// 用户在别的 App 里待了一会儿回来，看到的应该是最新的状态。
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _load();
    }
  }

  void _load() {
    final future = widget.state.knowledge.documents(widget.space.id, limit: 50);
    setState(() => _documents = future);
    future.then((page) {
      if (!mounted) {
        return;
      }
      // 有任何一份文档还在 PARSING/INDEXING 就继续轮询；
      // 全部到终态就停，避免一个空转的定时器把电耗掉。
      final busy = page.items.any((d) => d.status.isBusy);
      _poll?.cancel();
      if (busy) {
        _poll = Timer(const Duration(seconds: 5), _load);
      }
    }).catchError((Object _) {
      _poll?.cancel();
    });
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: Text(widget.space.name),
        actions: [
          IconButton(
            onPressed: _openUpload,
            icon: const Icon(Icons.upload_file_outlined),
            tooltip: '上传文件',
          ),
          IconButton(
            onPressed: _openSearch,
            icon: const Icon(Icons.search),
            tooltip: '检索',
          ),
          IconButton(
            onPressed: _load,
            icon: const Icon(Icons.refresh),
            tooltip: '刷新',
          ),
        ],
      ),
      body: RefreshIndicator(
        onRefresh: () async => _load(),
        child: FutureBuilder<DocumentPage>(
          future: _documents,
          builder: (context, snapshot) {
            if (snapshot.connectionState == ConnectionState.waiting) {
              return StateViews.loading(hint: '正在读取文档…');
            }
            if (snapshot.hasError) {
              return ListView(
                children: [
                  const SizedBox(height: 80),
                  StateViews.error(snapshot.error!, onRetry: _load),
                ],
              );
            }
            final items = snapshot.requireData.items;
            if (items.isEmpty) {
              return ListView(
                children: [
                  const SizedBox(height: 60),
                  StateViews.empty(
                    icon: Icons.upload_file_outlined,
                    title: '这个空间还是空的',
                    body: 'PDF、Word、纯文本都可以。上传后它会先解析、切块，'
                        '再等向量模型建索引。',
                    actionLabel: '上传文件',
                    onAction: _openUpload,
                  ),
                ],
              );
            }
            return ListView.separated(
              padding: const EdgeInsets.all(AppTheme.gap),
              itemCount: items.length,
              separatorBuilder: (_, _) => const Divider(),
              itemBuilder: (context, index) => _DocumentTile(
                state: widget.state,
                document: items[index],
                onChanged: _load,
                onOpen: () => _openDocument(items[index]),
              ),
            );
          },
        ),
      ),
    );
  }

  Future<void> _openUpload() async {
    final uploaded = await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => KnowledgeUploadSheet(
        state: widget.state,
        space: widget.space,
        onUploaded: _load,
      ),
    );
    if (uploaded == true) {
      _load();
    }
  }

  Future<void> _openDocument(KnowledgeDocument document) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => DocumentDetailPage(
          state: widget.state,
          documentId: document.id,
          spaceId: widget.space.id,
          initial: document,
        ),
      ),
    );
    _load();
  }

  Future<void> _openSearch() async {
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => KnowledgeSearchSheet(
        state: widget.state,
        space: widget.space,
      ),
    );
  }
}

class _DocumentTile extends StatelessWidget {
  const _DocumentTile({
    required this.state,
    required this.document,
    required this.onChanged,
    required this.onOpen,
  });

  final AppState state;
  final KnowledgeDocument document;
  final VoidCallback onChanged;
  final VoidCallback onOpen;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final icon = switch (document.status) {
      DocumentStatus.ready => Icons.description_outlined,
      DocumentStatus.failed => Icons.error_outline,
      _ => Icons.hourglass_top,
    };
    return ListTile(
      contentPadding: EdgeInsets.zero,
      onTap: onOpen,
      leading: Icon(
        icon,
        color: document.status == DocumentStatus.failed
            ? scheme.error
            : scheme.onSurfaceVariant,
      ),
      title: Text(
        document.fileName,
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
      ),
      subtitle: Text(
        document.statusDetail,
        style: TextStyle(
          fontSize: 12,
          height: 1.5,
          color: document.status == DocumentStatus.failed
              ? scheme.error
              : scheme.onSurfaceVariant,
        ),
      ),
      trailing: PopupMenuButton<String>(
        onSelected: (value) => _onAction(context, value),
        itemBuilder: (_) => const [
          PopupMenuItem(value: 'reindex', child: Text('重新解析')),
          PopupMenuItem(value: 'delete', child: Text('删除')),
        ],
      ),
    );
  }

  Future<void> _onAction(BuildContext context, String action) async {
    if (action == 'delete') {
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (dialogContext) => AlertDialog(
          title: const Text('删除这份文档？'),
          content: Text(
            '「${document.fileName}」的正文、切块和向量都会一起删掉，'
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
        await state.knowledge.deleteDocument(document.id);
        onChanged();
      } on ApiException catch (e) {
        if (context.mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(content: Text(e.toDisplayString())),
          );
        }
      }
      return;
    }
    try {
      await state.knowledge.reindex(document.id);
      onChanged();
    } on ApiException catch (e) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(e.toDisplayString())),
        );
      }
    }
  }
}
