import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/knowledge.dart';

/// 知识库检索（原型 P-63 的检索侧）。
///
/// 做一个 bottom sheet：输入一句话，返回最相关的片段及其出处（页码 / 章节）。
/// 用户在这里验证「我喂进去的东西它到底能不能查出来」。
/// 无向量模型时后端返 1509——**如实解释**，不显示成「没找到」。
class KnowledgeSearchSheet extends StatefulWidget {
  const KnowledgeSearchSheet({
    super.key,
    required this.state,
    required this.space,
  });

  final AppState state;
  final KnowledgeSpace space;

  @override
  State<KnowledgeSearchSheet> createState() => _KnowledgeSearchSheetState();
}

class _KnowledgeSearchSheetState extends State<KnowledgeSearchSheet> {
  final _input = TextEditingController();
  KnowledgeSearchPage? _page;
  Object? _error;
  bool _loading = false;
  String? _lastQuery;

  @override
  void dispose() {
    _input.dispose();
    super.dispose();
  }

  Future<void> _search() async {
    final query = _input.text.trim();
    if (query.isEmpty || query == _lastQuery) {
      return;
    }
    _lastQuery = query;
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final page = await widget.state.knowledge.search(widget.space.id, query);
      if (mounted) {
        setState(() => _page = page);
      }
    } catch (e) {
      if (mounted) {
        setState(() => _error = e);
      }
    } finally {
      if (mounted) {
        setState(() => _loading = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SizedBox(
        height: MediaQuery.sizeOf(context).height * 0.72,
        child: SafeArea(
          child: Column(
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(
                  AppTheme.gap,
                  0,
                  AppTheme.gap,
                  AppTheme.gapSmall,
                ),
                child: TextField(
                  controller: _input,
                  autofocus: true,
                  textInputAction: TextInputAction.search,
                  decoration: const InputDecoration(
                    hintText: '在这份知识里查点什么…',
                    prefixIcon: Icon(Icons.search),
                  ),
                  onSubmitted: (_) => _search(),
                ),
              ),
              Expanded(child: _buildBody(context)),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildBody(BuildContext context) {
    if (_loading) {
      return StateViews.loading(hint: '正在检索…');
    }
    if (_error != null) {
      final api = _error is ApiException ? _error as ApiException : null;
      if (api?.code == '1509') {
        return StateViews.empty(
          icon: Icons.info_outline,
          title: '当前环境没有向量模型',
          body: '检索依赖向量模型，本机环境暂未接入（返回 1509）。'
              '文档仍可正常上传与解析；接入模型后这里就能用了。',
        );
      }
      return StateViews.error(_error!, onRetry: _search);
    }
    final page = _page;
    if (page == null) {
      return StateViews.empty(
        icon: Icons.search,
        title: '输入一句话后回车',
        body: '它会按语义匹配，不必记得原文用词，并在结果里标出页码或章节。',
      );
    }
    if (page.items.isEmpty) {
      return StateViews.empty(
        icon: Icons.search_off,
        title: '没有相关的内容',
        body: '换个说法再试，或者确认资料是否已经上传并解析完成。',
      );
    }
    return ListView.separated(
      padding: const EdgeInsets.all(AppTheme.gap),
      itemCount: page.items.length,
      separatorBuilder: (_, _) => const SizedBox(height: AppTheme.gapSmall),
      itemBuilder: (context, index) {
        final hit = page.items[index];
        return _HitCard(hit: hit);
      },
    );
  }
}

class _HitCard extends StatelessWidget {
  const _HitCard({required this.hit});

  final KnowledgeHit hit;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        border: Border.all(color: scheme.outlineVariant),
        borderRadius: BorderRadius.circular(AppTheme.radius),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            hit.content,
            maxLines: 6,
            overflow: TextOverflow.ellipsis,
            style: const TextStyle(fontSize: 13.5, height: 1.55),
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Icon(Icons.description_outlined, size: 13, color: scheme.primary),
              const SizedBox(width: 4),
              Expanded(
                child: Text(
                  hit.documentName,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontSize: 11.5, color: scheme.primary),
                ),
              ),
              const SizedBox(width: 8),
              Text(
                '${hit.location} · ${hit.relevanceLabel}',
                style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
