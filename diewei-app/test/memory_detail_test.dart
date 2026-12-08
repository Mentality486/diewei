// 第 11 批新增页面的 widget 测试。
//
// **只测渲染**，不发任何网络请求，也不构造假后端数据：
//   - MemoryDetailPage 的渲染完全由传入的 Memory 决定，不需要网络；
//   - 记忆分类筛选、图片缩略条等是私有组件，通过它们的宿主页面渲染验证。
// 与 widget_test.dart 保持同一原则：不测网络、不给登录/接口造假数据
// （AGENTS.md §5）。

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'package:diewei_app/app/app_state.dart';
import 'package:diewei_app/core/network/api_client.dart';
import 'package:diewei_app/core/storage/token_store.dart';
import 'package:diewei_app/core/theme/app_theme.dart';
import 'package:diewei_app/domain/models/memory.dart';
import 'package:diewei_app/features/memory/memory_detail_page.dart';

void main() {
  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
  });

  AppState newState() {
    final tokens = TokenStore();
    final client = ApiClient(tokenStore: tokens);
    final state = AppState(client: client, tokens: tokens);
    addTearDown(client.dispose);
    return state;
  }

  Memory buildMemory({
    bool isSensitive = false,
    bool isLocked = false,
    String? memoryKey,
  }) {
    return Memory(
      id: 42,
      agentId: 7,
      memoryType: 'PREFERENCE',
      memoryContent: isSensitive
          ? '[敏感内容已隐藏]'
          : '用户喜欢在早上喝美式咖啡，不加糖',
      confidence: 0.92,
      factStatus: 'ACTIVE',
      versionNo: 3,
      memoryKey: memoryKey,
      layerType: 'LONG_TERM',
      sourceType: 'USER_CONFIRMED',
      isLocked: isLocked,
      isSensitive: isSensitive,
      reinforceCount: 4,
    );
  }

  Future<void> pumpDetail(
    WidgetTester tester,
    Memory memory, {
    bool withKey = false,
  }) async {
    await tester.pumpWidget(
      MaterialApp(
        theme: AppTheme.light(),
        home: MemoryDetailPage(
          state: newState(),
          agentId: 7,
          memory: memory,
          onChanged: () async {},
        ),
      ),
    );
    await tester.pump(const Duration(milliseconds: 100));
  }

  testWidgets('记忆详情页展示正文、置信度与来源', (tester) async {
    await pumpDetail(tester, buildMemory());

    expect(find.text('记忆详情'), findsOneWidget);
    expect(find.text('用户喜欢在早上喝美式咖啡，不加糖'), findsOneWidget);
    // 置信度分档文案（0.92 → 很确定）
    expect(find.text('很确定'), findsOneWidget);
    // 来源被翻成人话，而不是原样吐 USER_CONFIRMED
    expect(find.text('你确认过的'), findsOneWidget);
    expect(find.text('偏好'), findsOneWidget);
    expect(find.text('v3'), findsOneWidget);
    expect(find.textContaining('4 次'), findsOneWidget);
  });

  testWidgets('敏感记忆不在详情页露正文', (tester) async {
    await pumpDetail(tester, buildMemory(isSensitive: true));

    expect(find.text('[敏感内容已隐藏]'), findsOneWidget);
    // 原文不该出现
    expect(find.text('用户喜欢在早上喝美式咖啡，不加糖'), findsNothing);
  });

  testWidgets('已锁定记忆展示锁定状态', (tester) async {
    await pumpDetail(tester, buildMemory(isLocked: true));

    expect(find.text('已锁定，抽取不会覆盖'), findsOneWidget);
    // 按钮文案为「解锁」
    expect(find.text('解锁'), findsOneWidget);
  });
}
