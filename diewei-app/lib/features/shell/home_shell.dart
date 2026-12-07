import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/theme/app_theme.dart';
import '../account/account_tab.dart';
import '../chat/chat_tab.dart';
import '../growth/growth_tab.dart';
import '../knowledge/knowledge_tab.dart';
import '../memory/memory_tab.dart';

/// 主框架：五个页签。
///
/// **为什么是五个而不是需求文档里的四个**：知识库是用户主动投喂的高频动作，
/// 埋在「我的」下面会被忘掉；而它恰好是「Agent 会成长」这件事最直接的证据
/// （我给它喂了什么，它现在知道什么）。原型阶段已与用户确认（D1）。
///
/// 用 `IndexedStack` 而不是每次重建页面：切页签时保留滚动位置与输入框里的
/// 半句话——用户切去「记忆」看一眼再回来，草稿没了是最容易被骂的细节。
class HomeShell extends StatefulWidget {
  const HomeShell({super.key, required this.state});

  final AppState state;

  @override
  State<HomeShell> createState() => _HomeShellState();
}

class _HomeShellState extends State<HomeShell> {
  int _index = 0;

  @override
  Widget build(BuildContext context) {
    final agent = widget.state.currentAgent;

    return AnimatedBuilder(
      animation: widget.state,
      builder: (context, _) {
        return Scaffold(
          body: SafeArea(
            bottom: false,
            child: IndexedStack(
              index: _index,
              children: [
                ChatTab(state: widget.state),
                MemoryTab(state: widget.state),
                GrowthTab(state: widget.state),
                KnowledgeTab(state: widget.state),
                AccountTab(state: widget.state),
              ],
            ),
          ),
          bottomNavigationBar: NavigationBar(
            selectedIndex: _index,
            onDestinationSelected: (next) => setState(() => _index = next),
            destinations: const [
              NavigationDestination(
                icon: Icon(Icons.forum_outlined),
                selectedIcon: Icon(Icons.forum),
                label: '对话',
              ),
              NavigationDestination(
                icon: Icon(Icons.psychology_outlined),
                selectedIcon: Icon(Icons.psychology),
                label: '记忆',
              ),
              NavigationDestination(
                icon: Icon(Icons.eco_outlined),
                selectedIcon: Icon(Icons.eco),
                label: '成长',
              ),
              NavigationDestination(
                icon: Icon(Icons.folder_open_outlined),
                selectedIcon: Icon(Icons.folder),
                label: '知识',
              ),
              NavigationDestination(
                icon: Icon(Icons.person_outline),
                selectedIcon: Icon(Icons.person),
                label: '我的',
              ),
            ],
          ),
          // 没有任何 Agent 时，四个数据页签都是空的。与其让每个页签各自解释
          // 「你还没有 Agent」，不如在顶层挡一次，直接引导去创建。
          floatingActionButton: agent == null && _index != 4
              ? FloatingActionButton.extended(
                  onPressed: () => _showCreateAgentHint(context),
                  icon: const Icon(Icons.add),
                  label: const Text('创建 Agent'),
                )
              : null,
        );
      },
    );
  }

  void _showCreateAgentHint(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (sheetContext) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(
            AppTheme.gap,
            0,
            AppTheme.gap,
            AppTheme.gapLarge,
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                '还没有 Agent',
                style: TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 8),
              Text(
                'Agent 是这个产品的核心：它有自己的身份、人格、记忆和知识库。'
                '创建之后，对话、记忆、成长、知识四个页签才会开始有内容。',
                style: TextStyle(
                  fontSize: 13,
                  height: 1.7,
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: AppTheme.gap),
              // 创建流程（P-20 / P-21）在下一个迭代接入。这里**不放假表单**：
              // 提交按钮点了没反应比没有按钮更糟。
              Text(
                '创建向导将在下一次更新开放。',
                style: TextStyle(
                  fontSize: 13,
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: AppTheme.gap),
              SizedBox(
                width: double.infinity,
                child: OutlinedButton(
                  onPressed: () => Navigator.of(sheetContext).pop(),
                  child: const Text('知道了'),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
