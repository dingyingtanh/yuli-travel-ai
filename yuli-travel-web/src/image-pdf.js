/** 将 RGB JPEG 页面封装为 PDF。页面尺寸以 PDF 点为单位。 */
export function buildImagePdf(pageSize, images) {
  const { width, height } = pageSize
  if (![width, height].every(size => Number.isFinite(size) && size >= 1 && size <= 14400)) {
    throw new Error('PDF 页面尺寸无效。')
  }
  if (!Array.isArray(images) || images.length === 0) {
    throw new Error('PDF 至少需要一页。')
  }

  const encoder = new TextEncoder()
  const chunks = []
  const offsets = [0]
  let byteLength = 0

  function append(part) {
    const bytes = typeof part === 'string' ? encoder.encode(part) : part
    chunks.push(bytes)
    byteLength += bytes.byteLength
  }

  function writeObject(id, ...parts) {
    offsets[id] = byteLength
    append(`${id} 0 obj\n`)
    for (const part of parts) append(part)
    append('\nendobj\n')
  }

  const pageWidth = width.toFixed(3)
  const pageHeight = height.toFixed(3)
  const mediaBox = `[0 0 ${pageWidth} ${pageHeight}]`
  const pageIds = images.map((_, index) => 3 + index * 3)
  const pageReferences = pageIds.map(id => `${id} 0 R`).join(' ')
  const drawing = encoder.encode(`q\n${pageWidth} 0 0 ${pageHeight} 0 0 cm\n/Im0 Do\nQ`)

  append('%PDF-1.4\n')
  // 文件头的第二行标明文件包含二进制流。
  append(Uint8Array.of(0x25, 0xe2, 0xe3, 0xcf, 0xd3, 0x0a))
  writeObject(1, '<< /Type /Catalog /Pages 2 0 R >>')
  writeObject(2, `<< /Type /Pages /Count ${images.length} /Kids [${pageReferences}] >>`)

  for (const [index, image] of images.entries()) {
    const { bytes, width: imageWidth, height: imageHeight } = image
    if (!(bytes instanceof Uint8Array) || bytes[0] !== 0xff || bytes[1] !== 0xd8
      || ![imageWidth, imageHeight].every(size => Number.isSafeInteger(size) && size > 0)) {
      throw new Error('PDF 页面图片无效。')
    }

    const pageId = pageIds[index]
    const imageId = pageId + 1
    const contentsId = pageId + 2
    writeObject(pageId, `<< /Type /Page /Parent 2 0 R /MediaBox ${mediaBox}\n`
      + `/Resources << /XObject << /Im0 ${imageId} 0 R >> >> /Contents ${contentsId} 0 R >>`)
    writeObject(imageId, `<< /Type /XObject /Subtype /Image /Width ${imageWidth} /Height ${imageHeight}\n`
      + `/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${bytes.byteLength} >>\nstream\n`,
    bytes, '\nendstream')
    writeObject(contentsId, `<< /Length ${drawing.byteLength} >>\nstream\n`, drawing, '\nendstream')
  }

  // 交叉引用表使用实际编码后的字节位置，不能按字符串字符计数。
  const crossReferenceOffset = byteLength
  const entries = offsets.slice(1).map(offset => `${String(offset).padStart(10, '0')} 00000 n \n`)
  append(`xref\n0 ${offsets.length}\n0000000000 65535 f \n${entries.join('')}`)
  append(`trailer\n<< /Size ${offsets.length} /Root 1 0 R >>\nstartxref\n${crossReferenceOffset}\n%%EOF\n`)

  return new Blob(chunks, { type: 'application/pdf' })
}
