// 应用级 smoke 测试。
//
// 只测「骨架能起来、未登录时停在登录页」这两件在阶段 5 真正成立的事。
// 刻意**不做**以下两件事：
//   1. 不测网络——`ApiClient` 会真的发 HTTP，测试里连不上就是噪音；
//      需要跑打通链路的场景放在阶段 7 的集成测试（Testcontainers + 真后端）。
//   2. 不给登录成功造假数据。AGENTS.md §5 禁止用假数据冒充真实状态，
//      测试桩必须显式标注来源，这里宁可不测，也不写一个「假登录成功」的用例。

import 'dart:async';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'package:diewei_app/app/app_state.dart';
import 'package:diewei_app/app/bootstrap.dart';
import 'package:diewei_app/core/network/api_client.dart';
import 'package:diewei_app/core/storage/token_store.dart';
import 'package:diewei_app/core/theme/app_theme.dart';
import 'package:diewei_app/features/auth/login_page.dart';

void main() {
  // 不触碰真实 Keychain / Keystore：测试里注入一个带内存实现的存储。
  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
  });

  testWidgets('未登录时渲染登录页，且不出现首页元素', (WidgetTester tester) async {
    final tokens = TokenStore();
    final client = ApiClient(tokenStore: tokens);
    final state = AppState(client: client, tokens: tokens);
    addTearDown(client.dispose);

    // BootstrapView 只负责「按状态渲染」，启动动作由 DieweiApp.initState 发起。
    // 这里绕过 DieweiApp 直接挂 BootstrapView，就必须自己调 bootstrap()，
    // 否则 state.booting 永远为 true，只会停在启动页。
    unawaited(state.bootstrap());

    await tester.pumpWidget(
      MaterialApp(
        theme: AppTheme.light(),
        home: BootstrapView(state: state),
      ),
    );

    // 不用 pumpAndSettle：启动页的进度圈是无限动画，settle 永远等不到静止，
    // 会以「pumpAndSettle timed out」失败（踩过一次）。改为推有限帧。
    await _pumpFrames(tester);

    expect(find.byType(LoginPage), findsOneWidget);
    expect(find.text('迭未'), findsWidgets);
    // 首页才有的空态文案不该出现
    expect(find.text('还没有对话'), findsNothing);
  });

  testWidgets('登录页有邮箱与密码输入框和提交按钮', (WidgetTester tester) async {
    final tokens = TokenStore();
    final client = ApiClient(tokenStore: tokens);
    final state = AppState(client: client, tokens: tokens);
    addTearDown(client.dispose);

    await tester.pumpWidget(
      MaterialApp(
        theme: AppTheme.light(),
        home: LoginPage(state: state),
      ),
    );
    await _pumpFrames(tester);

    expect(find.byType(TextFormField), findsNWidgets(2));
    expect(find.byType(FilledButton), findsOneWidget);
  });
}

/// 推若干帧让异步 bootstrap 完成。
///
/// 为什么不 `pumpAndSettle`：启动页的 `CircularProgressIndicator` 是无限动画，
/// 只要它在树上，settle 就永远等不到「无待处理帧」，直接超时。
/// 这里显式推 10 帧（每帧间隔 100ms 虚拟时间）足够让 `Future` 完成并重建。
Future<void> _pumpFrames(WidgetTester tester) async {
  for (var i = 0; i < 10; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}
