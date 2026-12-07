/// 请求体的组装。
///
/// **为什么不直接写 `{if (x != null) 'x': x}`**：那是 Dart 的集合 if，
/// 语义完全正确，但 analyzer 的 `use_null_aware_elements` 会对**每一个**
/// 字段各提一条提示。一个 Agent 更新有 7 个可选字段就是 7 条噪音，
/// 真正的错误会被淹掉。这里用一次 `compact` 把 null 统一丢掉，
/// 让「哪些字段缺席」这件事只在一处表达。
library;

/// 丢掉值为 `null` 的键。
///
/// 用法：`body: compact({'name': name, 'shortIntro': shortIntro})`。
/// 需要**显式**传 null 的场合（比如「清空头像」），在 `compact` 之后
/// 再往 map 里塞 `null`，那是有意的，不会被丢掉。
Map<String, Object?> compact(Map<String, Object?> raw) {
  final result = <String, Object?>{};
  raw.forEach((key, value) {
    if (value != null) {
      result[key] = value;
    }
  });
  return result;
}

/// 把查询参数转成 `Map<String, String>`。
///
/// 空 map 返回 `null` 而不是空 map——`Uri.replace(queryParameters: {})`
/// 会留下一个孤零零的 `?`，部分网关会因此把它当成不同的路由。
Map<String, String>? compactQuery(Map<String, Object?> raw) {
  final result = <String, String>{};
  raw.forEach((key, value) {
    if (value == null) {
      return;
    }
    if (value is List) {
      if (value.isEmpty) {
        return;
      }
      result[key] = value.join(',');
      return;
    }
    result[key] = '$value';
  });
  return result.isEmpty ? null : result;
}
