import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;

import '../config/app_config.dart';
import '../error/api_exception.dart';

/// 一条 SSE 事件。
///
/// 服务端（`StreamController.SseEventSink`）发的是 `id` + `event` + `data` 三段，
/// `data` 是 JSON 文本。心跳是注释行（`:keepalive`），不会产生事件。
class SseEvent {
  const SseEvent({required this.event, required this.data, this.id});

  /// 事件名：`meta` / `delta` / `usage` / `error` / `done`。
  final String event;

  /// 已解析成 Map 的载荷。解析失败时是空表——调用方按「字段缺失」处理，
  /// 不能因为一条坏帧把整个对话框打崩。
  final Map<String, dynamic> data;

  /// 事件 id，用于 `Last-Event-ID` 续传。
  final String? id;

  String get text => data['text'] is String ? data['text'] as String : '';
}

/// SSE 连接句柄。
///
/// 单独包一层而不是直接返回 `Stream`：调用方需要在「流结束」之外还能主动断开
/// （用户点停止、页面销毁），而 `Stream` 本身没有 abort 语义。
class SseConnection {
  SseConnection._(this.events, this._abort);

  final Stream<SseEvent> events;
  final Future<void> Function() _abort;
  bool _closed = false;

  Future<void> close() async {
    if (_closed) {
      return;
    }
    _closed = true;
    await _abort();
  }
}

/// SSE 客户端。
///
/// **为什么自己解析而不是用 EventSource**：Web 端原生 `EventSource` 只能发 GET、
/// 不能带自定义头，而续传要用 Bearer；移动端更是没有 `EventSource`。
/// 用 `http.Client().send()` 拿到原始字节流自己按行切，两端行为一致。
///
/// **为什么用 `send` 而不是 `get`**：`http.get` 会把整个响应体读完才返回，
/// 对 `text/event-stream` 等于永远不返回。
class SseClient {
  SseClient({http.Client? client, String? baseUrl})
      : _client = client ?? http.Client(),
        baseUri = Uri.parse(baseUrl ?? AppConfig.apiBaseUrl);

  final http.Client _client;

  /// 后端根地址。供调用方拼流地址用——`AppConfig.apiBaseUrl` 是静态推导，
  /// 而这里保存的可能是构造时注入的地址（测试/多环境）。
  final Uri baseUri;

  /// 建立连接。
  ///
  /// [uri] 里必须已经带上票据（`?ticket=...`）——票据只能用一次，
  /// 重连要走新的票据，所以这里不做自动重连。
  SseConnection connect(Uri uri) {
    final controller = StreamController<SseEvent>();
    StreamSubscription<String>? lines;
    var aborted = false;

    Future<void> abort() async {
      aborted = true;
      await lines?.cancel();
      if (!controller.isClosed) {
        await controller.close();
      }
    }

    controller.onCancel = abort;

    Future<void> start() async {
      try {
        final request = http.Request('GET', uri);
        request.headers['Accept'] = 'text/event-stream';
        request.headers['Cache-Control'] = 'no-cache';

        final response = await _client.send(request);
        if (aborted) {
          return;
        }
        if (response.statusCode != 200) {
          // 开流之前的失败（票据失效 1304/1305、并发超限 1310）是正常 JSON。
          final body = await response.stream.bytesToString();
          controller.addError(_errorOf(response, body));
          await controller.close();
          return;
        }

        var eventName = 'message';
        final dataLines = <String>[];
        String? lastId;

        lines = response.stream
            .transform(utf8.decoder)
            .transform(const LineSplitter())
            .listen(
          (line) {
            if (line.startsWith(':')) {
              // 注释行 = 心跳，只用来续命，不产生事件
              return;
            }
            if (line.isEmpty) {
              if (dataLines.isEmpty) {
                eventName = 'message';
                return;
              }
              final raw = dataLines.join('\n');
              dataLines.clear();
              final name = eventName;
              eventName = 'message';
              controller.add(SseEvent(
                event: name,
                data: _decode(raw),
                id: lastId,
              ));
              return;
            }
            final colon = line.indexOf(':');
            final field = colon < 0 ? line : line.substring(0, colon);
            var value = colon < 0 ? '' : line.substring(colon + 1);
            if (value.startsWith(' ')) {
              value = value.substring(1);
            }
            switch (field) {
              case 'event':
                eventName = value;
              case 'data':
                dataLines.add(value);
              case 'id':
                lastId = value;
              default:
                // retry 等字段当前不用
                break;
            }
          },
          onError: (Object error) {
            if (!controller.isClosed) {
              controller.addError(_wrap(error));
              unawaited(controller.close());
            }
          },
          onDone: () {
            if (!controller.isClosed) {
              unawaited(controller.close());
            }
          },
          cancelOnError: true,
        );
      } catch (error) {
        if (!aborted && !controller.isClosed) {
          controller.addError(_wrap(error));
          await controller.close();
        }
      }
    }

    unawaited(start());
    return SseConnection._(controller.stream, abort);
  }

  void dispose() => _client.close();

  static Map<String, dynamic> _decode(String raw) {
    if (raw.isEmpty) {
      return const <String, dynamic>{};
    }
    try {
      final decoded = jsonDecode(raw);
      return decoded is Map<String, dynamic> ? decoded : const <String, dynamic>{};
    } on FormatException {
      return const <String, dynamic>{};
    }
  }

  static ApiException _wrap(Object error) {
    if (error is ApiException) {
      return error;
    }
    return ApiException.network('连接中断，请重试');
  }

  static ApiException _errorOf(http.StreamedResponse response, String body) {
    if (body.isNotEmpty) {
      try {
        final decoded = jsonDecode(body);
        if (decoded is Map<String, dynamic>) {
          final code = decoded['code'];
          final message = decoded['message'];
          if (code is String) {
            return ApiException(
              code: code,
              message: message is String && message.isNotEmpty ? message : '建立连接失败',
              httpStatus: response.statusCode,
              requestId: decoded['requestId'] is String
                  ? decoded['requestId'] as String
                  : null,
            );
          }
        }
      } on FormatException {
        // 落到下面按状态码兜底
      }
    }
    return ApiException(
      code: '',
      message: '建立连接失败（HTTP ${response.statusCode}）',
      httpStatus: response.statusCode,
    );
  }
}
