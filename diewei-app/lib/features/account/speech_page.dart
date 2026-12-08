import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/theme/app_theme.dart';
import '../../core/widgets/state_views.dart';

/// 语音设置（原型 P-93）。
///
/// 【诚实边界】本部署尚未接入语音服务供应商（ASR 语音识别 / TTS 语音合成）。
/// 后端 `SpeechController` 在平台未接 TTS 时对 `POST /messages/{id}/speech`
/// 返回 **1807**、ASR 相关返回 **1806**。因此本页只做两件事：
///   1. 明确告知用户「语音播报 / 语音输入不可用，且文本对话不受影响」——
///      这是空态，不是假态（禁则 2：前端可以空态、不可以假态）；
///   2. 保留「自动播放语音回复」开关（`UserSettings.autoPlayTts`），
///      它是真实账号设置，接入供应商后即生效。
///
/// 不伪造「正在播放」「已识别」等任何看起来能用、实则不通的交互。
class SpeechPage extends StatefulWidget {
  const SpeechPage({super.key, required this.state});

  final AppState state;

  @override
  State<SpeechPage> createState() => _SpeechPageState();
}

class _SpeechPageState extends State<SpeechPage> {
  bool _loading = true;
  Object? _error;
  bool _autoPlayTts = false;
  bool _saving = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      final settings = await widget.state.me.settings();
      if (!mounted) return;
      setState(() {
        _autoPlayTts = settings.autoPlayTts;
        _loading = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e;
        _loading = false;
      });
    }
  }

  Future<void> _toggleAutoPlay(bool value) async {
    final previous = _autoPlayTts;
    setState(() {
      _autoPlayTts = value;
      _saving = true;
    });
    try {
      await widget.state.me.updateSettings(<String, Object?>{'autoPlayTts': value});
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _autoPlayTts = previous;
      });
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('保存失败：$e')),
      );
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(title: const Text('语音')),
      body: _loading
          ? StateViews.loading(hint: '加载语音设置…')
          : _error != null
              ? StateViews.error(_error!, onRetry: _load)
              : RefreshIndicator(
                  onRefresh: _load,
                  child: ListView(
                    padding: const EdgeInsets.all(AppTheme.gap),
                    children: [
                      Card(
                        child: Padding(
                          padding: const EdgeInsets.all(AppTheme.gap),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                children: [
                                  const Icon(Icons.record_voice_over_outlined),
                                  const SizedBox(width: 8),
                                  Text('语音播报与语音输入',
                                      style: theme.textTheme.titleMedium),
                                ],
                              ),
                              const SizedBox(height: 10),
                              Text(
                                '当前部署尚未接入语音服务供应商，以下功能暂不可用：',
                                style: theme.textTheme.bodyMedium,
                              ),
                              const SizedBox(height: 6),
                              const _UnavailableItem(
                                  title: '语音播报（TTS）', code: '错误码 1807'),
                              const _UnavailableItem(
                                  title: '语音输入（ASR）', code: '错误码 1806'),
                              const SizedBox(height: 10),
                              Text(
                                '文字对话、消息保存与历史记录均不受影响。接入语音供应商后，此处将自动可用。',
                                style: theme.textTheme.bodySmall
                                    ?.copyWith(color: theme.colorScheme.outline),
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: AppTheme.gap),
                      Card(
                        child: SwitchListTile.adaptive(
                          secondary: const Icon(Icons.play_circle_outline),
                          title: const Text('自动播放语音回复'),
                          subtitle: const Text('接入语音合成供应商后生效'),
                          value: _autoPlayTts,
                          onChanged: _saving ? null : _toggleAutoPlay,
                        ),
                      ),
                    ],
                  ),
                ),
    );
  }
}

class _UnavailableItem extends StatelessWidget {
  const _UnavailableItem({required this.title, required this.code});

  final String title;
  final String code;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(
        children: [
          Icon(Icons.info_outline, size: 18, color: scheme.outline),
          const SizedBox(width: 8),
          Expanded(child: Text(title)),
          Text(code,
              style: Theme.of(context)
                  .textTheme
                  .bodySmall
                  ?.copyWith(color: scheme.outline)),
        ],
      ),
    );
  }
}
