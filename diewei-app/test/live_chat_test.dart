/// 活体测试：用**App 自己的代码**打真实后端与真实模型。
///
/// 为什么需要这一层：冒烟脚本（`database/scripts/smoke_chat.sh`）证明的是
/// 后端契约，`flutter test` 证明的是纯函数与 widget 树，两者之间有一整段
/// 没有任何测试覆盖的代码——`ConversationRepository` 的请求拼装、
/// `SseClient` 的逐行解析、`ChatController` 的状态收敛。这段代码出错时
/// 后端日志完全干净（请求发出去了、响应也正常），只有界面是错的。
///
/// 默认跳过。设置环境变量后跑：
///
/// ```bash
/// DIEWEI_LIVE_BASE=http://127.0.0.1:8080 flutter test test/live_chat_test.dart
/// ```
///
/// 登录账号默认用演示账号，可用 `DIEWEI_LIVE_EMAIL` / `DIEWEI_LIVE_PASSWORD` 覆盖。
/// 前置条件：`bash database/scripts/start_demo.sh` 已起后端，且上游模型网关可达。
library;

import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

import 'package:diewei_app/core/network/api_client.dart';
import 'package:diewei_app/core/network/sse_client.dart';
import 'package:diewei_app/core/storage/token_store.dart';
import 'package:diewei_app/data/repositories/agent_repository.dart';
import 'package:diewei_app/data/repositories/auth_repository.dart';
import 'package:diewei_app/data/repositories/conversation_repository.dart';
import 'package:diewei_app/domain/models/agent.dart';
import 'package:diewei_app/domain/models/conversation.dart';
import 'package:diewei_app/features/chat/chat_controller.dart';

/// 只在内存里放令牌的 `TokenStore`。
///
/// 真实现走 `flutter_secure_storage`（Android Keystore / iOS Keychain），
/// 那是平台通道，在 Dart VM 里调不通。**只覆写公开方法、不碰内部字段**，
/// 这样被替换掉的只是「令牌存哪儿」，网络与解析逻辑一行都没变。
class _MemoryTokenStore extends TokenStore {
  String? _access;
  String? _refresh;

  @override
  Future<String?> readAccessToken() async => _access;

  @override
  Future<String?> readRefreshToken() async => _refresh;

  @override
  Future<String> deviceId() async => 'live-e2e-device';

  @override
  Future<void> save({required String access, required String refresh}) async {
    _access = access;
    _refresh = refresh;
  }

  @override
  Future<void> saveRotated({
    required String access,
    required String refresh,
  }) =>
      save(access: access, refresh: refresh);

  @override
  Future<void> clear() async {
    _access = null;
    _refresh = null;
  }
}

/// 记录每次通知时的助手正文长度，用来证明「回复是一段段流进来的」，
/// 而不是一次性整体返回后填进气泡。
class _DeltaRecorder {
  _DeltaRecorder(this.controller) {
    controller.addListener(_onChanged);
  }

  final ChatController controller;
  final List<int> lengths = <int>[];

  void _onChanged() {
    if (controller.messages.isEmpty) {
      return;
    }
    final last = controller.messages.last;
    if (last.isUser) {
      return;
    }
    final len = last.content.length;
    if (lengths.isEmpty || lengths.last != len) {
      lengths.add(len);
    }
  }

  void stop() => controller.removeListener(_onChanged);
}

void main() {
  final base = Platform.environment['DIEWEI_LIVE_BASE'];
  final email = Platform.environment['DIEWEI_LIVE_EMAIL'] ?? 'demo@diewei.local';
  final password =
      Platform.environment['DIEWEI_LIVE_PASSWORD'] ?? 'demo12345678';

  setUpAll(() {
    // `flutter test` 默认装了一个 `HttpOverrides`，把所有真实请求变成
    // 不落地的 `HTTP 400`（见运行时那条 「all HTTP requests will return
    // status code 400」警告）。本文件要的就是真网络，所以摘掉它。
    // **这不是在绕过被测代码的限制**：被测的 `ApiClient` 在 App 里本来
    // 就走真实 socket，被限制的只是测试进程。
    HttpOverrides.global = null;
  });

  test(
    'App 自己的对话链路能打真实后端并收到流式回复',
    () async {
      final tokens = _MemoryTokenStore();
      final client = ApiClient(tokenStore: tokens, baseUrl: base);
      final auth = AuthRepository(client, tokens);

      // ① 登录：走 AuthRepository 的真实实现，拿到真令牌。
      final user = await auth.login(email: email, password: password);
      expect(user.id, greaterThan(0), reason: '登录应返回真实用户 id');
      expect(
        await tokens.readAccessToken(),
        isNotNull,
        reason: '登录成功后令牌应已落库（这里落在内存）',
      );

      // ② Agent 列表：对话页首屏就靠它，空列表会让四个页签全空态。
      final agents = await AgentRepository(client).list(status: 'ACTIVE');
      expect(agents.items, isNotEmpty, reason: '演示账号应至少有一个 ACTIVE Agent');
      final Agent agent = agents.items.first;

      // ③ 建会话 + 发消息：完全走 ChatController，与点「发送」按钮同一条路径。
      final sse = SseClient(baseUrl: base);
      final controller = ChatController(
        conversations: ConversationRepository(client),
        sse: sse,
        agent: agent,
      );
      final recorder = _DeltaRecorder(controller);

      try {
        final conv = await controller.createSession(title: 'App 活体测试');
        expect(conv, isNotNull, reason: '建会话应成功');
        expect(controller.current?.id, conv!.id);

        // 用一句必须产生正文的话：模型若只回空串，下面的断言会直接抓到。
        await controller.send('用一句话介绍你自己，不要用列表。');

        final messages = controller.messages;
        expect(
          messages.length,
          2,
          reason: '应恰好有一条用户消息与一条助手消息，实际 ${messages.length} 条',
        );

        final userMsg = messages.first;
        final reply = messages.last;

        expect(userMsg.isUser, isTrue);
        expect(userMsg.id, greaterThan(0), reason: '用户消息应已换成服务端 id');
        expect(userMsg.content, contains('介绍'));
        expect(userMsg.status, MessageStatus.completed);

        expect(reply.isUser, isFalse);
        expect(reply.id, greaterThan(0), reason: '助手消息应已换成服务端 id');
        expect(
          reply.status,
          MessageStatus.completed,
          reason: '流应正常收尾，实际 ${reply.status.wire}，'
              '错误码 ${reply.errorCode}，正文「${reply.content}」',
        );
        expect(
          reply.content.trim(),
          isNotEmpty,
          reason: '助手正文不能为空——空回复是最难在日志里发现的那类失败',
        );
        expect(reply.finishedAt, isNotNull, reason: 'done 事件应写入结束时间');

        // ④ 流式证据：正文长度是逐段增长的，不是 0 直接跳到终值。
        expect(
          recorder.lengths.length,
          greaterThan(1),
          reason: '应收到多次增量，实际长度序列 ${recorder.lengths}',
        );
        expect(
          recorder.lengths.first,
          lessThan(recorder.lengths.last),
          reason: '增量应单调增长，实际 ${recorder.lengths}',
        );

        // ⑤ 收尾后应自动回拉一次真消息，把流式事件里没有的字段补上。
        //    这些字段（模型名、token 用量、延迟）只存在于落库行上，
        //    气泡底部那行「模型 + 用量」依赖它们；不回拉就要退出会话再进来才看得到。
        ChatMessage enriched = reply;
        for (var i = 0; i < 40; i++) {
          await Future<void>.delayed(const Duration(milliseconds: 100));
          final last = controller.messages.last;
          if (last.modelCode != null || last.completionTokens != null) {
            enriched = last;
            break;
          }
        }
        expect(
          enriched.modelCode,
          isNotNull,
          reason: '收尾后应回拉到模型名（流事件里没有这个字段）',
        );
        expect(
          enriched.completionTokens,
          isNotNull,
          reason: '收尾后应回拉到 token 用量，气泡上的用量行靠它',
        );
        expect(
          enriched.content,
          reply.content,
          reason: '回拉不应改变正文',
        );

        // ⑥ 落库核对：重新拉一遍消息列表，正文与服务端一致。
        //    这一步能抓到「本地拼接对了但服务端存的是别的」这类问题。
        final page = await ConversationRepository(client).messages(conv.id);
        final persisted = page.items
            .where((m) => m.role == MessageRole.assistant)
            .toList(growable: false);
        expect(persisted, isNotEmpty, reason: '服务端应已落库助手消息');
        expect(
          persisted.last.content,
          reply.content,
          reason: '界面上的正文应与落库正文完全一致',
        );

        // ⑦ 会话计数：首条消息发出后服务端应记到 2 条。
        final sessions =
            await ConversationRepository(client).list(agentId: agent.id);
        final again = sessions.items.where((s) => s.id == conv.id);
        expect(again, isNotEmpty);
        expect(again.first.messageCount, greaterThanOrEqualTo(2));

        // 诊断输出：跑一次就能把链路证据留在日志里。
        // ignore: avoid_print
        print('LIVE_CHAT_OK agent=${agent.id} conversation=${conv.id} '
            'userMessage=${userMsg.id} assistantMessage=${reply.id} '
            'deltaCount=${recorder.lengths.length} '
            'replyChars=${reply.content.length} '
            'promptTokens=${enriched.promptTokens} '
            'completionTokens=${enriched.completionTokens} '
            'latencyMs=${enriched.latencyMs} '
            'model=${enriched.modelCode}');
        // ignore: avoid_print
        print('LIVE_CHAT_REPLY=${reply.content.replaceAll('\n', ' / ')}');
      } finally {
        recorder.stop();
        controller.dispose();
        sse.dispose();
        client.dispose();
      }
    },
    skip: base == null
        ? '需要真实后端：DIEWEI_LIVE_BASE=http://127.0.0.1:8080 '
            'flutter test test/live_chat_test.dart'
        : false,
    timeout: const Timeout(Duration(minutes: 3)),
  );
}
