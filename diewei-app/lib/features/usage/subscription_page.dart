import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/billing.dart';
import '../../domain/models/me.dart';

/// P-82 订阅与套餐：当前订阅状态 + 套餐目录 + 变更入口。
///
/// **不伪造支付**：付费档在后端返回 1706（支付通道未接入）时，这里如实告诉
/// 用户「暂不能在线开通」，并把意向交给后端记录，绝不弹一个假的“开通成功”。
class SubscriptionPage extends StatefulWidget {
  const SubscriptionPage({super.key, required this.state});

  final AppState state;

  @override
  State<SubscriptionPage> createState() => _SubscriptionPageState();
}

class _SubBundle {
  const _SubBundle(this.subscription, this.plans);

  final Subscription? subscription;
  final PlanList plans;
}

class _SubscriptionPageState extends State<SubscriptionPage> {
  late Future<_SubBundle> _future;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _future = _load();
  }

  Future<_SubBundle> _load() async {
    final plans = await widget.state.me.plans();
    final subscription = await widget.state.me.subscription();
    return _SubBundle(subscription, plans);
  }

  void _reload() => setState(() => _future = _load());

  Future<void> _choose(Plan plan, Subscription? current) async {
    if (current != null && current.planCode == plan.code) {
      _snack('当前已是「${plan.name}」');
      return;
    }
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('切换到「${plan.name}」？'),
        content: Text(
          '${plan.isFree ? '免费版不产生费用。' : '价格为 ${plan.priceLabel}。'}'
          '变更后下个计费周期生效，随时可以再次切换。',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('确认')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;

    setState(() => _busy = true);
    try {
      await widget.state.me.changeSubscription(
        planCode: plan.code,
        billingCycle: 'MONTHLY',
        idempotencyKey: 'app-sub-${DateTime.now().microsecondsSinceEpoch}',
      );
      if (!mounted) return;
      _snack('已提交切换到「${plan.name}」');
      _reload();
    } on ApiException catch (e) {
      if (!mounted) return;
      if (e.code == '1706') {
        await showDialog<void>(
          context: context,
          builder: (ctx) => AlertDialog(
            title: const Text('在线支付尚未开放'),
            content: const Text(
              '当前版本还没有接入支付通道，暂时无法在线开通付费套餐。'
              '你的订阅意向已经记录下来，上线后会第一时间通知你。',
            ),
            actions: [
              FilledButton(onPressed: () => Navigator.pop(ctx), child: const Text('知道了')),
            ],
          ),
        );
      } else {
        _snack(e.toDisplayString());
      }
    } catch (e) {
      if (mounted) _snack('变更失败：$e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _cancel() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('取消订阅？'),
        content: const Text('取消后当前周期内仍可正常使用，到期后不再自动续费。'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('再想想')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('确认取消')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _busy = true);
    try {
      await widget.state.me.cancelSubscription();
      if (!mounted) return;
      _snack('已取消自动续费');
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
      appBar: AppBar(title: const Text('订阅与套餐')),
      body: FutureBuilder<_SubBundle>(
        future: _future,
        builder: (context, snapshot) {
          if (snapshot.connectionState != ConnectionState.done) {
            return StateViews.loading(hint: '正在加载套餐…');
          }
          if (snapshot.hasError) {
            return StateViews.error(snapshot.error!, onRetry: _reload);
          }
          final bundle = snapshot.data!;
          final theme = Theme.of(context);
          return ListView(
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 24),
            children: [
              _CurrentCard(
                subscription: bundle.subscription,
                busy: _busy,
                onCancel: _cancel,
              ),
              const SizedBox(height: 24),
              Text('套餐', style: theme.textTheme.titleMedium),
              const SizedBox(height: 8),
              for (final plan in bundle.plans.items)
                _PlanCard(
                  plan: plan,
                  current: bundle.subscription?.planCode == plan.code,
                  busy: _busy,
                  onChoose: () => _choose(plan, bundle.subscription),
                ),
            ],
          );
        },
      ),
    );
  }
}

class _CurrentCard extends StatelessWidget {
  const _CurrentCard({
    required this.subscription,
    required this.busy,
    required this.onCancel,
  });

  final Subscription? subscription;
  final bool busy;
  final VoidCallback onCancel;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final sub = subscription;
    if (sub == null) {
      return Card(
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('当前为免费版', style: theme.textTheme.titleMedium),
              const SizedBox(height: 6),
              Text('免费版每月赠送额度，可随时升级到付费套餐。', style: theme.textTheme.bodyMedium),
            ],
          ),
        ),
      );
    }
    final name = (sub.planName ?? '').isNotEmpty ? sub.planName! : sub.planCode;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(child: Text(name, style: theme.textTheme.titleMedium)),
                Chip(label: Text(sub.status)),
              ],
            ),
            const SizedBox(height: 8),
            if (sub.currentPeriodEnd != null)
              Text('本周期至 ${Timestamps.dateTime(sub.currentPeriodEnd)}',
                  style: theme.textTheme.bodyMedium),
            const SizedBox(height: 4),
            Text(
              sub.autoRenew ? '到期自动续费' : '到期不再续费',
              style: theme.textTheme.bodySmall,
            ),
            if (sub.status == 'ACTIVE' && sub.autoRenew) ...[
              const SizedBox(height: 12),
              OutlinedButton(
                onPressed: busy ? null : onCancel,
                child: const Text('取消自动续费'),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _PlanCard extends StatelessWidget {
  const _PlanCard({
    required this.plan,
    required this.current,
    required this.busy,
    required this.onChoose,
  });

  final Plan plan;
  final bool current;
  final bool busy;
  final VoidCallback onChoose;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(child: Text(plan.name, style: theme.textTheme.titleMedium)),
                Text(plan.priceLabel, style: theme.textTheme.titleSmall),
              ],
            ),
            const SizedBox(height: 6),
            Text(
              '每月 ${Numbers.grouped(plan.monthlyTokenQuota)} tokens · '
              '${Numbers.bytes(plan.storageQuotaBytes)} 存储 · '
              '${plan.agentLimit} 个 Agent',
              style: theme.textTheme.bodySmall,
            ),
            if (plan.description != null && plan.description!.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(plan.description!, style: theme.textTheme.bodySmall),
            ],
            const SizedBox(height: 12),
            Align(
              alignment: Alignment.centerRight,
              child: current
                  ? const Chip(label: Text('当前套餐'))
                  : FilledButton.tonal(
                      onPressed: busy ? null : onChoose,
                      child: Text(plan.isFree ? '切换到免费' : '选择此套餐'),
                    ),
            ),
          ],
        ),
      ),
    );
  }
}
