import * as icons from './deps.js'
import { audio, video, image, findCover, illustrated, picture, squareCover, audioFile } from './media.js'

const $ = id => document.getElementById(id)
const icon = name => icons.createElement(icons[name], { 'aria-hidden': 'true' })
const order = new Intl.Collator('zh-CN', { numeric: true })
const stem = name => name.replace(/\.[^.]+$/, '')
// 原文件名仍用于自然排序和匹配封面，只整理预览和入库共用的章节名。
function chapterTitle(name) {
  return stem(name)
    .replace(/^\d+-(?=第\d+(?:\.\d+)?[卷章集回])/, '')
    .replace(/-\d{3,4}P(?:\d+)?(?:\s+[^-]+)?-(?:AVC|HEVC|AV1)$/i, '')
    .trim()
}

const size = bytes => bytes < 1048576 ? Math.ceil(bytes / 1024) + ' KB' : (bytes / 1048576).toFixed(1) + ' MB'
let books = []
let current
let coverQueue = Promise.resolve()

for (const node of document.querySelectorAll('[data-icon]')) node.replaceWith(icon(node.dataset.icon))
$('device').querySelector('span').append(' · ' + location.hostname)

function message(text = '') {
  $('message').hidden = !text
  $('message').textContent = text
}

const frame = $('cover')
const preview = frame.querySelector('img')
const slider = $('position')

function showCover(book) {
  if (book.url) preview.src = book.url
  else preview.removeAttribute('src')
  const { width, height, position } = book.cover || {}
  const vertical = height > width
  slider.hidden = $('center').hidden = width === height
  $('frame').classList.toggle('vertical', vertical)
  frame.classList.toggle('movable', !slider.hidden)
  slider.setAttribute('aria-label', vertical ? '上下调整封面' : '左右调整封面')
  frame.title = slider.hidden ? '' : (vertical ? '上下' : '左右') + '拖动调整封面'
  if (book.cover) {
    slider.value = position
    preview.style.objectPosition = book.thumb.style.objectPosition
  }
}

function setCover(book, cover) {
  if (book.url) URL.revokeObjectURL(book.url)
  book.cover = { ...cover, position: 50 }
  book.url = URL.createObjectURL(cover.blob)
  book.thumb.src = book.url
  book.thumb.style.objectPosition = '50% 50%'
  if (book === current) showCover(book)
}

function adjust(value) {
  slider.value = value
  const position = slider.valueAsNumber
  current.cover.position = position
  current.manual = true
  preview.style.objectPosition = current.thumb.style.objectPosition = position + '% ' + position + '%'
}
slider.oninput = () => adjust(slider.value)
$('center').onclick = () => adjust(50)
frame.onpointerdown = event => {
  if (slider.hidden || event.button !== 0) return
  const { width, height, position } = current.cover
  const length = frame.clientWidth * Math.abs(width - height) / Math.min(width, height)
  frame.setPointerCapture(event.pointerId)
  frame.onpointermove = next => {
    const moved = width > height ? next.clientX - event.clientX : next.clientY - event.clientY
    adjust(position - moved * 100 / length)
  }
}
frame.onlostpointercapture = () => { frame.onpointermove = null }

// 批量添加时依次取图，分书方式或自选封面已经改变的旧任务不再回写。
function prepareCover(book) {
  const version = Symbol()
  book.version = version
  const valid = () => books.includes(book) && book.version === version
  coverQueue = coverQueue.then(async () => {
    if (!valid()) return
    const blob = await findCover(book)
    if (!valid()) return
    book.illustrated = !blob
    const result = blob || await illustrated(book.title)
    if (valid()) setCover(book, result)
  }).catch(() => {
    if (valid()) message('无法生成「' + book.title + '」的封面，请手动选图')
  })
  book.ready = coverQueue
}

$('change').onclick = () => $('art').click()
$('art').onchange = event => {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file) return
  const book = current
  book.ready = picture(file).then(blob => {
    if (!books.includes(book)) return
    book.version = null
    book.manual = true
    book.illustrated = false
    setCover(book, blob)
    message()
  }).catch(() => message('这张图片无法读取，请重新选择'))
}

function groupTracks(tracks, pictures) {
  const mode = document.querySelector('[name=mode]:checked').value
  const groups = new Map()
  for (const track of tracks) {
    const key = mode === 'one' ? '*' : mode === 'each' ? track : track.dir
    if (!groups.has(key)) groups.set(key, [])
    groups.get(key).push(track)
  }

  const old = books
  books = []
  for (const [key, items] of groups) {
    const first = items[0]
    const folder = first.dir.split('/').pop()
    const base = stem(first.file.name)
    const book = old.find(book => book.mode === mode && book.key === key)
      || { key, mode, title: mode === 'each' ? first.title : folder || first.title }
    const dirs = new Set(items.map(item => item.dir))
    const priority = img => {
      if (items.length === 1 && stem(img.file.name) === base) return 0
      return /^(cover|folder|封面)\./i.test(img.file.name) ? 1 : 2
    }
    book.images = pictures.filter(img => dirs.has(img.dir)).sort((a, b) => priority(a) - priority(b))
    book.tracks = book.reordered ? book.tracks.concat(items.filter(item => !book.tracks.includes(item))) : items
    books.push(book)
  }
  for (const book of old) if (!books.includes(book) && book.url) URL.revokeObjectURL(book.url)
  render()
  for (const book of books) if (!book.manual) prepareCover(book)
}

function regroup(added = []) {
  // 多本书可共用一张图片。散选的同名文件可能来自不同目录，不能用文件名去重。
  const entries = new Set(books.flatMap(book => [...book.tracks, ...book.images]))
  const files = [...entries, ...added].sort((a, b) => order.compare(a.path, b.path))
  const tracks = files.filter(({ file }) => audio.test(file.name) || video.test(file.name))
  const images = files.filter(({ file }) => image.test(file.name))
  if (!books.length && tracks.length) {
    const mode = tracks.some(track => track.dir) ? 'folder' : 'one'
    document.querySelector('[value=' + mode + ']').checked = true
  }
  message(tracks.length ? '' : '请选择音频或视频文件，例如 MP3、M4A、FLAC、MP4')
  groupTracks(tracks, images)
}

function entry(file, path) {
  return { file, path, title: chapterTitle(file.name), dir: path.slice(0, Math.max(0, path.lastIndexOf('/'))) }
}

for (const button of document.querySelectorAll('[data-pick]')) {
  button.onclick = () => $(button.dataset.pick).click()
}
for (const input of [$('files'), $('folder')]) {
  input.onchange = () => {
    if (input.files.length) regroup(Array.from(input.files, file => entry(file, file.webkitRelativePath || file.name)))
    input.value = ''
  }
}
for (const radio of document.querySelectorAll('[name=mode]')) radio.onchange = () => regroup()

async function collect(item, files) {
  if (item.isFile) {
    const file = await new Promise((ok, fail) => item.file(ok, fail))
    files.push(entry(file, item.fullPath.slice(1)))
  } else {
    // Chromium 分批返回目录内容，直到空批次才算读完。
    const reader = item.createReader()
    while (true) {
      const children = await new Promise((ok, fail) => reader.readEntries(ok, fail))
      if (!children.length) break
      for (const child of children) await collect(child, files)
    }
  }
}
document.ondragover = event => {
  event.preventDefault()
  if (!$('progress').open && event.dataTransfer.types.includes('Files')) $('drop').hidden = false
}
document.ondragleave = event => {
  if (!event.relatedTarget) $('drop').hidden = true
}
document.ondrop = async event => {
  event.preventDefault()
  $('drop').hidden = true
  if ($('progress').open) return
  const items = Array.from(event.dataTransfer.items, item => item.webkitGetAsEntry()).filter(Boolean)
  if (!items.length) return
  const files = []
  try {
    for (const item of items) await collect(item, files)
    regroup(files)
  } catch {
    message('无法读取拖入的文件，请使用选择文件或文件夹按钮')
  }
}

function clear() {
  for (const book of books) if (book.url) URL.revokeObjectURL(book.url)
  books = []
  message()
  render()
}
$('clear').onclick = clear

function render() {
  $('empty').hidden = books.length > 0
  $('preview').hidden = books.length === 0
  $('totals').textContent = books.length + ' 本 · ' + books.reduce((n, b) => n + b.tracks.length, 0) + ' 章'
  $('books').replaceChildren()
  for (const book of books) {
    const button = document.createElement('button')
    const thumb = new Image()
    thumb.alt = ''
    if (book.url) {
      thumb.src = book.url
      thumb.style.objectPosition = book.thumb.style.objectPosition
    }
    book.thumb = thumb
    const label = document.createElement('span')
    book.caption = document.createTextNode(book.title)
    const detail = document.createElement('small')
    detail.textContent = book.tracks.length + ' 章'
    label.append(book.caption, detail)
    button.append(thumb, label)
    button.onclick = () => select(book)
    $('books').append(button)
  }
  current = books.includes(current) ? current : books[0]
  if (current) select(current)
  else {
    $('tracks').replaceChildren()
    preview.removeAttribute('src')
    $('title').value = ''
  }
}

function select(book) {
  current = book
  for (const item of books) item.thumb.parentNode.setAttribute('aria-current', String(item === book))
  showCover(book)
  $('title').value = book.title
  $('detail').textContent = book.tracks.length + ' 章 · ' + size(book.tracks.reduce((n, t) => n + t.file.size, 0))
  $('tracks').scrollTop = 0
  renderTracks()
}

$('title').oninput = event => {
  current.title = event.target.value.trim()
  current.caption.data = current.title || '请输入书名'
}
$('title').onchange = () => {
  if (current.illustrated) prepareCover(current)
}

function renderTracks() {
  const tracks = current.tracks
  const list = $('tracks')
  const scroll = list.scrollTop
  list.replaceChildren()
  tracks.forEach((track, i) => {
    const row = document.createElement('li')
    const index = document.createElement('small')
    index.textContent = String(i + 1).padStart(2, '0')
    const title = document.createElement('span')
    title.textContent = track.title
    title.title = track.path
    const bytes = document.createElement('small')
    bytes.textContent = size(track.file.size)
    row.append(index, icon(video.test(track.file.name) ? 'FileVideo' : 'FileAudio'), title, bytes)
    function action(name, label, handler, disabled = false) {
      const button = document.createElement('button')
      button.title = label
      button.setAttribute('aria-label', label + ' ' + track.title)
      button.disabled = disabled
      button.append(icon(name))
      button.onclick = handler
      row.append(button)
    }
    function move(delta) {
      current.reordered = true
      tracks.splice(i + delta, 0, ...tracks.splice(i, 1))
      renderTracks()
      list.children[i + delta].scrollIntoView({ block: 'nearest' })
    }
    action('ArrowUp', '上移', () => move(-1), i === 0)
    action('ArrowDown', '下移', () => move(1), i === tracks.length - 1)
    action('X', '移除', () => {
      tracks.splice(i, 1)
      if (!tracks.length) {
        books.splice(books.indexOf(current), 1)
        if (current.url) URL.revokeObjectURL(current.url)
      } else if (!current.manual) prepareCover(current)
      render()
    })
    list.append(row)
  })
  list.scrollTop = scroll
}

function request(path, data, progress, method = 'POST') {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open(method, 'api/books' + path)
    xhr.setRequestHeader('X-VoicePlayer', '1')
    if (typeof data === 'string') xhr.setRequestHeader('Content-Type', 'application/json')
    xhr.responseType = 'json'
    if (progress) xhr.upload.onprogress = event => progress(event.loaded / data.size)
    xhr.onerror = () => reject(new DOMException('连接中断，请确认手机仍在接收', 'NetworkError'))
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) resolve(xhr.response)
      else reject(new Error(xhr.response?.error || '传输失败，请检查手机接收状态'))
    }
    xhr.send(data)
  })
}

function report(name, error) {
  const line = document.createElement('li')
  line.append(icon('TriangleAlert'), name + ' · ' + error.message)
  $('errors').append(line)
}

// 每本书先暂存。单个章节损坏时保留其他已上传章节，全部失败则丢弃暂存书。
async function sendBook(book, update) {
  $('status').textContent = '准备封面 · ' + book.title
  await book.ready
  if (!book.cover) throw new Error('封面未就绪，请重新选图')
  const { id } = await request('', JSON.stringify({ title: book.title }))
  const path = '/' + id
  let count = 0
  try {
    await request(path + '/cover', await squareCover(book.cover))
    for (const [i, { file, title }] of book.tracks.entries()) {
      const fromVideo = video.test(file.name)
      const step = fromVideo ? .5 : 0
      const set = value => update((i + value) / book.tracks.length)
      try {
        if (fromVideo) $('status').textContent = '提取音频 · ' + title
        const { ext, data } = await audioFile(file, value => set(step * value))
        $('status').textContent = '正在传输 · ' + title
        const query = new URLSearchParams({ name: title, ext })
        await request(path + '/tracks?' + query, data, value => set(step + (1 - step) * value))
        count++
      } catch (error) {
        if (error.name === 'NetworkError') throw error
        report(file.name, error)
      }
      set(1)
    }
    if (count) {
      $('status').textContent = '正在入库 · ' + book.title
      await request(path + '/finish')
      return count
    }
  } catch (error) {
    if (error.name === 'NetworkError') throw error
    report(book.title, error)
  }
  await request(path, null, null, 'DELETE')
  return 0
}

const dialog = $('progress')
const bar = dialog.querySelector('progress')
dialog.oncancel = event => {
  if ($('done').hidden) event.preventDefault()
}
$('done').onclick = () => dialog.close()
$('send').onclick = async () => {
  const invalid = books.find(book => !book.title)
  if (invalid) {
    select(invalid)
    $('title').focus()
    $('title').reportValidity()
    return
  }
  $('done').hidden = true
  $('errors').replaceChildren()
  bar.hidden = false
  bar.value = 0
  dialog.showModal()
  let count = 0
  const sent = new Set()
  for (const [index, book] of books.entries()) {
    $('result').textContent = '传到手机 · ' + (index + 1) + ' / ' + books.length
    try {
      const chapters = await sendBook(book, value => { bar.value = (index + value) / books.length })
      if (chapters) {
        count += chapters
        sent.add(book)
        URL.revokeObjectURL(book.url)
      }
    } catch (error) {
      report(book.title, error)
      if (error.name === 'NetworkError') break
    }
  }
  books = books.filter(book => !sent.has(book))
  render()
  bar.hidden = true
  $('result').textContent = !count ? '导入失败' : $('errors').childElementCount ? '部分内容未导入' : '导入完成'
  $('status').textContent = '已传入手机 ' + sent.size + ' 本，共 ' + count + ' 章'
  $('done').hidden = false
  $('done').focus()
}

