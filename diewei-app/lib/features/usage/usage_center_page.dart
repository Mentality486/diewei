import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/billing.dart';

/// P-80 使用中心：一段时间内的调用量、token、费用与按模型拆分。
///
/// 后端只做计量，不存聊天正文——所以这里展示的都是数字，不涉及隐私内容。
class UsageCenterPage extends StatefulWidget {
  const UsageCenterPage({super.key, required this.state});

  final AppState state;

  @override
  State<UsageCenterPage> createState() => _UsageCenterPageState();
}

class _UsageBundle {
  const _UsageBundle(this.summary, this.byModel);

  final UsageSummary summary;
  final UsageByModelList byModel;
}

class _UsageCenterPageState extends State<UsageCenterPage> {
  int _days = 30;
  late Future<_UsageBundle> _future;

  @override
  void initState() {
    super.initState();
    _future = _load();
  }

  Future<_UsageBundle> _load() async {
    final to = DateTime.now();
    final from = to.subtract(Duration(days: _days - 1));
    final summary = await widget.state.me.usageSummary(from: from, to: to);
    final byModel = await widget.state.me.usageByModel(from: from, to: to);
    return _UsageBundle(summary, byModel);
  }

  void _reload(int days) {
    setState(() {
      _days = days;
      _future = _load();
    });
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('用量明细')),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
            child: Wrap(
              spacing: 8,
              children: [
                for (final d in const [7, 30, 90])
                  ChoiceChip(
                    label: Text('近 $d 天'),
                    selected: _days == d,
                    onSelected: (_) => _reload(d),
                  ),
              ],
            ),
          ),
          Expanded(
            child: FutureBuilder<_UsageBundle>(
              future: _future,
              builder: (context, snapshot) {
                if (snapshot.connectionState != ConnectionState.done) {
                  return StateViews.loading(hint: '正在统计用量…');
                }
                if (snapshot.hasError) {
                  return StateViews.error(
                    snapshot.error!,
                    onRetry: () => _reload(_days),
                  );
                }
                return _buildBody(context, snapshot.data!);
              },
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildBody(BuildContext context, _UsageBundle bundle) {
    final summary = bundle.summary;
    final theme = Theme.of(context);
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
      children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('总览', style: theme.textTheme.titleMedium),
                const SizedBox(height: 12),
                Wrap(
                  runSpacing: 16,
                  children: [
                    _Stat(label: '请求次数', value: Numbers.grouped(summary.requestCount)),
                    _Stat(label: '总 tokens', value: Numbers.grouped(summary.totalTokens)),
                    _Stat(label: '输入 tokens', value: Numbers.grouped(summary.promptTokens)),
                    _Stat(label: '输出 tokens', value: Numbers.grouped(summary.completionTokens)),
                    _Stat(label: '预估费用', value: '¥${summary.estimatedCost.toStringAsFixed(2)}'),
                    _Stat(label: '失败次数', value: Numbers.grouped(summary.failedCount)),
                  ],
                ),
              ],
            ),
          ),
        ),
        const SizedBox(height: 20),
        Text('按模型', style: theme.textTheme.titleMedium),
        const SizedBox(height: 8),
        if (bundle.byModel.items.isEmpty)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 32),
            child: Center(
              child: Text('该时间段还没有模型调用记录', style: theme.textTheme.bodyMedium),
            ),
          )
        else
          Card(
            child: Column(
              children: [
                for (var i = 0; i < bundle.byModel.items.length; i++) ...[
                  if (i > 0) const Divider(height: 1),
                  _ModelRow(item: bundle.byModel.items[i]),
                ],
              ],
            ),
          ),
      ],
    );
  }
}

class _Stat extends StatelessWidget {
  const _Stat({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return SizedBox(
      width: 150,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label, style: theme.textTheme.bodySmall),
          const SizedBox(height: 2),
          Text(value, style: theme.textTheme.titleMedium),
        ],
      ),
    );
  }
}

class _ModelRow extends StatelessWidget {
  const _ModelRow({required this.item});

  final UsageByModel item;

  @override
  Widget build(BuildContext context) {
    return ListTile(
      title: Text(item.title),
      subtitle: Text(
        '${Numbers.grouped(item.requestCount)} 次 · '
        '${Numbers.grouped(item.totalTokens)} tokens',
      ),
      trailing: Text('¥${item.estimatedCost.toStringAsFixed(2)}'),
    );
  }
}
