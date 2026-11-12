import type { PDFDocumentProxy } from 'pdfjs-dist'

// 懒加载 pdfjs-dist（pdf.js），避免拖累首屏。仅当真正预览 PDF 时才拉取该 chunk。
// worker 通过 Vite 的 new URL(..., import.meta.url) 解析为构建产物，不依赖运行时 CDN。
let configurePromise: Promise<typeof import('pdfjs-dist')> | null = null

async function getPdfjs() {
  if (!configurePromise) {
    configurePromise = import('pdfjs-dist').then((pdfjsLib) => {
      pdfjsLib.GlobalWorkerOptions.workerSrc = new URL(
        'pdfjs-dist/build/pdf.worker.min.mjs',
        import.meta.url,
      ).toString()
      return pdfjsLib
    })
  }
  return configurePromise
}

/**
 * 解析 PDF 二进制为可渲染的文档对象。
 * @param data PDF 文件的 ArrayBuffer
 * @returns PDFDocumentProxy（含 numPages、getPage 等）
 */
export async function loadPdfDocument(data: ArrayBuffer): Promise<PDFDocumentProxy | null> {
  try {
    const pdfjsLib = await getPdfjs()
    return await pdfjsLib.getDocument({ data }).promise
  } catch (err) {
    console.error('[pdfLoader] PDF 解析失败', err)
    return null
  }
}

export default loadPdfDocument
