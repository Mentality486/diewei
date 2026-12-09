import 'package:material_ui/material_ui.dart';

import '../error/api_exception.dart';
import '../theme/app_theme.dart';

/// 六态里的四态展示件：加载 / 空 / 错误 / 无权限。
///
/// AGENTS.md 要求每个页面实现六态（加载、空、错误、无网络、无权限、正常）。
/// 这些组件存在的意义是**保证四种非正常态长得一样**——一个页面里
/// 加载转圈居中、另一个页面里加载转圈偏左，用户会觉得是两个 App。
///
/// **颜色一律取 `ColorScheme`，不写死 `Colors.grey/red`**：写死的灰在深色主题下
/// 只有 2:1 左右对比度，几乎看不清；写死的红也不随主题的错误色变化。这里每个
/// 方法用 `Builder` 拿 `Theme.of(context)`，调用方无需传 context，签名保持不变。
class StateViews {
  const StateViews._();

  /// 首屏加载。
  static Widget loading({String? hint}) => Builder(
        builder: (context) {
          final scheme = Theme.of(context).colorScheme;
          return Center(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                const SizedBox(
                  width: 22,
                  height: 22,
                  child: CircularProgressIndicator(strokeWidth: 2.2),
                ),
                if (hint != null) ...[
                  const SizedBox(height: 12),
                  Text(
                    hint,
                    style: TextStyle(
                      fontSize: 13,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ],
            ),
          );
        },
      );

  /// 空态。**必须给出「下一步该做什么」**，只写「暂无数据」等于把用户晾在原地。
  static Widget empty({
    required IconData icon,
    required String title,
    String? body,
    String? actionLabel,
    VoidCallback? onAction,
  }) =>
      Builder(
        builder: (context) {
          final scheme = Theme.of(context).colorScheme;
          return Center(
            child: Padding(
              padding: const EdgeInsets.all(AppTheme.gapLarge),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(icon, size: 36, color: scheme.outline),
                  const SizedBox(height: 14),
                  Text(
                    title,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                      color: scheme.onSurface,
                    ),
                  ),
                  if (body != null) ...[
                    const SizedBox(height: 8),
                    Text(
                      body,
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        fontSize: 13,
                        height: 1.6,
                        color: scheme.onSurfaceVariant,
                      ),
                    ),
                  ],
                  if (actionLabel != null && onAction != null) ...[
                    const SizedBox(height: 18),
                    FilledButton(onPressed: onAction, child: Text(actionLabel)),
                  ],
                ],
              ),
            ),
          );
        },
      );

  /// 错误态。带 `requestId` 的折叠区——用户报障时把它念给我们，比让他描述
  /// 「刚才点了个按钮就白了」有用得多。
  static Widget error(
    Object error, {
    VoidCallback? onRetry,
    String retryLabel = '重试',
  }) =>
      Builder(
        builder: (context) {
          final scheme = Theme.of(context).colorScheme;
          final api = error is ApiException ? error : null;
          final noNetwork = error is ApiException && error.isNetwork;
          return Center(
            child: Padding(
              padding: const EdgeInsets.all(AppTheme.gapLarge),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(
                    noNetwork ? Icons.wifi_off_outlined : Icons.error_outline,
                    size: 36,
                    color: noNetwork ? scheme.outline : scheme.error,
                  ),
                  const SizedBox(height: 14),
                  Text(
                    noNetwork ? '连不上服务器' : '出了点问题',
                    style: TextStyle(
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                      color: scheme.onSurface,
                    ),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    api?.toDisplayString() ?? '$error',
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 13,
                      height: 1.6,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                  if (onRetry != null) ...[
                    const SizedBox(height: 18),
                    OutlinedButton(onPressed: onRetry, child: Text(retryLabel)),
                  ],
                ],
              ),
            ),
          );
        },
      );

  /// 无权限。**不显示「没有权限」四个字就完了**，要说清楚为什么以及能做什么。
  static Widget forbidden({String? hint, VoidCallback? onBack}) => Builder(
        builder: (context) {
          final scheme = Theme.of(context).colorScheme;
          return Center(
            child: Padding(
              padding: const EdgeInsets.all(AppTheme.gapLarge),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(Icons.lock_outline, size: 36, color: scheme.outline),
                  const SizedBox(height: 14),
                  Text(
                    '这里不向你开放',
                    style: TextStyle(
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                      color: scheme.onSurface,
                    ),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    hint ?? '你的账号没有这项操作的权限。如果这是误判，请把账号邮箱发给管理员。',
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 13,
                      height: 1.6,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                  if (onBack != null) ...[
                    const SizedBox(height: 18),
                    OutlinedButton(onPressed: onBack, child: const Text('返回')),
                  ],
                ],
              ),
            ),
          );
        },
      );

  /// 行内错误条。用在表单与操作反馈里——**不用 SnackBar**：
  /// 它会盖住输入框，用户还没来得及读完就滑走了。
  static Widget inlineError(String message) => Builder(
        builder: (context) {
          final scheme = Theme.of(context).colorScheme;
          return Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            decoration: BoxDecoration(
              color: scheme.errorContainer.withValues(alpha: 0.5),
              borderRadius: BorderRadius.circular(8),
              border: Border.all(color: scheme.error.withValues(alpha: 0.35)),
            ),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(Icons.error_outline, size: 16, color: scheme.error),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    message,
                    style: TextStyle(
                      fontSize: 13,
                      height: 1.5,
                      color: scheme.onErrorContainer,
                    ),
                  ),
                ),
              ],
            ),
          );
        },
      );

  /// 「即将开放」。
  ///
  /// 用于后端还没实现的能力（订阅、额度流水、导出、注销）。
  /// **绝不做成点了报错的假界面**——那会让用户以为产品坏了。
  static Widget comingSoon({
    required String feature,
    required String reason,
    IconData icon = Icons.hourglass_empty,
  }) =>
      Builder(
        builder: (context) {
          final scheme = Theme.of(context).colorScheme;
          return Center(
            child: Padding(
              padding: const EdgeInsets.all(AppTheme.gapLarge),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(icon, size: 34, color: scheme.outline),
                  const SizedBox(height: 14),
                  Text(
                    '$feature 正在建设中',
                    style: TextStyle(
                      fontSize: 15,
                      fontWeight: FontWeight.w600,
                      color: scheme.onSurface,
                    ),
                  ),
                  const SizedBox(height: 8),
                  Text(
                    reason,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      fontSize: 13,
                      height: 1.6,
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
