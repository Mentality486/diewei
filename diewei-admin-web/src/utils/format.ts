/**
 * 展示用格式化工具。
 *
 * 集中在这里的目的：`noUncheckedIndexedAccess` + `strictNullChecks` 下，
 * 每个页面各自写 `new Date(x).toLocaleString()` 很容易漏掉 null 分支而抛错。
 * 统一走这类纯函数，模板层只负责渲染字符串。
 */

/** ISO 时间串 → 本地可读时间；空值返回破折号。 */
export function formatDateTime(value?: string | null): string {
  if (!value) {
    return '—'
  }
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) {
    return '—'
  }
  return d.toLocaleString('zh-CN', { hour12: false })
}

/** 仅日期（yyyy-mm-dd）。 */
export function formatDate(value?: string | null): string {
  if (!value) {
    return '—'
  }
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) {
    return '—'
  }
  return d.toLocaleDateString('zh-CN')
}

/** 字节数 → GB / MB 人类可读。 */
export function formatBytes(value?: number | null): string {
  if (value === null || value === undefined) {
    return '—'
  }
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let v = value
  let i = 0
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024
    i += 1
  }
  return `${v.toFixed(i === 0 ? 0 : 2)} ${units[i] ?? 'B'}`
}

/** 千分位整数。 */
export function formatNumber(value?: number | null): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return value.toLocaleString('zh-CN')
}

/** 后端错误摘要可能带 Java 异常类前缀（如 `com.diewei.common.api.BizException: 1509 ...`），展示时剥掉前缀。 */
export function stripException(value?: string | null): string {
  if (!value) {
    return '—'
  }
  const idx = value.indexOf(': ')
  if (idx > 0) {
    const head = value.slice(0, idx).trim()
    if (/^[A-Za-z_$][\w$]*(\.[\w$]+)+$/.test(head)) {
      return value.slice(idx + 2).trim() || '—'
    }
  }
  return value
}

/** 空值统一显示破折号。 */
export function orDash(value?: string | number | null): string {
  if (value === null || value === undefined || value === '') {
    return '—'
  }
  return String(value)
}

/** 0~1 的比率 → 百分比字符串。 */
export function formatRate(value?: number | null): string {
  if (value === null || value === undefined) {
    return '—'
  }
  return `${(value * 100).toFixed(2)}%`
}
