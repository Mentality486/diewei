import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/billing.dart';

/// P-81 额度流水：预扣 / 结算 / 发放 / 调整 的逐条记录，游标分页。
class QuotaTransactionsPage extends StatefulWidget {
  const QuotaTransactionsPage({super.key, required this.state});

  final AppState state;

  @override
  State<QuotaTransactionsPage> createState() => _QuotaTransactionsPageState();
}

class _QuotaTransactionsPageState extends State<QuotaTransactionsPage> {
  final List<QuotaTransaction> _items = [];
  String? _quotaType;
  String? _nextCursor;
  bool _hasMore = false;
  bool _loading = false;
  bool _firstLoaded = false;
  Object? _error;

  @override
  void initState() {
    super.initState();
    _load(reset: true);
  }

  Future<void> _load({required bool reset}) async {
    if (_loading) return;
    setState(() {
      _loading = true;
      if (reset) _error = null;
    });
    try {
      final page = await widget.state.me.quotaTransactions(
        quotaType: _quotaType,
        cursor: reset ? null : _nextCursor,
        limit: 20,
      );
      if (!mounted) return;
      setState(() {
        if (reset) _items.clear();
        _items.addAll(page.items);
        _nextCursor = page.nextCursor;
        _hasMore = page.hasMore;
        _firstLoaded = true;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e;
        _loading = false;
        _firstLoaded = true;
      });
    }
  }

  void _selectType(String? type) {
    if (_quotaType == type) return;
    setState(() => _quotaType = type);
    _load(reset: true);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('额度流水')),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
            child: Wrap(
              spacing: 8,
              children: [
                ChoiceChip(
                  label: const Text('全部'),
                  selected: _quotaType == null,
                  onSelected: (_) => _selectType(null),
                ),
                ChoiceChip(
                  label: const Text('Token'),
                  selected: _quotaType == 'TOKEN',
                  onSelected: (_) => _selectType('TOKEN'),
                ),
                ChoiceChip(
                  label: const Text('存储'),
                  selected: _quotaType == 'STORAGE',
                  onSelected: (_) => _selectType('STORAGE'),
                ),
              ],
            ),
          ),
          Expanded(child: _buildBody(context)),
        ],
      ),
    );
  }

  Widget _buildBody(BuildContext context) {
    if (!_firstLoaded && _loading) {
      return StateViews.loading(hint: '正在加载流水…');
    }
    if (_items.isEmpty && _error != null) {
      return StateViews.error(_error!, onRetry: () => _load(reset: true));
    }
    if (_items.isEmpty) {
      return StateViews.empty(
        icon: Icons.receipt_long_outlined,
        title: '还没有额度流水',
        body: '对话消耗、额度发放与运营调整都会在这里留下记录。',
      );
    }
    return RefreshIndicator(
      onRefresh: () => _load(reset: true),
      child: ListView.separated(
        padding: const EdgeInsets.only(bottom: 24),
        itemCount: _items.length + (_hasMore ? 1 : 0),
        separatorBuilder: (_, _) => const Divider(height: 1),
        itemBuilder: (context, index) {
          if (index >= _items.length) {
            return Padding(
              padding: const EdgeInsets.all(16),
              child: Center(
                child: _loading
                    ? const CircularProgressIndicator()
                    : FilledButton.tonal(
                        onPressed: () => _load(reset: false),
                        child: const Text('加载更多'),
                      ),
              ),
            );
          }
          return _TxTile(tx: _items[index]);
        },
      ),
    );
  }
}

class _TxTile extends StatelessWidget {
  const _TxTile({required this.tx});

  final QuotaTransaction tx;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final color = tx.isCredit ? scheme.primary : scheme.error;
    final bg = tx.isCredit ? scheme.primaryContainer : scheme.errorContainer;
    final fg = tx.isCredit ? scheme.onPrimaryContainer : scheme.onErrorContainer;
    final subtitleParts = <String>[
      if (tx.createdAt != null) Timestamps.dateTime(tx.createdAt),
      if (tx.remark != null && tx.remark!.isNotEmpty) tx.remark!,
    ];
    return ListTile(
      leading: CircleAvatar(
        backgroundColor: bg,
        child: Icon(tx.isCredit ? Icons.add : Icons.remove, color: fg),
      ),
      title: Text('${tx.txLabel} · ${tx.quotaLabel}'),
      subtitle: subtitleParts.isEmpty ? null : Text(subtitleParts.join(' · ')),
      trailing: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          Text(
            '${tx.isCredit ? '+' : ''}${Numbers.grouped(tx.amount)}',
            style: TextStyle(color: color, fontWeight: FontWeight.w600),
          ),
          Text(
            '余额 ${Numbers.grouped(tx.balanceAfter)}',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
      ),
    );
  }
}
