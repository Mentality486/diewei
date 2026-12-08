/// 文件相关的小工具：SHA-256、人类可读的类型判断、大小格式。
///
/// 为什么 SHA-256 要用 [crypto] 自己算而不是交给后端：知识库与媒体的上传接口
/// 都把 `sha256` 当**必填**字段（后端用它做秒传判定与完整性校验），
/// 而在浏览器/端上先算一遍是最省事的——传一个大文件再让后端说「摘要不对」，
/// 用户已经等过一次上传了。
library;

import 'dart:typed_data';

import 'package:crypto/crypto.dart';

/// 计算字节的 SHA-256，返回 64 位小写十六进制字符串。
String sha256Hex(List<int> bytes) => sha256.convert(bytes).toString();

/// 把一段十六进制串格式化成 `aa:bb:..` 的指纹样式（仅用于展示）。
String fingerprint(String hex, {int groups = 4}) {
  final clean = hex.replaceAll(RegExp('[^0-9a-fA-F]'), '').toLowerCase();
  final buffer = StringBuffer();
  for (var i = 0; i < clean.length && i < groups * 2; i += 2) {
    if (buffer.isNotEmpty) {
      buffer.write(':');
    }
    buffer.write(clean.substring(i, i + 2));
  }
  return buffer.toString();
}

/// 从文件名推 MIME。只覆盖知识库/文档常见的类型，认不出回落到
/// `application/octet-stream`——**不猜一个看起来像的**，猜错比不知道糟。
String mimeFromFileName(String name) {
  final dot = name.lastIndexOf('.');
  if (dot < 0 || dot == name.length - 1) {
    return 'application/octet-stream';
  }
  switch (name.substring(dot + 1).toLowerCase()) {
    case 'pdf':
      return 'application/pdf';
    case 'txt':
    case 'md':
    case 'markdown':
      return 'text/plain';
    case 'doc':
      return 'application/msword';
    case 'docx':
      return 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
    case 'xls':
      return 'application/vnd.ms-excel';
    case 'xlsx':
      return 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
    case 'ppt':
      return 'application/vnd.ms-powerpoint';
    case 'pptx':
      return 'application/vnd.openxmlformats-officedocument.presentationml.presentation';
    case 'csv':
      return 'text/csv';
    case 'json':
      return 'application/json';
    case 'png':
      return 'image/png';
    case 'jpg':
    case 'jpeg':
      return 'image/jpeg';
    case 'webp':
      return 'image/webp';
    case 'gif':
      return 'image/gif';
    case 'html':
    case 'htm':
      return 'text/html';
    default:
      return 'application/octet-stream';
  }
}

/// 给字节加一个轻量的类型别名，方便阅读（不改变运行时类型）。
typedef Bytes = Uint8List;
