<p align="center">
  <img src="app/src/main/assets/web/logo.svg" width="80" alt="">
</p>

<h1 align="center">VoicePlayer</h1>

<p align="center">
  <strong>在电脑上整理有声书，在 Android 手机上离线听。</strong><br>
  用浏览器批量导入音频，也能直接从视频中提取音轨。
</p>

<p align="center">
  Android 8.0+ &nbsp;·&nbsp; <a href="#功能">主要功能</a> &nbsp;·&nbsp; <a href="#局域网传书">传书指南</a>
</p>

<p align="center">
  <a href="docs/screenshots/transfer.png"><img src="docs/screenshots/transfer.png" width="58%" alt="电脑浏览器中按文件夹分书，预览封面和章节"></a>
  <a href="docs/screenshots/shelf.png"><img src="docs/screenshots/shelf.png" width="18.5%" alt="手机书架与收听进度"></a>
  <a href="docs/screenshots/player.png"><img src="docs/screenshots/player.png" width="18.5%" alt="播放页与章节、倍速、定时控制"></a>
</p>

## 功能

- **批量分书**　按文件夹一次导入多本书。章节按文件名自然排序，第 2 章排在第 10 章之前，也可手动调序。
- **音轨提取**　浏览器直接提取 MP4 等视频中的兼容音轨，无需重新编码。原视频留在电脑上。
- **自动封面**　优先使用随书图片或内嵌封面，也可从视频中截取画面。缺图时用书名和插画生成封面。
- **断点续听**　每本书单独记录章节和播放位置。锁屏后仍可连续播放，直到全书结束。
- **播放控制**　支持 0.75× 到 2× 六档倍速、快进和快退 15 秒，以及定时关闭。

## 局域网传书

手机和电脑连入同一可信局域网即可。电脑端只需浏览器，无需注册账号。

1. 在手机书架点「局域网传书」。已有书籍时，点右上角的「传书」。
2. 用电脑浏览器打开手机显示的地址，拖入文件或文件夹。可选「合成一本」「按文件夹分书」或「每个文件一本」。
3. 确认书名、封面和章节顺序，点「传到手机」。保持网页打开，传完后在手机上点「结束接收」。

书籍和进度保存在手机本地。卸载应用会清空书库，请保留原文件。

---

[MIT 许可](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md)
