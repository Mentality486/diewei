import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/api_key.dart';
import '../../domain/models/me.dart';
import '../usage/quota_transactions_page.dart';
import '../usage/subscription_page.dart';
import '../usage/usage_center_page.dart';
import 'deletion_page.dart';
import 'devices_page.dart';
import 'export_page.dart';
import 'models_page.dart';
import 'speech_page.dart';

/// 「我的」页签（原型 P-72 / P-73 / P-80~P-82 / P-90 / P-96 / P-98）。
///
/// 用量明细、额度流水、订阅与套餐、模型目录、登录设备、注销账号、导出我的数据这些入口
/// 均已接真后端，点进去是完整页面。
/// （第 12 批接了前面几项；第 25 批补了「导出我的数据」——后端 EXPORT 异步导出端点已就绪。）
class AccountTab extends StatefulWidget {
  const AccountTab({super.key, required this.state});

  final AppState state;

  @override
  State<AccountTab> createState() => _AccountTabState();
}

class _AccountTabState extends State<AccountTab> {
  Future<MeDetail>? _detail;
  Future<ApiKeyList>? _keys;
  Future<UserModelList>? _myModels;

  @override
  void initState() {
    super.initState();
    _load();
  }

  void _load() {
    setState(() {
      _detail = widget.state.me.detail();
      _keys = widget.state.me.apiKeys();
      _myModels = widget.state.me.myModels();
    });
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('我的')),
      body: RefreshIndicator(
        onRefresh: () async => _load(),
        child: ListView(
          padding: const EdgeInsets.all(AppTheme.gap),
          children: [
            _ProfileCard(state: widget.state, detail: _detail!, onChanged: _load),
            const SizedBox(height: AppTheme.gap),
            _QuotaCard(detail: _detail!, onRetry: _load),
            const SizedBox(height: AppTheme.gap),
            _ManageCard(state: widget.state),
            const SizedBox(height: AppTheme.gap),
            _KeysCard(state: widget.state, keys: _keys!, onChanged: _load),
            const SizedBox(height: AppTheme.gap),
            _MyModelsCard(
              state: widget.state,
              models: _myModels!,
              onChanged: _load,
            ),
            const SizedBox(height: AppTheme.gap),
            _SettingsCard(state: widget.state, onChanged: _load),
            const SizedBox(height: AppTheme.gap),
            _MoreCard(state: widget.state),
          ],
        ),
      ),
    );
  }
}

class _ProfileCard extends StatelessWidget {
  const _ProfileCard({
    required this.state,
    required this.detail,
    required this.onChanged,
  });

  final AppState state;
  final Future<MeDetail> detail;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return FutureBuilder<MeDetail>(
      future: detail,
      builder: (context, snapshot) {
        final profile = snapshot.data?.profile;
        final user = state.user;
        final name = profile?.displayName ?? user?.displayName ?? '你';
        return Card(
          child: Padding(
            padding: const EdgeInsets.all(AppTheme.gap),
            child: Row(
              children: [
                CircleAvatar(
                  radius: 26,
                  backgroundColor: scheme.primaryContainer,
                  foregroundImage: (profile?.avatarUrl ?? '').trim().isEmpty
                      ? null
                      : NetworkImage(profile!.avatarUrl!.trim()),
                  child: Text(
                    name.isEmpty ? '你' : name.substring(0, 1),
                    style: TextStyle(
                      fontSize: 18,
                      fontWeight: FontWeight.w600,
                      color: scheme.onPrimaryContainer,
                    ),
                  ),
                ),
                const SizedBox(width: AppTheme.gapSmall),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        name,
                        style: const TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      const SizedBox(height: 2),
                      // 邮箱打了码：这一屏是截图会外传的地方。
                      Text(
                        _maskEmail(user?.email),
                        style: TextStyle(
                          fontSize: 12,
                          color: scheme.onSurfaceVariant,
                        ),
                      ),
                      if ((profile?.occupation ?? '').trim().isNotEmpty)
                        Text(
                          profile!.occupation!.trim(),
                          style: TextStyle(
                            fontSize: 12,
                            color: scheme.onSurfaceVariant,
                          ),
                        ),
                    ],
                  ),
                ),
                IconButton(
                  onPressed: () => _edit(context, profile),
                  icon: const Icon(Icons.edit_outlined),
                  tooltip: '编辑资料',
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  static String _maskEmail(String? email) {
    final value = (email ?? '').trim();
    final at = value.indexOf('@');
    if (at <= 0) {
      return value.isEmpty ? '未绑定邮箱' : value;
    }
    final head = value.substring(0, 1);
    return '$head***${value.substring(at)}';
  }

  Future<void> _edit(BuildContext context, Profile? current) async {
    final changed = await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => _ProfileEditor(state: state, current: current),
    );
    if (changed == true) {
      onChanged();
    }
  }
}

class _ProfileEditor extends StatefulWidget {
  const _ProfileEditor({required this.state, this.current});

  final AppState state;
  final Profile? current;

  @override
  State<_ProfileEditor> createState() => _ProfileEditorState();
}

class _ProfileEditorState extends State<_ProfileEditor> {
  late final _nickname = TextEditingController(text: widget.current?.nickname ?? '');
  late final _preferred =
      TextEditingController(text: widget.current?.preferredName ?? '');
  late final _bio = TextEditingController(text: widget.current?.bio ?? '');
  late final _occupation =
      TextEditingController(text: widget.current?.occupation ?? '');
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _nickname.dispose();
    _preferred.dispose();
    _bio.dispose();
    _occupation.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        child: SingleChildScrollView(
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
                  '编辑资料',
                  style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
                ),
                const SizedBox(height: AppTheme.gap),
                TextField(
                  controller: _nickname,
                  maxLength: 32,
                  decoration: const InputDecoration(labelText: '昵称'),
                ),
                TextField(
                  controller: _preferred,
                  maxLength: 32,
                  decoration: const InputDecoration(
                    labelText: '希望它怎么称呼你',
                    hintText: '例如：老王',
                  ),
                ),
                TextField(
                  controller: _occupation,
                  maxLength: 64,
                  decoration: const InputDecoration(
                    labelText: '职业（可选）',
                  ),
                ),
                TextField(
                  controller: _bio,
                  maxLines: 3,
                  maxLength: 200,
                  decoration: const InputDecoration(
                    labelText: '一句话介绍（可选）',
                    alignLabelWithHint: true,
                  ),
                ),
                if (_error != null) StateViews.inlineError(_error!),
                const SizedBox(height: AppTheme.gapSmall),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton(
                        onPressed: _busy
                            ? null
                            : () => Navigator.of(context).pop(false),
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
                            : const Text('保存'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Future<void> _submit() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await widget.state.me.updateProfile(
        nickname: _nickname.text.trim(),
        preferredName: _preferred.text.trim(),
        bio: _bio.text.trim(),
        occupation: _occupation.text.trim(),
      );
      if (mounted) {
        Navigator.of(context).pop(true);
      }
    } on ApiException catch (e) {
      if (mounted) {
        setState(() => _error = e.toDisplayString());
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }
}

class _QuotaCard extends StatelessWidget {
  const _QuotaCard({required this.detail, required this.onRetry});

  final Future<MeDetail> detail;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    return FutureBuilder<MeDetail>(
      future: detail,
      builder: (context, snapshot) {
        final scheme = Theme.of(context).colorScheme;
        if (snapshot.connectionState == ConnectionState.waiting) {
          return const SizedBox(
            height: 140,
            child: Center(child: CircularProgressIndicator()),
          );
        }
        if (snapshot.hasError) {
          return StateViews.error(snapshot.error!, onRetry: onRetry);
        }
        final quota = snapshot.requireData.quota;
        final subscription = snapshot.requireData.subscription;
        if (quota == null) {
          return const SizedBox.shrink();
        }
        final token = quota.token;
        if (token == null) {
          // TOKEN 账户是注册时必然创建的；为 null 只可能是后端异常，
          // 这时宁可整块不画，也不画一个全 0 的假用量。
          return const SizedBox.shrink();
        }
        return Card(
          child: Padding(
            padding: const EdgeInsets.all(AppTheme.gap),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const Text(
                      '用量',
                      style: TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    const Spacer(),
                    if (subscription != null)
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 8,
                          vertical: 2,
                        ),
                        decoration: BoxDecoration(
                          color: scheme.primaryContainer,
                          borderRadius: BorderRadius.circular(999),
                        ),
                        child: Text(
                          subscription.planName ?? subscription.planCode,
                          style: TextStyle(
                            fontSize: 11,
                            color: scheme.onPrimaryContainer,
                          ),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: AppTheme.gapSmall),
                Text(
                  Numbers.grouped(token.availableAmount),
                  style: const TextStyle(
                    fontSize: 26,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                Text(
                  'Tokens 可用',
                  style: TextStyle(
                    fontSize: 12,
                    color: scheme.onSurfaceVariant,
                  ),
                ),
                const SizedBox(height: AppTheme.gapSmall),
                ClipRRect(
                  borderRadius: BorderRadius.circular(999),
                  child: LinearProgressIndicator(
                    value: token.usedRatio,
                    minHeight: 6,
                  ),
                ),
                const SizedBox(height: 6),
                Text(
                  '已用 ${Numbers.grouped(token.usedAmount)}'
                  '${token.reservedAmount > 0 ? '（含进行中预扣 ${Numbers.grouped(token.reservedAmount)}）' : ''}'
                  ' · 共 ${Numbers.grouped(token.totalGranted)}',
                  style: TextStyle(
                    fontSize: 12,
                    color: scheme.onSurfaceVariant,
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }
}

/// 「用量与账户」导航卡：把原来置灰的占位换成真入口。
class _ManageCard extends StatelessWidget {
  const _ManageCard({required this.state});

  final AppState state;

  void _open(BuildContext context, Widget page) {
    Navigator.of(context).push(
      MaterialPageRoute<void>(builder: (_) => page),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Column(
        children: [
          ListTile(
            leading: const Icon(Icons.insights_outlined),
            title: const Text('用量明细'),
            subtitle: const Text('调用量、tokens 与费用'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => _open(context, UsageCenterPage(state: state)),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.receipt_long_outlined),
            title: const Text('额度流水'),
            subtitle: const Text('预扣、结算与发放记录'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => _open(context, QuotaTransactionsPage(state: state)),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.workspace_premium_outlined),
            title: const Text('订阅与套餐'),
            subtitle: const Text('查看当前套餐与升级'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => _open(context, SubscriptionPage(state: state)),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.memory_outlined),
            title: const Text('模型目录'),
            subtitle: const Text('平台可用模型与价格'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => _open(context, ModelsPage(state: state)),
          ),
        ],
      ),
    );
  }
}

class _KeysCard extends StatelessWidget {
  const _KeysCard({
    required this.state,
    required this.keys,
    required this.onChanged,
  });

  final AppState state;
  final Future<ApiKeyList> keys;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(AppTheme.gap),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Expanded(
                  child: Text(
                    '自己的模型 Key',
                    style: TextStyle(
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
                TextButton.icon(
                  onPressed: () => _add(context),
                  icon: const Icon(Icons.add, size: 18),
                  label: const Text('添加'),
                ),
              ],
            ),
            Text(
              '用自己的 Key 时，额度不扣平台 tokens，只记调用次数。'
              '明文只在上传那一次出现，之后只能看到后四位。',
              style: TextStyle(
                fontSize: 12,
                height: 1.5,
                color: scheme.onSurfaceVariant,
              ),
            ),
            const SizedBox(height: AppTheme.gapSmall),
            FutureBuilder<ApiKeyList>(
              future: keys,
              builder: (context, snapshot) {
                if (snapshot.connectionState == ConnectionState.waiting) {
                  return const Padding(
                    padding: EdgeInsets.symmetric(vertical: 16),
                    child: Center(child: CircularProgressIndicator()),
                  );
                }
                if (snapshot.hasError) {
                  return StateViews.inlineError(
                    snapshot.error is ApiException
                        ? (snapshot.error! as ApiException).toDisplayString()
                        : '读取 Key 列表失败',
                  );
                }
                final items = snapshot.requireData.items;
                if (items.isEmpty) {
                  return Padding(
                    padding: const EdgeInsets.symmetric(vertical: 8),
                    child: Text(
                      '还没有添加。默认用平台的模型额度。',
                      style: TextStyle(
                        fontSize: 13,
                        color: scheme.onSurfaceVariant,
                      ),
                    ),
                  );
                }
                return Column(
                  children: [
                    for (final entry in items)
                      _KeyTile(
                        state: state,
                        entry: entry,
                        onChanged: onChanged,
                      ),
                  ],
                );
              },
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _add(BuildContext context) async {
    final added = await showModalBottomSheet<bool>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => _KeyEditor(state: state),
    );
    if (added == true) {
      onChanged();
    }
  }
}

class _KeyTile extends StatelessWidget {
  const _KeyTile({
    required this.state,
    required this.entry,
    required this.onChanged,
  });

  final AppState state;
  final ApiKeyEntry entry;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Text(
                      entry.title,
                      style: const TextStyle(fontSize: 13),
                    ),
                    const SizedBox(width: 8),
                    Text(
                      entry.statusLabel,
                      style: TextStyle(
                        fontSize: 11,
                        color: entry.isVerified
                            ? scheme.primary
                            : (entry.isInvalid ? scheme.error : scheme.onSurfaceVariant),
                      ),
                    ),
                  ],
                ),
                Text(
                  entry.keyAlias ?? '未命名',
                  style: TextStyle(
                    fontSize: 11,
                    color: scheme.onSurfaceVariant,
                  ),
                ),
                if (entry.isCustom)
                  Text(
                    entry.baseUrl ?? '自定义服务',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 11,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
              ],
            ),
          ),
          IconButton(
            onPressed: () => _test(context),
            icon: const Icon(Icons.network_check, size: 18),
            tooltip: '测一下能不能用',
          ),
          IconButton(
            onPressed: () => _remove(context),
            icon: const Icon(Icons.delete_outline, size: 18),
            tooltip: '删除',
          ),
        ],
      ),
    );
  }

  Future<void> _test(BuildContext context) async {
    final messenger = ScaffoldMessenger.of(context);
    try {
      final result = await state.me.testApiKey(entry.id);
      messenger.showSnackBar(SnackBar(content: Text(result.detail)));
      onChanged();
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.toDisplayString())));
    }
  }

  Future<void> _remove(BuildContext context) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('删除这把 Key？'),
        content: const Text(
          '删除后，用这把 Key 的 Agent 会自动回到平台额度结算。',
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
      await state.me.deleteApiKey(entry.id);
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

class _KeyEditor extends StatefulWidget {
  const _KeyEditor({required this.state});

  final AppState state;

  @override
  State<_KeyEditor> createState() => _KeyEditorState();
}

class _KeyEditorState extends State<_KeyEditor> {
  final _key = TextEditingController();
  final _label = TextEditingController();
  final _baseUrl = TextEditingController();
  String _provider = 'OPENAI';
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _key.dispose();
    _label.dispose();
    _baseUrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        child: SingleChildScrollView(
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
                  '添加自己的 Key',
                  style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
                ),
                const SizedBox(height: 4),
                Text(
                  'Key 会用平台的主密钥加密后存起来，界面与日志里都不会出现明文。',
                  style: TextStyle(
                    fontSize: 12,
                    height: 1.5,
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                  ),
                ),
                const SizedBox(height: AppTheme.gap),
                DropdownButtonFormField<String>(
                  initialValue: _provider,
                  decoration: const InputDecoration(labelText: '供应商'),
                  items: const [
                    DropdownMenuItem(value: 'OPENAI', child: Text('OpenAI')),
                    DropdownMenuItem(value: 'AZURE', child: Text('Azure OpenAI')),
                    DropdownMenuItem(
                      value: 'ANTHROPIC',
                      child: Text('Anthropic'),
                    ),
                    DropdownMenuItem(value: 'CUSTOM', child: Text('自定义')),
                  ],
                  onChanged: (value) {
                    if (value != null) {
                      setState(() => _provider = value);
                    }
                  },
                ),
                const SizedBox(height: AppTheme.gapSmall),
                TextField(
                  controller: _key,
                  obscureText: true,
                  decoration: const InputDecoration(
                    labelText: 'API Key',
                    hintText: 'sk-…',
                  ),
                ),
                TextField(
                  controller: _label,
                  maxLength: 64,
                  decoration: const InputDecoration(
                    labelText: '给它起个名字（可选）',
                  ),
                ),
                TextField(
                  controller: _baseUrl,
                  keyboardType: TextInputType.url,
                  decoration: const InputDecoration(
                    labelText: '自定义服务地址（可选）',
                    hintText: 'https://api.example.com/v1',
                    helperText: '填了就用你自己的服务（OpenAI 兼容），可自建模型；不填用平台预置供应商',
                    helperMaxLines: 2,
                  ),
                ),
                if (_error != null) StateViews.inlineError(_error!),
                const SizedBox(height: AppTheme.gapSmall),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton(
                        onPressed: _busy
                            ? null
                            : () => Navigator.of(context).pop(false),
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
                            : const Text('保存'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Future<void> _submit() async {
    final text = _key.text.trim();
    if (text.length < 8) {
      setState(() => _error = 'Key 看起来太短了');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final label = _label.text.trim();
      final baseUrl = _baseUrl.text.trim();
      await widget.state.me.createApiKey(
        provider: _provider.toLowerCase(),
        apiKey: text,
        label: label.isEmpty ? null : label,
        baseUrl: baseUrl.isEmpty ? null : baseUrl,
      );
      if (mounted) {
        Navigator.of(context).pop(true);
      }
    } on ApiException catch (e) {
      if (mounted) {
        setState(() => _error = e.toDisplayString());
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
      }
    }
  }
}

class _MyModelsCard extends StatelessWidget {
  const _MyModelsCard({
    required this.state,
    required this.models,
    required this.onChanged,
  });

  final AppState state;
  final Future<UserModelList> models;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(AppTheme.gap),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Expanded(
                  child: Text('我的模型',
                      style: TextStyle(fontSize: 15, fontWeight: FontWeight.w600)),
                ),
                TextButton.icon(
                  onPressed: () => _add(context),
                  icon: const Icon(Icons.add, size: 18),
                  label: const Text('新建'),
                ),
              ],
            ),
            Text(
              '用自己服务里的模型。建好后可在 Agent 设置里按用途绑定，'
              '对话、摘要、向量化都用你自己的 Key。',
              style: TextStyle(fontSize: 12, height: 1.5, color: scheme.onSurfaceVariant),
            ),
            const SizedBox(height: AppTheme.gapSmall),
            FutureBuilder<UserModelList>(
              future: models,
              builder: (context, snapshot) {
                if (snapshot.hasError) {
                  return StateViews.inlineError(
                    snapshot.error is ApiException
                        ? (snapshot.error! as ApiException).toDisplayString()
                        : '读取模型失败',
                  );
                }
                if (!snapshot.hasData) {
                  return const Padding(
                    padding: EdgeInsets.symmetric(vertical: 12),
                    child: Center(child: CircularProgressIndicator()),
                  );
                }
                final custom =
                    snapshot.data!.items.where((m) => m.custom).toList(growable: false);
                if (custom.isEmpty) {
                  return Padding(
                    padding: const EdgeInsets.symmetric(vertical: 6),
                    child: Text('还没有自定义模型。',
                        style: TextStyle(fontSize: 13, color: scheme.onSurfaceVariant)),
                  );
                }
                return Column(
                  children: [
                    for (final m in custom)
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 4),
                        child: Row(
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text('${m.displayName}（${m.typeLabel}）',
                                      style: const TextStyle(fontSize: 13)),
                                  Text(m.code,
                                      style: TextStyle(
                                          fontSize: 11, color: scheme.onSurfaceVariant)),
                                ],
                              ),
                            ),
                            IconButton(
                              tooltip: '删除',
                              icon: const Icon(Icons.delete_outline, size: 18),
                              onPressed: () => _remove(context, m),
                            ),
                          ],
                        ),
                      ),
                  ],
                );
              },
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _add(BuildContext context) async {
    final created = await showDialog<bool>(
      context: context,
      builder: (_) => _MyModelEditor(state: state),
    );
    if (created == true) {
      onChanged();
    }
  }

  Future<void> _remove(BuildContext context, UserModelEntry m) async {
    final messenger = ScaffoldMessenger.of(context);
    try {
      await state.me.deleteMyModel(m.id);
      onChanged();
    } on ApiException catch (e) {
      messenger.showSnackBar(SnackBar(content: Text(e.toDisplayString())));
    }
  }
}

class _MyModelEditor extends StatefulWidget {
  const _MyModelEditor({required this.state});

  final AppState state;

  @override
  State<_MyModelEditor> createState() => _MyModelEditorState();
}

class _MyModelEditorState extends State<_MyModelEditor> {
  final _code = TextEditingController();
  final _name = TextEditingController();
  final _upstream = TextEditingController();
  String _type = 'CHAT';
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _code.dispose();
    _name.dispose();
    _upstream.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: const Text('新建自定义模型'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            TextField(
              controller: _code,
              decoration: const InputDecoration(labelText: '模型标识', hintText: 'my-gpt4o'),
            ),
            TextField(
              controller: _name,
              decoration: const InputDecoration(labelText: '显示名称', hintText: '我的 GPT-4o'),
            ),
            DropdownButtonFormField<String>(
              initialValue: _type,
              decoration: const InputDecoration(labelText: '类型'),
              items: const [
                DropdownMenuItem(value: 'CHAT', child: Text('对话')),
                DropdownMenuItem(value: 'EMBEDDING', child: Text('向量')),
                DropdownMenuItem(value: 'VISION', child: Text('视觉')),
                DropdownMenuItem(value: 'ASR', child: Text('语音识别')),
                DropdownMenuItem(value: 'TTS', child: Text('语音合成')),
              ],
              onChanged: (v) {
                if (v != null) setState(() => _type = v);
              },
            ),
            TextField(
              controller: _upstream,
              decoration: const InputDecoration(
                labelText: '上游模型名（可选）',
                hintText: '留空则用上面的标识',
              ),
            ),
            if (_error != null) StateViews.inlineError(_error!),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: _busy ? null : () => Navigator.of(context).pop(false),
          child: const Text('取消'),
        ),
        FilledButton(
          onPressed: _busy ? null : _submit,
          child: _busy
              ? const SizedBox(
                  width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
              : const Text('创建'),
        ),
      ],
    );
  }

  Future<void> _submit() async {
    final code = _code.text.trim();
    final name = _name.text.trim();
    if (code.isEmpty || name.isEmpty) {
      setState(() => _error = '模型标识与显示名称都要填');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final upstream = _upstream.text.trim();
      await widget.state.me.createMyModel(
        code: code,
        displayName: name,
        modelType: _type,
        upstreamName: upstream.isEmpty ? null : upstream,
      );
      if (mounted) Navigator.of(context).pop(true);
    } on ApiException catch (e) {
      if (mounted) setState(() => _error = e.toDisplayString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }
}

class _SettingsCard extends StatelessWidget {
  const _SettingsCard({required this.state, required this.onChanged});

  final AppState state;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Column(
        children: [
          SwitchListTile.adaptive(
            value: state.themeMode == ThemeMode.dark,
            onChanged: (dark) {
              state.setThemeMode(dark ? ThemeMode.dark : ThemeMode.light);
            },
            secondary: const Icon(Icons.dark_mode_outlined),
            title: const Text('深色模式'),
            subtitle: const Text('只影响这台设备，暂未同步到账号'),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.record_voice_over_outlined),
            title: const Text('语音'),
            subtitle: const Text('语音播报与语音输入（当前未接入供应商）'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => Navigator.of(context).push(
              MaterialPageRoute<void>(
                builder: (_) => SpeechPage(state: state),
              ),
            ),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.devices_outlined),
            title: const Text('登录设备'),
            subtitle: const Text('查看并下线已登录的设备'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => Navigator.of(context).push(
              MaterialPageRoute<void>(
                builder: (_) => DevicesPage(state: state),
              ),
            ),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.ios_share_outlined),
            title: const Text('导出我的数据'),
            subtitle: const Text('异步生成 JSON 包，生成后可下载（保留 7 天）'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => Navigator.of(context).push(
              MaterialPageRoute<void>(
                builder: (_) => ExportPage(state: state),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _MoreCard extends StatelessWidget {
  const _MoreCard({required this.state});

  final AppState state;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      child: Column(
        children: [
          ListTile(
            leading: const Icon(Icons.info_outline),
            title: const Text('关于迭代'),
            subtitle: const Text('让智能，持续进化。v1.0.0'),
            onTap: () => showAboutDialog(
              context: context,
              applicationName: '迭未',
              applicationVersion: '1.0.0',
              applicationLegalese: '让智能，持续进化。',
            ),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: const Icon(Icons.logout),
            title: const Text('退出登录'),
            onTap: () => _logout(context),
          ),
          const Divider(height: 0.5),
          ListTile(
            leading: Icon(Icons.person_off_outlined, color: scheme.error),
            title: Text('注销账号', style: TextStyle(color: scheme.error)),
            subtitle: const Text('7 天冷静期内可撤销'),
            onTap: () => Navigator.of(context).push(
              MaterialPageRoute<void>(
                builder: (_) => DeletionPage(state: state),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Future<void> _logout(BuildContext context) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('退出登录？'),
        content: const Text('这台设备上的登录状态会被清除，记忆和对话都留在账号里。'),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: const Text('退出'),
          ),
        ],
      ),
    );
    if (confirmed == true) {
      await state.logout();
    }
  }
}
