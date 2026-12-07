import 'package:material_ui/material_ui.dart';

import 'app_state.dart';
import '../features/auth/login_page.dart';
import '../features/shell/home_shell.dart';

/// 首屏决策点：启动中 → 转圈；未登录 → 登录页；已登录 → 首页。
///
/// 用 AnimatedBuilder 监听 AppState，而不是各页面自己 listen——登录/登出
/// 是整棵树的变化，不是局部刷新。
class BootstrapView extends StatelessWidget {
  const BootstrapView({super.key, required this.state});

  final AppState state;

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: state,
      builder: (context, _) {
        if (state.booting) {
          // 启动画面：只放品牌名与进度，不放假骨架——假骨架会让人以为内容在加载
          return const _SplashScreen();
        }
        return state.isLoggedIn
            ? HomeShell(state: state)
            : LoginPage(state: state);
      },
    );
  }
}

class _SplashScreen extends StatelessWidget {
  const _SplashScreen();

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Scaffold(
      body: Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(
              '迭未',
              style: TextStyle(
                fontSize: 32,
                fontWeight: FontWeight.w600,
                letterSpacing: 4,
                color: scheme.onSurface,
              ),
            ),
            const SizedBox(height: 12),
            SizedBox(
              width: 18,
              height: 18,
              child: CircularProgressIndicator(
                strokeWidth: 2,
                color: scheme.outline,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
