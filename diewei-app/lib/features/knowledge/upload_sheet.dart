import 'dart:async';

import 'package:file_picker/file_picker.dart';
import 'package:material_ui/material_ui.dart';

import '../../app/app_state.dart';
import '../../core/error/api_exception.dart';
import '../../core/format/formatters.dart';
import '../../core/theme/app_theme.dart';
import '../../core/util/file_utils.dart';
import '../../core/widgets/state_views.dart';
import '../../domain/models/knowledge.dart';

/// 知识库文件上传（原型 P-62）。
///
/// 走「预签名直传」三步：要票据 → PUT 字节到对象存储 → 回后端 complete。
/// 每一步都可能在某个文件上失败，所以这里是**逐文件**的方向：
/// 一个文件失败不该拖垮同批其它文件，失败的那一个允许单独重试。
///
/// 上传成功的文件会立刻出现在列表里（状态 PENDING / PARSING），
/// **不等解析完成**——用户扔完文件就能走，解析交给后台与轮询。
class KnowledgeUploadSheet extends StatefulWidget {
  const KnowledgeUploadSheet({
    super.key,
    required this.state,
    required this.space,
    required this.onUploaded,
  });

  final AppState state;
  final KnowledgeSpace space;

  /// 每成功一份就回调一次，让父页面刷新列表（不必等全部完成）。
  final VoidCallback onUploaded;

  @override
  State<KnowledgeUploadSheet> createState() => _KnowledgeUploadSheetState();
}

/// 单个文件上传的进度状态。
enum _UploadPhase { waiting, hashing, uploading, completing, done, failed }

class _UploadItem {
  _UploadItem({
    required this.fileName,
    required this.size,
    required this.bytes,
    required this.mime,
  });

  final String fileName;
  final int size;
  final List<int> bytes;
  final String mime;

  _UploadPhase phase = _UploadPhase.waiting;
  double progress = 0;
  String? error;
}

class _KnowledgeUploadSheetState extends State<KnowledgeUploadSheet> {
  /// 单文件上限：50 MB。与后端 `multipart` 上限一致，前端先挡一次，
  /// 免得用户白等一次上传才被后端拒。
  static const int _maxBytes = 50 * 1024 * 1024;

  /// 单批最多同时选的份数。语义上不限制份数，但一次选几十份会让进度条变噪音。
  static const int _maxFiles = 10;

  final List<_UploadItem> _items = [];
  bool _busy = false;
  String? _batchError;

  bool get _hasFiles => _items.isNotEmpty;

  Future<void> _pick() async {
    setState(() => _batchError = null);
    FilePickerResult? result;
    try {
      result = await FilePicker.pickFiles(
        allowMultiple: true,
        withData: true, // 拿字节在本地算 sha256、直传；不依赖服务器本地路径
      );
    } on Exception catch (e) {
      if (mounted) {
        setState(() => _batchError = '打开文件选择器失败：$e');
      }
      return;
    }
    if (result == null || result.files.isEmpty) {
      return;
    }
    final incoming = <_UploadItem>[];
    final rejected = <String>[];
    final remaining = _maxFiles - _items.length;
    for (final file in result.files) {
      if (incoming.length >= remaining) {
        rejected.add('${file.name}（本次已达 $_maxFiles 份上限）');
        continue;
      }
      final bytes = file.bytes;
      if (bytes == null) {
        // withData 一般都能拿到字节；拿不到（超大文件）说明是平台限制。
        rejected.add('${file.name}（文件过大，无法读取）');
        continue;
      }
      if (bytes.length > _maxBytes) {
        rejected.add('${file.name}（超过 ${Numbers.bytes(_maxBytes)}）');
        continue;
      }
      incoming.add(
        _UploadItem(
          fileName: file.name,
          size: bytes.length,
          bytes: bytes,
          mime: mimeFromFileName(file.name),
        ),
      );
    }
    setState(() {
      _items.addAll(incoming);
      if (rejected.isNotEmpty) {
        _batchError = '以下文件未加入：${rejected.join('；')}';
      }
    });
    if (incoming.isNotEmpty) {
      unawaited(_uploadAll());
    }
  }

  Future<void> _uploadAll() async {
    if (_busy) {
      return;
    }
    setState(() => _busy = true);
    for (final item in _items) {
      if (item.phase == _UploadPhase.done || item.phase == _UploadPhase.failed) {
        continue;
      }
      await _uploadOne(item);
    }
    if (mounted) {
      setState(() => _busy = false);
    }
  }

  Future<void> _uploadOne(_UploadItem item) async {
    try {
      // 1) 本地算摘要。
      _set(item, phase: _UploadPhase.hashing, progress: 0.1);
      final digest = sha256Hex(item.bytes);

      // 2) 要票据。
      _set(item, phase: _UploadPhase.uploading, progress: 0.2);
      final ticket = await widget.state.knowledge.presign(
        spaceId: widget.space.id,
        fileName: item.fileName,
        size: item.size,
        mime: item.mime,
        sha256: digest,
      );

      // 3) 直传字节。
      _set(item, phase: _UploadPhase.uploading, progress: 0.6);
      final etag = await widget.state.knowledge.uploadBytes(ticket, item.bytes);

      // 4) 回后端确认，触发解析。
      _set(item, phase: _UploadPhase.completing, progress: 0.9);
      await widget.state.knowledge.complete(ticket.documentId, etag, digest);

      _set(item, phase: _UploadPhase.done, progress: 1.0);
      widget.onUploaded();
    } on ApiException catch (e) {
      _fail(item, _messageFor(e));
    } catch (e) {
      _fail(item, '上传失败：$e');
    }
  }

  String _messageFor(ApiException e) {
    // 常见可解释错误给一句人话；其余展示后端 message。
    switch (e.code) {
      case '1802':
        return '这个空间放满了，先去删几份旧文件。';
      case '1803':
        return '服务器存储出问题了，稍后再试。';
      case '1509':
        return '环境没有向量模型，上传后暂时无法检索（文件本身会保留）。';
    }
    return e.toDisplayString();
  }

  void _set(_UploadItem item, {required _UploadPhase phase, required double progress}) {
    if (!mounted) {
      return;
    }
    setState(() {
      item.phase = phase;
      item.progress = progress;
    });
  }

  void _fail(_UploadItem item, String message) {
    if (!mounted) {
      return;
    }
    setState(() {
      item.phase = _UploadPhase.failed;
      item.error = message;
    });
  }

  Future<void> _retry(_UploadItem item) async {
    setState(() {
      item.phase = _UploadPhase.waiting;
      item.progress = 0;
      item.error = null;
    });
    if (!_busy) {
      await _uploadAll();
    }
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(
            AppTheme.gap,
            0,
            AppTheme.gap,
            AppTheme.gap,
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const Expanded(
                    child: Text(
                      '上传文件',
                      style: TextStyle(
                        fontSize: 17,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                  IconButton(
                    onPressed: _busy ? null : () => Navigator.of(context).pop(),
                    icon: const Icon(Icons.close),
                    tooltip: '关闭',
                  ),
                ],
              ),
              Text(
                'PDF、Word、纯文本、表格都可以，单份不超过 ${Numbers.bytes(_maxBytes)}。'
                '上传后会自动解析、切块，再等向量模型建索引。',
                style: TextStyle(
                  fontSize: 12,
                  height: 1.55,
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: AppTheme.gap),
              if (!_hasFiles)
                OutlinedButton.icon(
                  onPressed: _busy ? null : _pick,
                  icon: const Icon(Icons.upload_file_outlined),
                  label: const Text('选择文件'),
                )
              else
                Flexible(
                  child: SingleChildScrollView(
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        for (final item in _items)
                          _UploadRow(
                            item: item,
                            onRetry: item.phase == _UploadPhase.failed && !_busy
                                ? () => _retry(item)
                                : null,
                          ),
                      ],
                    ),
                  ),
                ),
              if (_batchError != null) ...[
                const SizedBox(height: AppTheme.gapSmall),
                StateViews.inlineError(_batchError!),
              ],
              const SizedBox(height: AppTheme.gap),
              Row(
                children: [
                  if (_hasFiles)
                    Expanded(
                      child: OutlinedButton(
                        onPressed: _busy ? null : _pick,
                        child: const Text('再选一些'),
                      ),
                    ),
                  if (_hasFiles) const SizedBox(width: AppTheme.gapSmall),
                  Expanded(
                    child: FilledButton(
                      onPressed: _busy
                          ? null
                          : () => Navigator.of(context).pop(true),
                      child: Text(_busy ? '上传中…' : '完成'),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _UploadRow extends StatelessWidget {
  const _UploadRow({required this.item, this.onRetry});

  final _UploadItem item;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final failed = item.phase == _UploadPhase.failed;
    final done = item.phase == _UploadPhase.done;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                done
                    ? Icons.check_circle
                    : failed
                        ? Icons.error_outline
                        : Icons.insert_drive_file_outlined,
                size: 18,
                color: done
                    ? scheme.primary
                    : failed
                        ? scheme.error
                        : scheme.onSurfaceVariant,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  item.fileName,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 13.5),
                ),
              ),
              const SizedBox(width: 8),
              Text(
                Numbers.bytes(item.size),
                style: TextStyle(fontSize: 11, color: scheme.onSurfaceVariant),
              ),
              if (onRetry != null)
                IconButton(
                  onPressed: onRetry,
                  icon: const Icon(Icons.refresh, size: 18),
                  tooltip: '重试',
                  visualDensity: VisualDensity.compact,
                ),
            ],
          ),
          if (!done) ...[
            const SizedBox(height: 6),
            ClipRRect(
              borderRadius: BorderRadius.circular(3),
              child: LinearProgressIndicator(
                value: failed ? null : item.progress,
                minHeight: 4,
                backgroundColor: scheme.surfaceContainerHighest,
                color: failed ? scheme.error : null,
              ),
            ),
          ],
          if (failed && item.error != null) ...[
            const SizedBox(height: 4),
            Text(
              item.error!,
              style: TextStyle(fontSize: 11.5, color: scheme.error, height: 1.4),
            ),
          ],
        ],
      ),
    );
  }
}
