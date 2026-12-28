// SPDX-License-Identifier: Apache-2.0
// Iceberg 快照可能超过 Number 的安全范围，提交时保留原字符串。
export function validQualityInput(format, input) {
  const match = /^(snapshot|version):([1-9][0-9]{0,18})$/.exec(input.trim())
  if (!match || BigInt(match[2]) > 9223372036854775807n) return false
  if (format === 'LANCE') return match[1] === 'version'
  return ['PAIMON', 'ICEBERG'].includes(format) && match[1] === 'snapshot'
}
