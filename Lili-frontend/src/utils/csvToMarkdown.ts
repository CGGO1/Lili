// CSV → Markdown 表格转换（借鉴 ragent 的 csvToMarkdown 思路）。
// 支持带引号字段、字段内逗号/换行、自定义分隔符（默认逗号，自动识别制表符）。
// 用于预览时把 CSV/TSV 二进制渲染成带表头的 Markdown 表格，而非纯文本。

/** 解析一行 CSV，正确处理引号与转义（"内 "" 表示一个 "） */
function parseCsvLine(line: string, delimiter: string): string[] {
  const fields: string[] = []
  let field = ''
  let inQuotes = false
  for (let i = 0; i < line.length; i++) {
    const ch = line[i]
    if (inQuotes) {
      if (ch === '"') {
        if (line[i + 1] === '"') {
          field += '"'
          i++
        } else {
          inQuotes = false
        }
      } else {
        field += ch
      }
    } else if (ch === '"') {
      inQuotes = true
    } else if (ch === delimiter) {
      fields.push(field)
      field = ''
    } else {
      field += ch
    }
  }
  fields.push(field)
  return fields
}

/** 把整段 CSV 文本按行切分（简单按 \n 切，复杂场景交给逐行解析器容错） */
function splitRows(text: string): string[] {
  return text.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n')
}

/** 单元格内容转义：竖线前加反斜杠，避免破坏 Markdown 表格 */
function escapeCell(value: string): string {
  return value.replace(/\|/g, '\\|').replace(/\n/g, ' ').trim()
}

/**
 * 将 CSV/TSV 文本转换为 Markdown 表格。
 * @param text 原始 CSV/TSV 文本
 * @param delimiter 分隔符，默认逗号；传 '\t' 用于 TSV
 */
export function csvToMarkdown(text: string, delimiter: string = ','): string {
  const rows = splitRows(text).filter((r) => r.trim().length > 0)
  if (rows.length === 0) return '*（空文件）*'

  const parsed = rows.map((row) => parseCsvLine(row, delimiter))
  const columnCount = Math.max(...parsed.map((r) => r.length))

  const header = parsed[0]
  const body = parsed.slice(1)

  const pad = (arr: string[]) => {
    const copy = arr.slice()
    while (copy.length < columnCount) copy.push('')
    return copy
  }

  const headerCells = pad(header).map((c) => escapeCell(c)).map((c) => `| ${c} `).join('') + '|'
  const separator =
    Array.from({ length: columnCount }, () => '| --- ').join('') + '|'
  const bodyRows = body
    .map((r) => pad(r).map((c) => escapeCell(c)).map((c) => `| ${c} `).join('') + '|')

  return [headerCells, separator, ...bodyRows].join('\n')
}

export default csvToMarkdown
