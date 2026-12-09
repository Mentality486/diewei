import 'dart:math' as math;

/// 时间与数字的展示格式。
///
/// **不引 intl**：`intl` 的 `DateFormat` 需要初始化 locale 数据，Web 端还会多打一个
/// 包；而本项目所有时间文案都是中文固定格式（「3 分钟前」「昨天 14:20」），
/// 自己写比配 locale 短。
///
/// 后端时间一律是 UTC（`timestamptz` + Jackson 默认 ISO-8601 带 `Z`），
/// 所有方法内部先 `toLocal()` 再格式化，调用方不需要关心时区。
class Timestamps {
  const Timestamps._();

  /// 「刚刚 / 3 分钟前 / 2 小时前 / 昨天 / 3 天前 / 2026-11-20」。
  ///
  /// 超过 7 天给绝对日期而不是「2 个月前」：用户对「多久以前」的感知在两周后就失准，
  /// 而找一条旧对话时「几月几号」更有用。
  static String relative(DateTime? time, {DateTime? now}) {
    if (time == null) {
      return '';
    }
    final local = time.toLocal();
    final base = (now ?? DateTime.now()).toLocal();
    final diff = base.difference(local);
    if (diff.inSeconds < 60) {
      return '刚刚';
    }
    if (diff.inMinutes < 60) {
      return '${diff.inMinutes} 分钟前';
    }
    if (diff.inHours < 24 && base.day == local.day) {
      return '${diff.inHours} 小时前';
    }
    final days = _dayDiff(base, local);
    if (days == 1) {
      return '昨天 ${_hhmm(local)}';
    }
    if (days < 7) {
      return '$days 天前';
    }
    return '${local.year}-${_pad(local.month)}-${_pad(local.day)}';
  }

  /// 「14:20」。今天的消息只显示时分。
  static String clock(DateTime? time) {
    if (time == null) {
      return '';
    }
    return _hhmm(time.toLocal());
  }

  /// 「11 月 20 日 14:20」。跨天消息的完整时间。
  static String dateTime(DateTime? time) {
    if (time == null) {
      return '';
    }
    final local = time.toLocal();
    return '${local.month} 月 ${local.day} 日 ${_hhmm(local)}';
  }

  /// 会话列表的分段：今天 / 昨天 / 本周 / 更早。
  static String section(DateTime? time, {DateTime? now}) {
    if (time == null) {
      return '更早';
    }
    final local = time.toLocal();
    final base = (now ?? DateTime.now()).toLocal();
    final days = _dayDiff(base, local);
    if (days <= 0) {
      return '今天';
    }
    if (days == 1) {
      return '昨天';
    }
    if (days < 7) {
      return '本周';
    }
    return '更早';
  }

  /// 对话里跨天时的日期分隔标题：今天 / 昨天 / 「11 月 20 日」/ 「2025 年 12 月 1 日」。
  ///
  /// 与 `section`（列表分段）分开：分段只到「本週/更早」这种粗粒度，
  /// 而消息流里用户想确认的是具体哪一天，所以这里给到「几月几号」。
  static String dayHeader(DateTime? time, {DateTime? now}) {
    if (time == null) {
      return '';
    }
    final local = time.toLocal();
    final base = (now ?? DateTime.now()).toLocal();
    final days = _dayDiff(base, local);
    if (days <= 0) {
      return '今天';
    }
    if (days == 1) {
      return '昨天';
    }
    if (local.year == base.year) {
      return '${local.month} 月 ${local.day} 日';
    }
    return '${local.year} 年 ${local.month} 月 ${local.day} 日';
  }

  /// 「剩余 12 天」这类倒计时。返回 null 表示没有截止时间。
  static String? countdown(DateTime? deadline, {DateTime? now}) {
    if (deadline == null) {
      return null;
    }
    final diff = deadline.toLocal().difference((now ?? DateTime.now()).toLocal());
    if (diff.isNegative) {
      return '已过期';
    }
    if (diff.inDays >= 1) {
      return '剩余 ${diff.inDays} 天';
    }
    if (diff.inHours >= 1) {
      return '剩余 ${diff.inHours} 小时';
    }
    return '剩余 ${math.max(1, diff.inMinutes)} 分钟';
  }

  static int _dayDiff(DateTime base, DateTime local) {
    final a = DateTime(base.year, base.month, base.day);
    final b = DateTime(local.year, local.month, local.day);
    return a.difference(b).inDays;
  }

  static String _hhmm(DateTime t) => '${_pad(t.hour)}:${_pad(t.minute)}';

  static String _pad(int v) => v.toString().padLeft(2, '0');
}

/// 数字与字节的展示格式。
class Numbers {
  const Numbers._();

  /// 千分位。额度动辄几十万，`195958` 比 `195,958` 难读一个数量级。
  static String grouped(int value) {
    final negative = value < 0;
    final digits = value.abs().toString();
    final buffer = StringBuffer();
    for (var i = 0; i < digits.length; i++) {
      if (i > 0 && (digits.length - i) % 3 == 0) {
        buffer.write(',');
      }
      buffer.write(digits[i]);
    }
    return negative ? '-$buffer' : buffer.toString();
  }

  /// 「1.2 MB」。1024 进制，与 `media_asset.size_bytes` 的存储口径一致。
  static String bytes(int value) {
    if (value < 1024) {
      return '$value B';
    }
    const units = ['KB', 'MB', 'GB', 'TB'];
    var size = value / 1024;
    var unit = 0;
    while (size >= 1024 && unit < units.length - 1) {
      size /= 1024;
      unit++;
    }
    final text = size >= 100 ? size.toStringAsFixed(0) : size.toStringAsFixed(1);
    return '$text ${units[unit]}';
  }

  /// 百分比。`0.8234` → `82%`。
  static String percent(num ratio, {int decimals = 0}) {
    final clamped = ratio.isNaN ? 0 : ratio.clamp(0, 1);
    return '${(clamped * 100).toStringAsFixed(decimals)}%';
  }

  /// 置信度。记忆的 `confidence` 是 0~1 的小数，展示成「较高 / 一般」比给 0.82 好懂，
  /// 但用户要能对比两条记忆谁更可信，所以这里保留两位小数。
  static String confidence(num value) => value.toStringAsFixed(2);
}
