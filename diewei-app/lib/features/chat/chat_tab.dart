import 'dart:async';
import 'dart:typed_data';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/services.dart' show Clipboard, ClipboardData;
import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/util/file_utils.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/agent.dart';
import '../../domain/models/conversation.dart';
import 'chat_controller.dart';
import 'message_bubble.dart';

/// 对话页签。
///
/// 一个页签里装两屏：会话列表（P-31）与对话（P-30）。用同一个 StatefulWidget
/// 而不是两个路由——用户从列表进对话时要能立刻返回，`Navigator` 会让底部页签
/// 一起消失，那不是这个产品的信息架构。
class ChatTab extends StatefulWidget {
  const ChatTab({super.key, required this.state});

  final AppState state;

  @override
  State<ChatTab> createState() => _ChatTabState();
}

class _ChatTabState extends State<ChatTab> {
  ChatController? _controller;
  final _composer = TextEditingController();
  final _scroll = ScrollController();
  bool _showArchived = false;

  /// 待发送的图片（已选、尚未随消息发出去的）。
  ///
  /// 每条占一个占位卡；上传成功后才拿到 `mediaAssetId`，失败时卡片标红可重试。
  /// **不预上传**：用户选了图又删掉就不该占存储与额度，所以上传发生在
  /// 「选完立即后台上传」但资产归属本次消息——这里保留 assetId 与本地预览。
  final List<_PendingImage> _pendingImages = [];

  /// 正在挑选/上传图片时禁用发送，避免用户以为没反应而重复点。
  bool _pickingImage = false;

  /// 控制器当前绑定的 Agent。
  ///
  /// **不能用 `oldWidget.state.currentAgent` 和 `widget.state.currentAgent` 比**：
  /// 两者是同一个 `AppState` 实例，读到的永远是同一份（已经更新过的）值，
  /// 比较结果恒为「没变」。踩过一次：登录后 Agent 列表是异步补上的，
  /// 首帧建控制器时 `currentAgent` 还是 null，之后通知到达却没重建控制器，
  /// 对话页就永远停在转圈。
  int? _boundAgentId;

  @override
  void initState() {
    super.initState();
    _bindController();
  }

  @override
  void didUpdateWidget(ChatTab oldWidget) {
    super.didUpdateWidget(oldWidget);
    // 换了 Agent 就换控制器：四个页签都只显示当前 Agent 的数据。
    if (_boundAgentId != widget.state.currentAgent?.id) {
      _controller?.removeListener(_onControllerChanged);
      _controller?.dispose();
      _controller = null;
      _composer.clear();
      _bindController();
    }
  }

  void _bindController() {
    final agent = widget.state.currentAgent;
    _boundAgentId = agent?.id;
    if (agent == null) {
      return;
    }
    final controller = ChatController(
      conversations: widget.state.conversations,
      sse: widget.state.sse,
      agent: agent,
    );
    controller.addListener(_onControllerChanged);
    _controller = controller;
    controller.loadSessions(archived: _showArchived);
  }

  void _onControllerChanged() {
    if (!mounted) {
      return;
    }
    setState(() {});
    _scrollToBottom();
  }

  void _scrollToBottom() {
    // 下一帧再滚：此刻消息还没进布局，现在算 maxScrollExtent 拿到的是旧值。
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scroll.hasClients) {
        _scroll.animateTo(
          _scroll.position.maxScrollExtent,
          duration: const Duration(milliseconds: 180),
          curve: Curves.easeOut,
        );
      }
    });
  }

  /// 两条消息是否跨了一天（用于在消息流里插日期分隔）。
  /// 拿不到时间就不分隔，宁可少画一条，也不按错误日期分错组。
  bool _shouldShowDay(ChatMessage? prev, ChatMessage current) {
    final now = current.createdAt;
    if (now == null) {
      return false;
    }
    final before = prev?.createdAt;
    if (before == null) {
      return true;
    }
    final a = now.toLocal();
    final b = before.toLocal();
    return a.year != b.year || a.month != b.month || a.day != b.day;
  }

  @override
  void dispose() {
    _controller?.removeListener(_onControllerChanged);
    _controller?.dispose();
    _composer.dispose();
    _scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final agent = widget.state.currentAgent;
    final controller = _controller;

    if (agent == null) {
      return Scaffold(
        appBar: AppBar(title: const Text('对话')),
        body: StateViews.empty(
          icon: Icons.forum_outlined,
          title: '还没有 Agent',
          body: 'Agent 是对话的另一半。先去「我的」里创建，或者用创建向导生成一个。',
        ),
      );
    }
    if (controller == null) {
      return Scaffold(body: StateViews.loading());
    }

    final current = controller.current;
    return Scaffold(
      appBar: _buildAppBar(context, agent, controller, current),
      body: current == null
          ? _buildSessionList(context, controller)
          : _buildConversation(context, controller, current),
    );
  }

  PreferredSizeWidget _buildAppBar(
    BuildContext context,
    Agent agent,
    ChatController controller,
    Conversation? current,
  ) {
    final scheme = Theme.of(context).colorScheme;
    return AppBar(
      leading: current == null
          ? null
          : IconButton(
              tooltip: '返回会话列表',
              icon: const Icon(Icons.arrow_back),
              onPressed: () {
                controller.closeSession();
                controller.loadSessions(archived: _showArchived);
              },
            ),
      titleSpacing: current == null ? AppTheme.gap : 0,
      title: InkWell(
        borderRadius: BorderRadius.circular(8),
        onTap: () => _showAgentSwitcher(context),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 4),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              CircleAvatar(
                radius: 15,
                backgroundColor: scheme.primaryContainer,
                foregroundColor: scheme.onPrimaryContainer,
                child: Text(
                  agent.name.characters.first.toUpperCase(),
                  style: const TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
              const SizedBox(width: 10),
              Flexible(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      agent.name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        fontSize: 16,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    if (current != null)
                      Text(
                        current.title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 11,
                          color: scheme.onSurfaceVariant,
                        ),
                      ),
                  ],
                ),
              ),
              const SizedBox(width: 2),
              Icon(
                Icons.expand_more,
                size: 18,
                color: scheme.onSurfaceVariant,
              ),
            ],
          ),
        ),
      ),
      actions: [
        if (current == null)
          IconButton(
            tooltip: _showArchived ? '查看进行中的会话' : '查看已归档的会话',
            icon: Icon(
              _showArchived ? Icons.unarchive_outlined : Icons.archive_outlined,
            ),
            onPressed: () {
              setState(() => _showArchived = !_showArchived);
              controller.loadSessions(archived: _showArchived);
            },
          ),
        IconButton(
          tooltip: '新建对话',
          icon: const Icon(Icons.add_comment_outlined),
          onPressed: () async {
            await controller.createSession();
            setState(() {});
          },
        ),
        const SizedBox(width: 4),
      ],
    );
  }

  // ── 会话列表 ────────────────────────────────────────────────

  Widget _buildSessionList(BuildContext context, ChatController controller) {
    if (controller.loadingSessions && controller.sessions.isEmpty) {
      return StateViews.loading(hint: '正在读取会话…');
    }
    if (controller.sessionsError != null && controller.sessions.isEmpty) {
      return StateViews.error(
        controller.sessionsError!,
        onRetry: () => controller.loadSessions(archived: _showArchived),
      );
    }
    if (controller.sessions.isEmpty) {
      return StateViews.empty(
        icon: Icons.chat_bubble_outline,
        title: _showArchived ? '没有已归档的会话' : '今天想聊点什么',
        body: _showArchived
            ? '归档只是把会话从列表里收起来，随时可以在这里找回来。'
            : '说第一句话，它就会开始记你。不用先给它喂资料——聊过的东西自己会沉下来。',
        actionLabel: _showArchived ? null : '开始新对话',
        onAction: _showArchived
            ? null
            : () async {
                await controller.createSession();
                setState(() {});
              },
      );
    }

    // 按日期分段：今天 / 昨天 / 本周 / 更早。分段标题在列表里只出现一次。
    final grouped = <String, List<Conversation>>{};
    for (final session in controller.sessions) {
      final key = Timestamps.section(session.lastMessageAt ?? session.createdAt);
      grouped.putIfAbsent(key, () => <Conversation>[]).add(session);
    }
    const order = ['今天', '昨天', '本周', '更早'];
    final sections = order.where(grouped.containsKey).toList();

    return RefreshIndicator(
      onRefresh: () => controller.loadSessions(archived: _showArchived),
      child: ListView(
        padding: const EdgeInsets.symmetric(vertical: AppTheme.gapSmall),
        children: [
          for (final section in sections) ...[
            Padding(
              padding: const EdgeInsets.fromLTRB(
                AppTheme.gap,
                AppTheme.gap,
                AppTheme.gap,
                6,
              ),
              child: Text(
                section,
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w600,
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ),
            for (final session in grouped[section]!)
              Dismissible(
                key: ValueKey('session-${session.id}'),
                // 左滑归档、右滑删除——与长按菜单里的两个动作对齐。
                // 用 confirmDismiss 执行动作并恒返回 false：Dismissible 不自删，
                // 由 controller 从列表里移除后重建（返回 true 会让它在
                // 「已 dismiss 但仍在 tree」时断言失败）。
                background: _SwipeHint(
                  alignment: Alignment.centerLeft,
                  icon: Icons.archive_outlined,
                  label: '归档',
                  background: Theme.of(context).colorScheme.primaryContainer,
                  foreground: Theme.of(context).colorScheme.onPrimaryContainer,
                ),
                secondaryBackground: _SwipeHint(
                  alignment: Alignment.centerRight,
                  icon: Icons.delete_outline,
                  label: '删除',
                  background: Theme.of(context).colorScheme.errorContainer,
                  foreground: Theme.of(context).colorScheme.onErrorContainer,
                ),
                confirmDismiss: (direction) async {
                  if (direction == DismissDirection.endToStart) {
                    if (await _askDelete(context, session)) {
                      await controller.deleteSession(session);
                    }
                  } else {
                    await controller.archiveSession(session);
                  }
                  return false;
                },
                child: _SessionTile(
                  session: session,
                  onTap: () async {
                    await controller.openSession(session);
                    setState(() {});
                    _scrollToBottom();
                  },
                  onArchive: () => controller.archiveSession(session),
                  onRename: () => _promptRename(context, controller, session),
                  onDelete: () => _confirmDelete(context, controller, session),
                ),
              ),
          ],
          const SizedBox(height: 72),
        ],
      ),
    );
  }

  Future<void> _promptRename(
    BuildContext context,
    ChatController controller,
    Conversation session,
  ) async {
    final input = TextEditingController(text: session.title);
    final result = await showDialog<String>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('重命名会话'),
        content: TextField(
          controller: input,
          autofocus: true,
          maxLength: 100,
          decoration: const InputDecoration(labelText: '标题'),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () =>
                Navigator.of(dialogContext).pop(input.text.trim()),
            child: const Text('保存'),
          ),
        ],
      ),
    );
    input.dispose();
    if (result != null && result.isNotEmpty) {
      await controller.renameSession(session, result);
    }
  }

  /// 只问「删不删」，不做删除动作——供长按菜单（问完自己删）与左滑
  /// （问完由 Dismissible 回调删）两处复用，避免两份一样的对话框。
  Future<bool> _askDelete(
    BuildContext context,
    Conversation session,
  ) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('删除这个会话？'),
        content: Text(
          '「${session.title}」里的 ${session.messageCount} 条消息将不再出现在列表里。'
          '从现在起新产生的对话不会再把它当成上下文。',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: const Text('取消'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: const Text('删除'),
          ),
        ],
      ),
    );
    return confirmed == true;
  }

  Future<void> _confirmDelete(
    BuildContext context,
    ChatController controller,
    Conversation session,
  ) async {
    if (await _askDelete(context, session)) {
      await controller.deleteSession(session);
    }
  }

  // ── 对话 ────────────────────────────────────────────────────

  Widget _buildConversation(
    BuildContext context,
    ChatController controller,
    Conversation session,
  ) {
    final scheme = Theme.of(context).colorScheme;
    if (controller.loadingMessages && controller.messages.isEmpty) {
      return StateViews.loading(hint: '正在读取消息…');
    }
    if (controller.messagesError != null && controller.messages.isEmpty) {
      return StateViews.error(
        controller.messagesError!,
        onRetry: () async {
          await controller.openSession(session);
          setState(() {});
        },
      );
    }

    final messages = controller.messages;
    return Column(
      children: [
        Expanded(
          child: messages.isEmpty
              ? StateViews.empty(
                  icon: Icons.waving_hand_outlined,
                  title: '这个会话还是空的',
                  body: '接着上面那句话往下说就行。它记得你在别的会话里说过的事。',
                )
              : ListView.builder(
                  controller: _scroll,
                  padding: const EdgeInsets.fromLTRB(
                    AppTheme.gap,
                    AppTheme.gap,
                    AppTheme.gap,
                    AppTheme.gapSmall,
                  ),
                  itemCount: messages.length,
                  itemBuilder: (context, index) {
                    final message = messages[index];
                    final showDay = _shouldShowDay(
                      index > 0 ? messages[index - 1] : null,
                      message,
                    );
                    final bubble = MessageBubble(
                      message: message,
                      streaming: controller.isStreaming(message),
                      onLongPress: () => _showMessageActions(
                        context,
                        controller,
                        message,
                      ),
                    );
                    if (!showDay) {
                      return bubble;
                    }
                    // 跨天插一条日期分隔：长对话里用户靠它确认「这句是今天说的
                    // 还是上周说的」，比每条都挂时间戳干净。
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        _DayDivider(
                          label: Timestamps.dayHeader(message.createdAt),
                        ),
                        bubble,
                      ],
                    );
                  },
                ),
        ),
        if (controller.streamError != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(
              AppTheme.gap,
              0,
              AppTheme.gap,
              AppTheme.gapSmall,
            ),
            child: StateViews.inlineError(controller.streamError!),
          ),
        _buildComposer(context, controller, scheme),
      ],
    );
  }

  Widget _buildComposer(
    BuildContext context,
    ChatController controller,
    ColorScheme scheme,
  ) {
    final streaming = controller.streamingId != null;
    final hasImages = _pendingImages.isNotEmpty;
    return Container(
      decoration: BoxDecoration(
        color: scheme.surface,
        border: Border(top: BorderSide(color: scheme.outlineVariant)),
      ),
      padding: EdgeInsets.fromLTRB(
        AppTheme.gap,
        AppTheme.gapSmall,
        AppTheme.gap,
        AppTheme.gapSmall + MediaQuery.viewInsetsOf(context).bottom,
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (hasImages) _buildPendingStrip(context, scheme),
          Row(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Tooltip(
                message: '添加图片',
                child: IconButton(
                  onPressed: (streaming || _pickingImage)
                      ? null
                      : () => _pickImages(controller),
                  icon: _pickingImage
                      ? const SizedBox(
                          width: 20,
                          height: 20,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.add_photo_alternate_outlined),
                ),
              ),
              Expanded(
                child: TextField(
                  controller: _composer,
                  minLines: 1,
                  maxLines: 5,
                  textInputAction: TextInputAction.newline,
                  enabled: !streaming,
                  decoration: const InputDecoration(
                    hintText: '说点什么…',
                    isDense: true,
                  ),
                ),
              ),
              const SizedBox(width: AppTheme.gapSmall),
              if (streaming)
                // 生成中是方形停止键，不是发送键：同一个位置放两个不同动作，
                // 用户会误点。方形也是「停」的通用形状。
                //
                // 两个按钮都套 `Tooltip`：图标按钮没有文字，读屏软件与自动化
                // （CDP 走语义树时）只能靠 `aria-label` 认它。这条是截图脚本
                // 找不到「发送」键才补的——顺带也是无障碍的必需项。
                Tooltip(
                  message: '停止生成',
                  child: SizedBox(
                    width: 44,
                    height: 44,
                    child: FilledButton(
                      onPressed: controller.stop,
                      style: FilledButton.styleFrom(
                        padding: EdgeInsets.zero,
                        minimumSize: const Size(44, 44),
                      ),
                      child: const Icon(Icons.stop, size: 20),
                    ),
                  ),
                )
              else
                // 输入为空（也没有图片）时把发送键置灰：可点但不能发的按钮，
                // 用户点了没反应会以为卡住。用 `ValueListenableBuilder` 只听输入框，
                // 不为每次按键重建整页。
                ValueListenableBuilder<TextEditingValue>(
                  valueListenable: _composer,
                  builder: (context, value, _) {
                    final canSend = value.text.trim().isNotEmpty || hasImages;
                    return Tooltip(
                      message: '发送',
                      child: SizedBox(
                        width: 44,
                        height: 44,
                        child: FilledButton(
                          onPressed: canSend
                              ? () async {
                                  final text = _composer.text;
                                  final mediaIds = <int>[
                                    for (final p in _pendingImages)
                                      if (p.assetId != null) p.assetId!,
                                  ];
                                  // 还有图片没上传完就发，会丢掉它们——明确挡住。
                                  if (_pendingImages
                                      .any((p) => p.assetId == null)) {
                                    ScaffoldMessenger.of(context).showSnackBar(
                                      const SnackBar(
                                          content: Text('图片还在上传，稍等一下～')),
                                    );
                                    return;
                                  }
                                  _composer.clear();
                                  setState(_pendingImages.clear);
                                  await controller.send(text,
                                      mediaAssetIds: mediaIds);
                                }
                              : null,
                          style: FilledButton.styleFrom(
                            padding: EdgeInsets.zero,
                            minimumSize: const Size(44, 44),
                          ),
                          child: const Icon(Icons.arrow_upward, size: 20),
                        ),
                      ),
                    );
                  },
                ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildPendingStrip(BuildContext context, ColorScheme scheme) {
    return Padding(
      padding: const EdgeInsets.only(bottom: AppTheme.gapSmall),
      child: Wrap(
        spacing: AppTheme.gapSmall,
        runSpacing: AppTheme.gapSmall,
        children: [
          for (var i = 0; i < _pendingImages.length; i++)
            _PendingThumb(
              image: _pendingImages[i],
              onRemove: () => setState(() => _pendingImages.removeAt(i)),
            ),
        ],
      ),
    );
  }

  Future<void> _pickImages(ChatController controller) async {
    // 剩余可加张数：一张消息最多 9 张图（与后端契约一致）。
    const maxPerMessage = 9;
    final room = maxPerMessage - _pendingImages.length;
    if (room <= 0) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('一条消息最多 9 张图')),
      );
      return;
    }
    setState(() => _pickingImage = true);
    try {
      final result = await FilePicker.pickFiles(
        type: FileType.image,
        allowMultiple: true,
        withData: true,
      );
      if (result == null || result.files.isEmpty) {
        return;
      }
      final picked = result.files.take(room).toList(growable: false);
      if (!mounted) {
        return;
      }
      final added = <_PendingImage>[
        for (final f in picked) _PendingImage(fileName: f.name, bytes: f.bytes),
      ];
      setState(() => _pendingImages.addAll(added));
      // 逐张后台上传，边传边更新状态；不阻塞 UI。
      for (final item in added) {
        unawaited(_uploadPending(item));
      }
    } on ApiException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(e.toDisplayString())));
      }
    } finally {
      if (mounted) {
        setState(() => _pickingImage = false);
      }
    }
  }

  Future<void> _uploadPending(_PendingImage item) async {
    final bytes = item.bytes;
    if (bytes == null || bytes.isEmpty) {
      setState(() => item.error = '读取不到图片数据');
      return;
    }
    try {
      final asset = await widget.state.media.uploadImage(
        mime: mimeFromFileName(item.fileName),
        size: bytes.length,
        bytes: bytes,
        sha256: sha256Hex(bytes),
        fileName: item.fileName,
      );
      if (!mounted) {
        return;
      }
      setState(() => item.assetId = asset.id);
    } catch (e) {
      if (!mounted) {
        return;
      }
      final message = e is ApiException ? e.toDisplayString() : '上传失败';
      setState(() => item.error = message);
    }
  }

  void _showMessageActions(
    BuildContext context,
    ChatController controller,
    ChatMessage message,
  ) {
    final scheme = Theme.of(context).colorScheme;
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (sheetContext) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.copy_outlined),
              title: const Text('复制'),
              onTap: () {
                Clipboard.setData(ClipboardData(text: message.content));
                Navigator.of(sheetContext).pop();
              },
            ),
            if (!message.isUser)
              ListTile(
                leading: const Icon(Icons.refresh),
                title: const Text('重新生成'),
                subtitle: const Text('当前这条保留，新的接在后面'),
                enabled: message.status.isTerminal,
                onTap: message.status.isTerminal
                    ? () {
                        Navigator.of(sheetContext).pop();
                        controller.regenerateLast();
                      }
                    : null,
              ),
            // 「记住这条回答的结论」需要后端把一句话写成记忆的接口，
            // 目前只有「自动抽取」。**不做点了报错的假入口**：置灰并说明原因。
            ListTile(
              leading: Icon(
                Icons.push_pin_outlined,
                color: scheme.onSurfaceVariant.withValues(alpha: 0.5),
              ),
              title: const Text('记住这条回答的结论'),
              subtitle: const Text('即将开放：现在只有对话结束后自动沉淀'),
              enabled: false,
            ),
            ListTile(
              leading: const Icon(Icons.delete_outline),
              title: const Text('删除这条消息'),
              enabled: message.status.isTerminal && !message.isOptimistic,
              onTap: () {
                Navigator.of(sheetContext).pop();
                controller.deleteMessage(message);
              },
            ),
            const SizedBox(height: AppTheme.gapSmall),
          ],
        ),
      ),
    );
  }

  void _showAgentSwitcher(BuildContext context) {
    final state = widget.state;
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (sheetContext) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(
                AppTheme.gap,
                0,
                AppTheme.gap,
                AppTheme.gapSmall,
              ),
              child: Text(
                '你的 Agent',
                style: TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w600,
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ),
            for (final agent in state.agentChoices)
              ListTile(
                leading: CircleAvatar(
                  radius: 16,
                  backgroundColor:
                      Theme.of(context).colorScheme.primaryContainer,
                  foregroundColor:
                      Theme.of(context).colorScheme.onPrimaryContainer,
                  child: Text(
                    agent.name.characters.first.toUpperCase(),
                    style: const TextStyle(fontSize: 13),
                  ),
                ),
                title: Text(agent.name),
                subtitle: Text(
                  agent.isDefault ? '默认 Agent' : (agent.subtitle ?? ''),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                trailing: state.currentAgent?.id == agent.id
                    ? const Icon(Icons.check, size: 18)
                    : null,
                onTap: () {
                  state.selectAgent(agent);
                  Navigator.of(sheetContext).pop();
                },
              ),
            const SizedBox(height: AppTheme.gapSmall),
          ],
        ),
      ),
    );
  }
}

class _SessionTile extends StatelessWidget {
  const _SessionTile({
    required this.session,
    required this.onTap,
    required this.onArchive,
    required this.onRename,
    required this.onDelete,
  });

  final Conversation session;
  final VoidCallback onTap;
  final VoidCallback onArchive;
  final VoidCallback onRename;
  final VoidCallback onDelete;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return InkWell(
      onTap: onTap,
      onLongPress: () => _showMenu(context),
      child: Padding(
        padding: const EdgeInsets.symmetric(
          horizontal: AppTheme.gap,
          vertical: 12,
        ),
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          session.title,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w500,
                          ),
                        ),
                      ),
                      Text(
                        Timestamps.relative(
                          session.lastMessageAt ?? session.createdAt,
                        ),
                        style: TextStyle(
                          fontSize: 11,
                          color: scheme.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 3),
                  Text(
                    session.secondaryText,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      fontSize: 12.5,
                      color: scheme.onSurfaceVariant,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  void _showMenu(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (sheetContext) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.drive_file_rename_outline),
              title: const Text('重命名'),
              onTap: () {
                Navigator.of(sheetContext).pop();
                onRename();
              },
            ),
            // 左滑归档是主路径（原型里的信息架构），长按菜单是兜底，
            // 让不知道有这个手势的人也能找到。
            ListTile(
              leading: const Icon(Icons.archive_outlined),
              title: const Text('归档'),
              subtitle: const Text('从列表里收起来，不移除内容'),
              onTap: () {
                Navigator.of(sheetContext).pop();
                onArchive();
              },
            ),
            ListTile(
              leading: const Icon(Icons.delete_outline),
              title: const Text('删除'),
              onTap: () {
                Navigator.of(sheetContext).pop();
                onDelete();
              },
            ),
            const SizedBox(height: AppTheme.gapSmall),
          ],
        ),
      ),
    );
  }
}

/// 一条待发送的图片（本地预览 + 上传进度/结果）。
class _PendingImage {
  _PendingImage({required this.fileName, this.bytes});

  final String fileName;
  final Uint8List? bytes;

  /// 上传成功后的媒体资产 id；为空表示还没传完或失败。
  int? assetId;

  /// 上传失败的原因；非空时卡片标红。
  String? error;

  bool get ready => assetId != null;
}

class _PendingThumb extends StatelessWidget {
  const _PendingThumb({required this.image, required this.onRemove});

  final _PendingImage image;
  final VoidCallback onRemove;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final failed = image.error != null;
    return SizedBox(
      width: 64,
      height: 64,
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(8),
            child: Container(
              width: 64,
              height: 64,
              color: scheme.surfaceContainerHighest,
              child: image.bytes != null
                  ? Image.memory(image.bytes!, fit: BoxFit.cover)
                  : Icon(Icons.broken_image_outlined,
                      color: scheme.onSurfaceVariant),
            ),
          ),
          if (!image.ready && !failed)
            Positioned.fill(
              child: ClipRRect(
                borderRadius: BorderRadius.circular(8),
                child: Container(
                  color: Colors.black.withValues(alpha: 0.35),
                  child: const Center(
                    child: SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(
                        strokeWidth: 2,
                        color: Colors.white,
                      ),
                    ),
                  ),
                ),
              ),
            ),
          if (failed)
            Positioned.fill(
              child: ClipRRect(
                borderRadius: BorderRadius.circular(8),
                child: Container(
                  color: scheme.errorContainer.withValues(alpha: 0.75),
                  child: Tooltip(
                    message: image.error!,
                    child: Center(
                      child: Icon(Icons.error_outline,
                          size: 20, color: scheme.onErrorContainer),
                    ),
                  ),
                ),
              ),
            ),
          Positioned(
            top: -6,
            right: -6,
            child: GestureDetector(
              onTap: onRemove,
              child: Container(
                width: 20,
                height: 20,
                decoration: BoxDecoration(
                  color: scheme.surface,
                  shape: BoxShape.circle,
                  border: Border.all(color: scheme.outlineVariant),
                ),
                child: Icon(Icons.close, size: 14, color: scheme.onSurface),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// 消息流里的日期分隔。居中的小字，两侧不需要横线——横线会把它读成
/// 「另一个气泡」，而它只是时间路标。
class _DayDivider extends StatelessWidget {
  const _DayDivider({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    if (label.isEmpty) {
      return const SizedBox.shrink();
    }
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.only(top: AppTheme.gapSmall, bottom: AppTheme.gap),
      child: Center(
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 3),
          decoration: BoxDecoration(
            color: scheme.surfaceContainerHighest.withValues(alpha: 0.6),
            borderRadius: BorderRadius.circular(AppTheme.radius),
          ),
          child: Text(
            label,
            style: TextStyle(
              fontSize: 11,
              fontWeight: FontWeight.w500,
              color: scheme.onSurfaceVariant,
            ),
          ),
        ),
      ),
    );
  }
}

/// 左滑/右滑时露出的动作提示条（归档 / 删除）。
class _SwipeHint extends StatelessWidget {
  const _SwipeHint({
    required this.alignment,
    required this.icon,
    required this.label,
    required this.background,
    required this.foreground,
  });

  final Alignment alignment;
  final IconData icon;
  final String label;
  final Color background;
  final Color foreground;

  @override
  Widget build(BuildContext context) {
    return Container(
      color: background,
      alignment: alignment,
      padding: const EdgeInsets.symmetric(horizontal: AppTheme.gap),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, color: foreground, size: 20),
          const SizedBox(width: 6),
          Text(
            label,
            style: TextStyle(
              color: foreground,
              fontSize: 13,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }
}
