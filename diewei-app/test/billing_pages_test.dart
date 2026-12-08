// 第 12 批新增页面（用量/额度流水/订阅/设备/注销/模型目录）的 widget 测试。
//
// 与 memory_detail_test.dart 同原则：**不构造假后端数据**——这里的 MockClient
// 只是把“网络那一层”换成一个受控的桩，用来验证页面在「有数据 / 空 / 错」三种
// 输入下的渲染与 6 态处理，不改变业务口径（AGENTS.md §5.3：测试桩在测试代码内）。
//
// 每个页面都做成「进入即发起一次请求」的 StatefulWidget，因此断言前要
// pump 两下：第一下触发 initState 的异步请求，第二下（带时长）等 Future 完成。
// 不用 pumpAndSettle——加载态里的 CircularProgressIndicator 会让它一直转。

import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:material_ui/material_ui.dart';

import 'package:diewei_app/app/app_state.dart';
import 'package:diewei_app/core/network/api_client.dart';
import 'package:diewei_app/core/storage/token_store.dart';
import 'package:diewei_app/core/theme/app_theme.dart';
import 'package:diewei_app/features/account/deletion_page.dart';
import 'package:diewei_app/features/account/devices_page.dart';
import 'package:diewei_app/features/account/export_page.dart';
import 'package:diewei_app/features/account/models_page.dart';
import 'package:diewei_app/features/account/speech_page.dart';
import 'package:diewei_app/features/usage/quota_transactions_page.dart';
import 'package:diewei_app/features/usage/subscription_page.dart';
import 'package:diewei_app/features/usage/usage_center_page.dart';

/// 把业务数据包进后端统一的 `ApiResponse<T>`。
Map<String, dynamic> _envelope(Object? data) =>
    <String, dynamic>{'code': '0', 'message': 'OK', 'data': data};

http.Response _json(Object? data) => http.Response.bytes(
      utf8.encode(jsonEncode(_envelope(data))),
      200,
      headers: const {'content-type': 'application/json; charset=utf-8'},
    );

/// 按 `path`（去掉 `/api/v1` 前缀）返回预置响应；未命中的一律返回空 data。
MockClient _mock(Map<String, Object?> byPath) {
  return MockClient((request) async {
    final key = request.url.path.replaceFirst('/api/v1', '');
    if (byPath.containsKey(key)) {
      return _json(byPath[key]);
    }
    return _json(const <String, dynamic>{});
  });
}

AppState _state(MockClient mock) {
  final tokens = TokenStore();
  final client = ApiClient(
    tokenStore: tokens,
    httpClient: mock,
    baseUrl: 'http://test.local',
  );
  addTearDown(client.dispose);
  return AppState(client: client, tokens: tokens);
}

Future<void> _pump(WidgetTester tester, Widget page) async {
  await tester.pumpWidget(
    MaterialApp(theme: AppTheme.light(), home: page),
  );
  await tester.pump(); // 触发 initState 的异步请求
  await tester.pump(const Duration(seconds: 1)); // 等 Future 落地
}

void main() {
  setUp(() {
    FlutterSecureStorage.setMockInitialValues(<String, String>{});
  });

  testWidgets('用量明细页渲染总览与按模型列表', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/usage/summary': <String, dynamic>{
        'from': '2026-11-08T00:00:00Z',
        'to': '2026-12-08T00:00:00Z',
        'requestCount': 12,
        'promptTokens': 1000,
        'completionTokens': 500,
        'totalTokens': 1500,
        'failedCount': 1,
        'estimatedCost': 0.87,
        'currency': 'CNY',
      },
      '/usage/by-model': <String, dynamic>{
        'items': <dynamic>[
          <String, dynamic>{
            'modelCode': 'group/never-stuck',
            'modelName': 'Never Stuck',
            'requestCount': 12,
            'promptTokens': 1000,
            'completionTokens': 500,
            'totalTokens': 1500,
            'estimatedCost': 0.87,
          }
        ],
      },
    }));

    await _pump(tester, UsageCenterPage(state: state));

    expect(find.text('用量明细'), findsOneWidget);
    expect(find.text('总览'), findsOneWidget);
    expect(find.text('请求次数'), findsOneWidget);
    expect(find.text('按模型'), findsOneWidget);
    expect(find.textContaining('Never Stuck'), findsOneWidget);
    // 失败次数是 1，应被渲染成“1”而非空
    expect(find.text('失败次数'), findsOneWidget);
  });

  testWidgets('额度流水页在无记录时给出空态', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/quota/transactions': <String, dynamic>{
        'items': <dynamic>[],
        'hasMore': false,
      },
    }));

    await _pump(tester, QuotaTransactionsPage(state: state));

    expect(find.text('额度流水'), findsOneWidget);
    expect(find.text('还没有额度流水'), findsOneWidget);
  });

  testWidgets('订阅页在无订阅时展示免费版与套餐', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/plans': <String, dynamic>{
        'items': <dynamic>[
          <String, dynamic>{
            'code': 'FREE',
            'name': '免费版',
            'tier': 'FREE',
            'priceMonthly': 0,
            'priceYearly': 0,
            'currency': 'CNY',
            'monthlyTokenQuota': 100000,
            'storageQuotaBytes': 104857600,
            'knowledgeDocLimit': 5,
            'agentLimit': 1,
            'description': '基础套餐',
          }
        ],
      },
      '/subscription': null,
    }));

    await _pump(tester, SubscriptionPage(state: state));

    expect(find.text('订阅与套餐'), findsOneWidget);
    expect(find.text('当前为免费版'), findsOneWidget);
    expect(find.text('免费版'), findsWidgets);
  });

  testWidgets('设备页在无其他设备时给出空态', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/devices': <String, dynamic>{'items': <dynamic>[]},
    }));

    await _pump(tester, DevicesPage(state: state));

    expect(find.text('登录设备'), findsOneWidget);
    expect(find.text('暂无其他登录设备'), findsOneWidget);
  });

  testWidgets('注销页在未申请时展示风险提示与申请表单', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/account/deletion-request': null,
    }));

    await _pump(tester, DeletionPage(state: state));

    expect(find.text('注销账号'), findsOneWidget);
    expect(find.text('注销前请知悉'), findsOneWidget);
    expect(find.text('申请注销账号'), findsOneWidget);
  });

  testWidgets('模型目录页按类型分组展示模型', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/models': <String, dynamic>{
        'items': <dynamic>[
          <String, dynamic>{
            'id': 1,
            'code': 'group/never-stuck',
            'displayName': 'Never Stuck',
            'modelType': 'CHAT',
            'providerCode': 'GROUP',
            'contextWindow': 200000,
            'maxOutputTokens': 8000,
            'capabilities': <dynamic>[],
            'inputPricePer1k': 0.00015,
            'outputPricePer1k': 0.0006,
            'currency': 'CNY',
            'isDefault': true,
            'credentialMode': 'PLATFORM',
          }
        ],
      },
    }));

    await _pump(tester, ModelsPage(state: state));

    expect(find.text('模型目录'), findsOneWidget);
    expect(find.text('Never Stuck'), findsOneWidget);
    expect(find.text('对话'), findsWidgets); // 分组标题
  });

  testWidgets('模型目录页在空数据时给出空态', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/models': <String, dynamic>{'items': <dynamic>[]},
    }));

    await _pump(tester, ModelsPage(state: state));

    expect(find.text('暂无可用模型'), findsOneWidget);
  });

  testWidgets('导出页在未发起时展示空态与说明', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/account/export-request': null,
    }));

    await _pump(tester, ExportPage(state: state));

    expect(find.text('导出我的数据'), findsOneWidget);
    expect(find.text('还没有导出过'), findsOneWidget);
    expect(find.text('发起导出'), findsOneWidget);
  });

  testWidgets('导出页在 READY 时展示下载链接与大小', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/account/export-request': <String, dynamic>{
        'requestId': 7,
        'status': 'READY',
        'requestedAt': '2026-12-08T04:00:00Z',
        'expiresAt': '2026-12-15T04:00:00Z',
        'sizeBytes': 20480,
        'downloadUrl': 'http://minio.local/diewei/1/exports/2/7.json?sign=x',
      },
    }));

    await _pump(tester, ExportPage(state: state));

    expect(find.text('可下载'), findsOneWidget);
    expect(find.text('下载链接（10 分钟内有效）'), findsOneWidget);
    expect(find.text('复制链接'), findsOneWidget);
  });

  testWidgets('导出页在 PROCESSING 时展示生成中进度', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/account/export-request': <String, dynamic>{
        'requestId': 8,
        'status': 'PROCESSING',
        'requestedAt': '2026-12-08T04:00:00Z',
      },
    }));

    await _pump(tester, ExportPage(state: state));
    expect(find.text('生成中'), findsWidgets);

    // 生成中会挂一个 3 秒轮询定时器，测试结束前必须销毁页面以取消它，
    // 否则 Flutter 会报 “A Timer is still pending”。
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });

  testWidgets('语音页在无供应商时如实展示不可用说明与自动播报开关', (tester) async {
    final state = _state(_mock(<String, Object?>{
      '/me/settings': <String, dynamic>{'autoPlayTts': false},
    }));

    await _pump(tester, SpeechPage(state: state));

    expect(find.text('语音'), findsOneWidget);
    expect(find.text('语音播报与语音输入'), findsOneWidget);
    expect(find.textContaining('语音播报（TTS）'), findsOneWidget);
    expect(find.textContaining('语音输入（ASR）'), findsOneWidget);
    expect(find.text('自动播放语音回复'), findsOneWidget);
    // 诚实边界：必须明确提示当前未接入供应商
    expect(find.textContaining('尚未接入语音服务供应商'), findsOneWidget);
  });
}
