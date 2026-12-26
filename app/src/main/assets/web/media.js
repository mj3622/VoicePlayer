import {
  Input, BlobSource, MP3, MP4, QTFF, WEBM, MATROSKA, OGG, ADTS, FLAC, WAVE,
  Conversion, Output, Mp4OutputFormat, BufferTarget
} from './deps.js'

const formats = [MP3, MP4, QTFF, WEBM, MATROSKA, OGG, ADTS, FLAC, WAVE]
export const video = /\.(mp4|mov|m4v|mkv|webm)$/i
export const audio = /\.(mp3|m4a|m4b|aac|ogg|opus|flac|wav|mka|amr)$/i
export const image = /\.(jpe?g|png|webp)$/i

function open(file) {
  return new Input({ formats, source: new BlobSource(file) })
}

// 局域网 HTTP 页面不依赖 WebCodecs。只复制主音轨，逐个文件处理并释放输入。
export async function audioFile(file, onProgress) {
  if (!video.test(file.name)) {
    const ext = file.name.split('.').pop().toLowerCase()
    return { data: file, ext: ext === 'm4b' ? 'm4a' : ext }
  }

  const input = open(file)
  try {
    if (!await input.getPrimaryAudioTrack()) throw new Error('视频中没有音轨')
    const output = new Output({
      format: new Mp4OutputFormat({ fastStart: false }),
      target: new BufferTarget()
    })
    const job = await Conversion.init({
      input, output, tracks: 'primary', video: { discard: true },
      copy: { mode: 'forced', shiftTolerance: Infinity }, tags: {}, showWarnings: false
    })
    if (!job.isValid) throw new Error('音轨格式无法直接提取')
    job.onProgress = onProgress
    await job.execute()
    return { data: new Blob([output.target.buffer], { type: 'audio/mp4' }), ext: 'm4a' }
  } finally {
    input.dispose()
  }
}

const size = 800
function surface(width, height = width) {
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  return canvas.getContext('2d')
}

function jpeg(ctx) {
  return new Promise((resolve, reject) => ctx.canvas.toBlob(
    blob => blob ? resolve(blob) : reject(new Error('无法生成封面')), 'image/jpeg', 0.9
  ))
}

export async function picture(blob) {
  const bitmap = await createImageBitmap(blob)
  const { width, height } = bitmap
  bitmap.close()
  return { blob, width, height }
}

// 与 object-fit: cover 使用相同的裁切区间。仅传书时对原图裁切一次，避免拖动时反复解码。
export async function squareCover({ blob, width, height, position, ready }) {
  if (ready) return blob
  const side = Math.min(width, height)
  const target = Math.min(side, 960)
  const x = (width - side) * position / 100
  const y = (height - side) * position / 100
  const bitmap = await createImageBitmap(blob)
  try {
    const ctx = surface(target)
    ctx.fillStyle = '#fff'
    ctx.fillRect(0, 0, target, target)
    ctx.drawImage(bitmap, x, y, side, side, 0, 0, target, target)
    return jpeg(ctx)
  } finally {
    bitmap.close()
  }
}

export async function illustrated(title) {
  let hash = 0
  for (const char of title) hash = (hash * 31 + char.codePointAt(0)) >>> 0
  const art = new Image()
  art.src = 'art/' + hash % 6 + '.webp'
  await art.decode()
  const ctx = surface(size)
  ctx.drawImage(art, 0, 0, size, size)
  const shade = ctx.createLinearGradient(0, size * .46, 0, size)
  shade.addColorStop(0, 'rgba(9, 17, 20, 0)')
  shade.addColorStop(1, 'rgba(9, 17, 20, .78)')
  ctx.fillStyle = shade
  ctx.fillRect(0, 0, size, size)
  ctx.fillStyle = '#fffdf5'
  ctx.font = 'bold 68px "Songti SC", "SimSun", serif'
  const lines = ['']
  for (const char of title) {
    if (ctx.measureText(lines.at(-1) + char).width > size - 112) {
      if (lines.length === 2) {
        lines[1] = Array.from(lines[1]).slice(0, -1).join('') + '…'
        break
      }
      lines.push('')
    }
    lines[lines.length - 1] += char
  }
  lines.forEach((line, i) => ctx.fillText(line, 54, size - 64 - (lines.length - 1 - i) * 88, size - 108))
  return { blob: await jpeg(ctx), width: size, height: size, ready: true }
}

function videoFrame(file) {
  const el = document.createElement('video')
  el.muted = true
  el.preload = 'metadata'
  el.src = URL.createObjectURL(file)
  return new Promise(resolve => {
    const positions = [.16, .44, .72]
    const seek = () => {
      if (!positions.length || !el.videoWidth || !Number.isFinite(el.duration)) return resolve()
      el.currentTime = el.duration * positions.shift()
    }
    el.onloadedmetadata = seek
    el.onerror = () => resolve()
    el.onseeked = () => {
      const sample = surface(1)
      sample.drawImage(el, 0, 0, 1, 1)
      const [r, g, b] = sample.getImageData(0, 0, 1, 1).data
      if (r + g + b < 65) return seek()
      const width = el.videoWidth, height = el.videoHeight
      const frame = surface(width, height)
      frame.drawImage(el, 0, 0)
      resolve(jpeg(frame).then(blob => ({ blob, width, height })))
    }
  }).finally(() => {
    URL.revokeObjectURL(el.src)
    el.removeAttribute('src')
    el.load()
  })
}

async function embedded(file) {
  const input = open(file)
  try {
    const { images = [] } = await input.getMetadataTags()
    const cover = images.find(item => item.kind === 'coverFront') ?? images[0]
    if (cover) return await picture(new Blob([cover.data], { type: cover.mimeType }))
  } finally {
    input.dispose()
  }
}

// 封面不影响音频导入。图片损坏或当前浏览器不能解码视频画面时，继续按优先级选图。
export async function findCover(book) {
  for (const { file } of book.images) {
    try { return await picture(file) } catch { continue }
  }
  for (const { file } of book.tracks) {
    try {
      const art = await embedded(file)
      if (art) return art
    } catch { continue }
  }
  for (const { file } of book.tracks) {
    if (!video.test(file.name)) continue
    const frame = await videoFrame(file)
    if (frame) return frame
  }
}
