import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/agent.dart';

/// P-70 模型目录：平台可选模型、能力、上下文窗口与价格。
///
/// 只读。真正的切换在 Agent 设置里做（按用途绑定），这里只是给用户看清楚
/// 每个模型能干什么、花多少。凭据模式（平台托管 / 用户自带）也标明。
class ModelsPage extends StatefulWidget {
  const ModelsPage({super.key, required this.state});

  final AppState state;

  @override
  State<ModelsPage> createState() => _ModelsPageState();
}

class _ModelsPageState extends State<ModelsPage> {
  late Future<ModelList> _future;

  @override
  void initState() {
    super.initState();
    _future = widget.state.agents.models();
  }

  void _reload() => setState(() => _future = widget.state.agents.models());

  static String _typeLabel(String type) => switch (type.toUpperCase()) {
        'CHAT' => '对话',
        'EMBEDDING' => '向量',
        'VISION' => '视觉',
        'RERANK' => '重排',
        'ASR' => '语音识别',
        'TTS' => '语音合成',
        'IMAGE' => '图像',
        _ => type,
      };

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('模型目录')),
      body: FutureBuilder<ModelList>(
        future: _future,
        builder: (context, snapshot) {
          if (snapshot.connectionState != ConnectionState.done) {
            return StateViews.loading(hint: '正在加载模型…');
          }
          if (snapshot.hasError) {
            return StateViews.error(snapshot.error!, onRetry: _reload);
          }
          final items = snapshot.data?.items ?? const <ModelInfo>[];
          if (items.isEmpty) {
            return StateViews.empty(
              icon: Icons.memory_outlined,
              title: '暂无可用模型',
              body: '平台还没有配置可用模型，请稍后再试。',
            );
          }
          // 按类型分组，保持首次出现顺序。
          final groups = <String, List<ModelInfo>>{};
          for (final m in items) {
            groups.putIfAbsent(m.modelType, () => []).add(m);
          }
          return ListView(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
            children: [
              for (final entry in groups.entries) ...[
                Padding(
                  padding: const EdgeInsets.fromLTRB(0, 16, 0, 8),
                  child: Text(
                    _typeLabel(entry.key),
                    style: Theme.of(context).textTheme.titleSmall,
                  ),
                ),
                for (final model in entry.value) _ModelCard(model: model),
              ],
            ],
          );
        },
      ),
    );
  }
}

class _ModelCard extends StatelessWidget {
  const _ModelCard({required this.model});

  final ModelInfo model;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final priceParts = <String>[
      if (model.inputPricePer1k != null)
        '输入 ¥${model.inputPricePer1k!.toStringAsFixed(4)}/1K',
      if (model.outputPricePer1k != null)
        '输出 ¥${model.outputPricePer1k!.toStringAsFixed(4)}/1K',
    ];
    return Card(
      margin: const EdgeInsets.only(bottom: 12),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(child: Text(model.displayName, style: theme.textTheme.titleMedium)),
                if (model.isDefault)
                  const Chip(label: Text('默认'), visualDensity: VisualDensity.compact),
              ],
            ),
            const SizedBox(height: 4),
            Text(
              [
                model.code,
                if (model.providerCode != null) model.providerCode!,
                if (model.contextWindow != null)
                  '上下文 ${Numbers.grouped(model.contextWindow!)}',
              ].join(' · '),
              style: theme.textTheme.bodySmall,
            ),
            if (model.capabilities.isNotEmpty) ...[
              const SizedBox(height: 8),
              Wrap(
                spacing: 6,
                runSpacing: 6,
                children: [
                  for (final cap in model.capabilities)
                    Chip(
                      label: Text(
                        cap.level == null ? cap.capability : '${cap.capability} · ${cap.level}',
                      ),
                      visualDensity: VisualDensity.compact,
                    ),
                ],
              ),
            ],
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: Text(
                    priceParts.isEmpty ? '价格未配置' : priceParts.join('  '),
                    style: theme.textTheme.bodySmall,
                  ),
                ),
                Text(
                  model.credentialMode == 'BYOK' ? '需自带 Key' : '平台托管',
                  style: theme.textTheme.bodySmall,
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
