import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// 凭据存储。
///
/// **令牌必须进安全存储**：Android 走 EncryptedSharedPreferences（Keystore 派生密钥），
/// iOS 走 Keychain。shared_preferences 是明文 XML / plist，root 或越狱设备可直读。
///
/// 这里只存三类：user access token、user refresh token、当前设备指纹。
/// 用户邮箱之类用 shared_preferences（非敏感，且启动时要读，Keychain 有额外延迟）。
class TokenStore {
  TokenStore({FlutterSecureStorage? storage})
      : _storage = storage ??
            const FlutterSecureStorage(
              aOptions: AndroidOptions(encryptedSharedPreferences: true),
              iOptions: IOSOptions(
                accessibility: KeychainAccessibility.first_unlock,
              ),
            );

  final FlutterSecureStorage _storage;

  static const String _kAccess = 'diewei.user.access_token';
  static const String _kRefresh = 'diewei.user.refresh_token';
  static const String _kDeviceId = 'diewei.user.device_id';

  /// 内存缓存：每个请求都要读 Authorization 头，逐次走 Keychain 会明显掉帧。
  /// 缓存的生命周期与进程相同，退出即失效——不做持久化缓存（那等于把
  /// 明文 token 又抄了一份到内存外）。
  String? _accessCache;
  String? _refreshCache;

  Future<String?> readAccessToken() async {
    if (_accessCache != null) {
      return _accessCache;
    }
    _accessCache = await _storage.read(key: _kAccess);
    return _accessCache;
  }

  Future<String?> readRefreshToken() async {
    if (_refreshCache != null) {
      return _refreshCache;
    }
    _refreshCache = await _storage.read(key: _kRefresh);
    return _refreshCache;
  }

  /// 设备指纹：首次生成后长期复用。服务端用它做会话归属与「吊销该设备全会话」。
  ///
  /// 生成方式**不是** DeviceInfo（那要加原生插件），而是「首次时间戳 + 随机串」：
  /// 服务端只要求它在同用户下唯一且稳定，不要求它真能标识硬件。
  /// 换机/重装即换指纹，属预期行为。
  Future<String> deviceId() async {
    final existing = await _storage.read(key: _kDeviceId);
    if (existing != null && existing.length >= 8) {
      return existing;
    }
    final raw =
        '${DateTime.now().microsecondsSinceEpoch}-${DateTime.now().hashCode}';
    final id = base64Url.encode(utf8.encode(raw)).replaceAll('=', '');
    await _storage.write(key: _kDeviceId, value: id);
    return id;
  }

  Future<void> save({required String access, required String refresh}) async {
    _accessCache = access;
    _refreshCache = refresh;
    await _storage.write(key: _kAccess, value: access);
    await _storage.write(key: _kRefresh, value: refresh);
  }

  /// 只更新 access（刷新后旧 refresh 可能已轮换，一并写）。
  Future<void> saveRotated({
    required String access,
    required String refresh,
  }) =>
      save(access: access, refresh: refresh);

  /// 清空。**不清 deviceId**——设备身份与登录态无关，
  /// 清了会让「该设备上的其他会话」在服务端失去归属，反而更难排查。
  Future<void> clear() async {
    _accessCache = null;
    _refreshCache = null;
    await _storage.delete(key: _kAccess);
    await _storage.delete(key: _kRefresh);
  }
}
