import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/theme/app_theme.dart';

/// 注册页。
///
/// 契约要点（`POST /auth/register`，API_SPEC.md:145）：
///   * 成功返回 201 且**不签发 token** —— 注册完要回到登录；
///   * 密码 ≥10 位且含字母与数字（不是 12，那是管理员的口径）；
///   * 已在流程内建好 tenant/profile/setting/初始额度，前端不需要补步骤。
class RegisterPage extends StatefulWidget {
  const RegisterPage({super.key, required this.state});

  final AppState state;

  @override
  State<RegisterPage> createState() => _RegisterPageState();
}

class _RegisterPageState extends State<RegisterPage> {
  final _formKey = GlobalKey<FormState>();
  final _email = TextEditingController();
  final _displayName = TextEditingController();
  final _password = TextEditingController();
  final _confirm = TextEditingController();

  bool _submitting = false;
  bool _obscure = true;
  String? _error;

  @override
  void dispose() {
    _email.dispose();
    _displayName.dispose();
    _password.dispose();
    _confirm.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    if (_submitting) {
      return;
    }
    final form = _formKey.currentState;
    if (form == null || !form.validate()) {
      return;
    }

    setState(() {
      _submitting = true;
      _error = null;
    });

    try {
      await widget.state.authRepository.register(
        email: _email.text,
        password: _password.text,
        displayName: _displayName.text,
      );
      if (!mounted) {
        return;
      }
      // 不自动登录：契约不签发 token，且用户需要先去邮箱完成验证
      await showDialog<void>(
        context: context,
        builder: (dialogContext) => AlertDialog(
          title: const Text('注册成功'),
          content: const Text('我们已向你的邮箱发送验证邮件，完成验证后即可登录。'),
          actions: [
            TextButton(
              onPressed: () => Navigator.of(dialogContext).pop(),
              child: const Text('好'),
            ),
          ],
        ),
      );
      if (!mounted) {
        return;
      }
      Navigator.of(context).pop();
    } on ApiException catch (e) {
      if (!mounted) {
        return;
      }
      setState(() => _error = _describe(e));
    } finally {
      if (mounted) {
        setState(() => _submitting = false);
      }
    }
  }

  /// 注册特有的错误码。与登录不同：注册会暴露「邮箱已存在」（1101），
  /// 这是产品上接受的取舍——不告知的话用户无法判断该登录还是重试。
  String _describe(ApiException e) {
    switch (e.code) {
      case '1101':
        return '该邮箱已注册，请直接登录';
      case '1102':
        return '密码强度不足：至少 10 位，且同时包含字母与数字';
      default:
        return e.toDisplayString();
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('创建账号')),
      body: SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(AppTheme.gapLarge),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 420),
            child: Form(
              key: _formKey,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (_error != null) ...[
                    Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 14,
                        vertical: 12,
                      ),
                      decoration: BoxDecoration(
                        color: Theme.of(context)
                            .colorScheme
                            .errorContainer
                            .withValues(alpha: 0.5),
                        borderRadius:
                            BorderRadius.circular(AppTheme.radius),
                      ),
                      child: Text(
                        _error!,
                        style: const TextStyle(fontSize: 13, height: 1.4),
                      ),
                    ),
                    const SizedBox(height: AppTheme.gap),
                  ],

                  TextFormField(
                    controller: _email,
                    keyboardType: TextInputType.emailAddress,
                    autocorrect: false,
                    textInputAction: TextInputAction.next,
                    decoration: const InputDecoration(labelText: '邮箱'),
                    validator: (v) {
                      final value = (v ?? '').trim();
                      if (value.isEmpty) {
                        return '请输入邮箱';
                      }
                      if (!value.contains('@') || !value.contains('.')) {
                        return '邮箱格式不正确';
                      }
                      return null;
                    },
                  ),
                  const SizedBox(height: AppTheme.gap),

                  TextFormField(
                    controller: _displayName,
                    textInputAction: TextInputAction.next,
                    maxLength: 32,
                    decoration: const InputDecoration(
                      labelText: '昵称',
                      helperText: '最长 32 个字符，可随时修改',
                    ),
                    validator: (v) {
                      final value = (v ?? '').trim();
                      if (value.isEmpty) {
                        return '请输入昵称';
                      }
                      if (value.length > 32) {
                        return '昵称最长 32 个字符';
                      }
                      return null;
                    },
                  ),
                  const SizedBox(height: AppTheme.gap),

                  TextFormField(
                    controller: _password,
                    obscureText: _obscure,
                    textInputAction: TextInputAction.next,
                    decoration: InputDecoration(
                      labelText: '密码',
                      helperText: '至少 10 位，需同时包含字母与数字',
                      suffixIcon: IconButton(
                        tooltip: _obscure ? '显示密码' : '隐藏密码',
                        icon: Icon(
                          _obscure
                              ? Icons.visibility_outlined
                              : Icons.visibility_off_outlined,
                        ),
                        onPressed: () => setState(() => _obscure = !_obscure),
                      ),
                    ),
                    validator: (v) {
                      final value = v ?? '';
                      if (value.length < 10) {
                        return '密码至少 10 位';
                      }
                      final hasLetter = RegExp('[A-Za-z]').hasMatch(value);
                      final hasDigit = RegExp('[0-9]').hasMatch(value);
                      if (!hasLetter || !hasDigit) {
                        return '密码需同时包含字母与数字';
                      }
                      return null;
                    },
                  ),
                  const SizedBox(height: AppTheme.gap),

                  TextFormField(
                    controller: _confirm,
                    obscureText: _obscure,
                    textInputAction: TextInputAction.done,
                    onFieldSubmitted: (_) => _submit(),
                    decoration: const InputDecoration(labelText: '确认密码'),
                    validator: (v) =>
                        v == _password.text ? null : '两次输入的密码不一致',
                  ),

                  const SizedBox(height: AppTheme.gapLarge),

                  FilledButton(
                    onPressed: _submitting ? null : _submit,
                    child: _submitting
                        ? const SizedBox(
                            width: 20,
                            height: 20,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          )
                        : const Text('注册'),
                  ),
                  const SizedBox(height: 32),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
