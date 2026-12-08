import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/billing.dart';

/// P-96 登录设备管理：查看已登录设备、逐个下线。
class DevicesPage extends StatefulWidget {
  const DevicesPage({super.key, required this.state});

  final AppState state;

  @override
  State<DevicesPage> createState() => _DevicesPageState();
}

class _DevicesPageState extends State<DevicesPage> {
  late Future<List<Device>> _future;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _future = widget.state.me.devices();
  }

  void _reload() => setState(() => _future = widget.state.me.devices());

  Future<void> _unbind(Device device) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('下线该设备？'),
        content: Text(
          '「${device.title}」将退出登录，需要重新输入账号密码才能使用。'
          '${device.current ? '\n\n注意：这是你当前正在使用的设备。' : ''}',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('取消')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('下线')),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _busy = true);
    try {
      await widget.state.me.unbindDevice(device.id);
      if (!mounted) return;
      _snack('已下线「${device.title}」');
      _reload();
    } on ApiException catch (e) {
      if (mounted) _snack(e.toDisplayString());
    } catch (e) {
      if (mounted) _snack('操作失败：$e');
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
      appBar: AppBar(title: const Text('登录设备')),
      body: FutureBuilder<List<Device>>(
        future: _future,
        builder: (context, snapshot) {
          if (snapshot.connectionState != ConnectionState.done) {
            return StateViews.loading(hint: '正在加载设备…');
          }
          if (snapshot.hasError) {
            return StateViews.error(snapshot.error!, onRetry: _reload);
          }
          final devices = snapshot.data ?? const <Device>[];
          if (devices.isEmpty) {
            return StateViews.empty(
              icon: Icons.devices_other_outlined,
              title: '暂无其他登录设备',
              body: '当前这台设备即为唯一登录中的设备。',
            );
          }
          return RefreshIndicator(
            onRefresh: () async => _reload(),
            child: ListView.separated(
              padding: const EdgeInsets.symmetric(vertical: 8),
              itemCount: devices.length,
              separatorBuilder: (_, _) => const Divider(height: 1),
              itemBuilder: (context, index) {
                final device = devices[index];
                return ListTile(
                  leading: Icon(
                    device.current ? Icons.smartphone : Icons.devices,
                  ),
                  title: Row(
                    children: [
                      Flexible(child: Text(device.title)),
                      if (device.current) ...[
                        const SizedBox(width: 6),
                        const Chip(
                          label: Text('本机'),
                          visualDensity: VisualDensity.compact,
                        ),
                      ],
                    ],
                  ),
                  subtitle: Text([
                    if (device.detailLine.isNotEmpty) device.detailLine,
                    if (device.lastActiveAt != null)
                      '最近活跃 ${Timestamps.relative(device.lastActiveAt)}',
                  ].join(' · ')),
                  trailing: IconButton(
                    tooltip: '下线',
                    onPressed: _busy ? null : () => _unbind(device),
                    icon: const Icon(Icons.logout),
                  ),
                );
              },
            ),
          );
        },
      ),
    );
  }
}
