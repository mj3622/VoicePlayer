// 只打包第三方模块。页面和业务逻辑直接放在安卓的 assets/web 中。
import { build } from 'esbuild'
import { readFile, writeFile } from 'node:fs/promises'

const out = '../app/src/main/assets/web'
await build({
  stdin: {
    contents: `
      export {
        Input, BlobSource, MP3, MP4, QTFF, WEBM, MATROSKA, OGG, ADTS, FLAC, WAVE,
        Conversion, Output, Mp4OutputFormat, BufferTarget
      } from 'mediabunny'
      export {
        createElement, AudioLines, FolderOpen, Files, FileAudio, FileVideo, Check,
        Smartphone, ArrowUp, ArrowDown, ImagePlus, Send, X, TriangleAlert, Pencil
      } from 'lucide'
    `,
    resolveDir: process.cwd()
  },
  bundle: true,
  minify: true,
  format: 'esm',
  target: 'es2022',
  legalComments: 'none',
  banner: { js: '/*! Mediabunny (MPL-2.0), Lucide (ISC/MIT). See LICENSES.txt for notices and source. */' },
  outfile: `${out}/deps.js`
})

// 传书页的许可入口也供 APK 使用，重新打包依赖时一并保留应用和 Android 依赖的声明。
const licenses = [
  (await readFile('../LICENSE', 'utf8')).trimEnd(),
  (await readFile('../THIRD_PARTY_NOTICES.md', 'utf8')).trimEnd()
]
for (const name of ['mediabunny', 'lucide']) {
  const dir = `node_modules/${name}`
  const { version } = JSON.parse(await readFile(`${dir}/package.json`, 'utf8'))
  const source = `https://registry.npmjs.org/${name}/-/${name}-${version}.tgz`
  licenses.push(`${name} ${version}\nSource: ${source}\n\n${await readFile(`${dir}/LICENSE`, 'utf8')}`)
}
await writeFile(`${out}/LICENSES.txt`, licenses.join('\n\n'))
