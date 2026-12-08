import 'package:material_ui/material_ui.dart';

import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../domain/models/conversation.dart';

/// 一条消息气泡。
///
/// 三条状态规则（与原型 P-30 三屏一一对应）：
///   * 流式中：末尾一个闪烁光标，告诉用户「还在写」；
///   * 已停止：灰字「已停止」+「继续生成」，保留已生成的内容；
///   * 失败：就地显示原因，不外抛弹窗——**弹窗会盖住上文**，而用户往往需要
///     读着上文才能决定要不要重试。
class MessageBubble extends StatefulWidget {
  const MessageBubble({
    super.key,
    required this.message,
    this.streaming = false,
    this.onLongPress,
  });

  final ChatMessage message;
  final bool streaming;
  final VoidCallback? onLongPress;

  @override
  State<MessageBubble> createState() => _MessageBubbleState();
}

class _MessageBubbleState extends State<MessageBubble>
    with SingleTickerProviderStateMixin {
  late final AnimationController _caret = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 900),
  );

  @override
  void initState() {
    super.initState();
    if (widget.streaming) {
      _caret.repeat(reverse: true);
    }
  }

  @override
  void didUpdateWidget(MessageBubble oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.streaming && !_caret.isAnimating) {
      _caret.repeat(reverse: true);
    } else if (!widget.streaming && _caret.isAnimating) {
      _caret.stop();
      _caret.value = 0;
    }
  }

  @override
  void dispose() {
    _caret.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final message = widget.message;
    final isUser = message.isUser;

    return Padding(
      padding: const EdgeInsets.only(bottom: AppTheme.gap),
      child: Row(
        mainAxisAlignment:
            isUser ? MainAxisAlignment.end : MainAxisAlignment.start,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (!isUser) ...[
            CircleAvatar(
              radius: 14,
              backgroundColor: scheme.primaryContainer,
              foregroundColor: scheme.onPrimaryContainer,
              child: const Icon(Icons.eco, size: 15),
            ),
            const SizedBox(width: AppTheme.gapSmall),
          ],
          Flexible(
            child: GestureDetector(
              onLongPress: widget.onLongPress,
              child: Column(
                crossAxisAlignment: isUser
                    ? CrossAxisAlignment.end
                    : CrossAxisAlignment.start,
                children: [
                  _buildBody(context, scheme, message, isUser),
                  if (!isUser && message.status.isTerminal)
                    _buildFooter(context, scheme, message),
                ],
              ),
            ),
          ),
          if (isUser) const SizedBox(width: AppTheme.gapSmall),
        ],
      ),
    );
  }

  Widget _buildBody(
    BuildContext context,
    ColorScheme scheme,
    ChatMessage message,
    bool isUser,
  ) {
    // 失败且正文为空：不画一个空气泡，直接说明原因。
    if (message.isFailed && message.isBlank) {
      return Container(
        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
        decoration: BoxDecoration(
          color: scheme.errorContainer.withValues(alpha: 0.35),
          borderRadius: BorderRadius.circular(AppTheme.radius),
          border: Border.all(color: scheme.error.withValues(alpha: 0.25)),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.error_outline, size: 15, color: scheme.error),
            const SizedBox(width: 8),
            Flexible(
              child: Text(
                errorReason(message.errorCode),
                style: const TextStyle(fontSize: 13, height: 1.5),
              ),
            ),
          ],
        ),
      );
    }

    final text = message.content;
    final imageParts = message.parts
        .where((p) => p.isImage && (p.mediaUrl != null && p.mediaUrl!.isNotEmpty))
        .toList(growable: false);

    final bubble = Row(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.end,
      children: [
        Flexible(
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
            decoration: BoxDecoration(
              color: isUser ? scheme.primary : scheme.surfaceContainerHighest,
              borderRadius: BorderRadius.only(
                topLeft: const Radius.circular(AppTheme.radius),
                topRight: const Radius.circular(AppTheme.radius),
                bottomLeft: Radius.circular(isUser ? AppTheme.radius : 4),
                bottomRight: Radius.circular(isUser ? 4 : AppTheme.radius),
              ),
            ),
            child: SelectableText(
              text,
              style: TextStyle(
                fontSize: 15,
                height: 1.65,
                color: isUser ? scheme.onPrimary : scheme.onSurface,
              ),
            ),
          ),
        ),
        // 流式光标：只在文字末尾画一个竖线，不做「正在输入…」的省略号动画——
        // 后者会让用户以为模型在思考，而实际上正文已经在出来了。
        if (widget.streaming)
          Padding(
            padding: const EdgeInsets.only(left: 2, bottom: 12),
            child: FadeTransition(
              opacity: _caret,
              child: Container(
                width: 2,
                height: 16,
                color: scheme.primary,
              ),
            ),
          ),
      ],
    );

    if (imageParts.isEmpty) {
      // 纯图片消息没有文字：不要画一个空气泡，只显示图片。
      if (text.trim().isEmpty) {
        return const SizedBox.shrink();
      }
      return bubble;
    }

    // 图片在气泡上方单独排布（不塞进气泡内，保持正文可选中、图片可缩放）。
    return Column(
      crossAxisAlignment:
          isUser ? CrossAxisAlignment.end : CrossAxisAlignment.start,
      children: [
        for (final part in imageParts)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(AppTheme.radius),
              child: Image.network(
                part.mediaUrl!,
                width: 200,
                fit: BoxFit.cover,
                errorBuilder: (_, _, _) => Container(
                  width: 200,
                  height: 120,
                  color: scheme.surfaceContainerHighest,
                  child: Icon(Icons.broken_image_outlined,
                      color: scheme.onSurfaceVariant),
                ),
                loadingBuilder: (context, child, progress) {
                  if (progress == null) {
                    return child;
                  }
                  return Container(
                    width: 200,
                    height: 120,
                    color: scheme.surfaceContainerHighest,
                    child: const Center(
                      child: SizedBox(
                        width: 20,
                        height: 20,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      ),
                    ),
                  );
                },
              ),
            ),
          ),
        if (text.trim().isNotEmpty) bubble,
      ],
    );
  }

  Widget _buildFooter(
    BuildContext context,
    ColorScheme scheme,
    ChatMessage message,
  ) {
    final pieces = <String>[];
    if (message.isCancelled) {
      pieces.add('已停止');
    } else if (message.isFailed) {
      pieces.add(errorReason(message.errorCode));
    } else if (message.promptTokens != null && message.completionTokens != null) {
      // 用量只给「输入/输出 token」，不折算成钱——钱的口径随供应商变，
      // 而这个数字用户能自己对上没有歧义。
      pieces.add(
        '${Numbers.grouped(message.promptTokens!)} + '
        '${Numbers.grouped(message.completionTokens!)} tokens',
      );
    }
    if (pieces.isEmpty) {
      return const SizedBox.shrink();
    }
    return Padding(
      padding: const EdgeInsets.only(top: 5, left: 2),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            pieces.join(' · '),
            style: TextStyle(
              fontSize: 11,
              color: message.isFailed
                  ? scheme.error
                  : scheme.onSurfaceVariant.withValues(alpha: 0.75),
            ),
          ),
          if (message.createdAt != null) ...[
            Text(
              ' · ${Timestamps.clock(message.createdAt)}',
              style: TextStyle(
                fontSize: 11,
                color: scheme.onSurfaceVariant.withValues(alpha: 0.75),
              ),
            ),
          ],
        ],
      ),
    );
  }

  /// 把错误码翻成人话。
  ///
  /// 只覆盖客户端**能给出确定性建议**的码；其余原样返回 `服务暂时不可用（1606）` 式文本，
  /// 让用户报障时能把码念出来。**不猜原因**：猜错比不猜更伤信任。
  static String errorReason(String? code) {
    switch (code) {
      case ErrorCodes.quotaInsufficient:
        return '额度不够了，这次没有发出';
      case ErrorCodes.quotaExhausted:
        return '本期额度已用完，下个周期恢复';
      case ErrorCodes.modelGatewayTimeout:
        return '模型响应超时，已自动退回预扣额度';
      case ErrorCodes.modelUpstreamError:
        return '上游模型出错，已自动退回预扣额度';
      case ErrorCodes.streamTicketExpired:
        return '连接中断，已停止生成';
      case ErrorCodes.streamTicketInvalid:
        return '连接票据已失效，请重新发送';
      case ErrorCodes.rateLimited:
        return '操作太快了，稍等一下';
      case null:
        return '生成中断';
      default:
        return '生成失败（$code）';
    }
  }
}
