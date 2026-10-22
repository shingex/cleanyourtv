# Unsplash 风景壁纸

桌面设置 → 壁纸主题 → **Unsplash 风景**。选择“本地图片 / 视频”可切回现有主题。
轮换间隔沿用现有设置（1、5、10、15、30、60 分钟）。

静态图片复用视频壁纸的全屏裁切、淡入淡出、时钟和待机布局。上行显示照片的 `description`，
下行显示 `alt_description`，直接使用 Unsplash 原文；为空的字段隐藏对应行，不补分类或翻译。
旧缓存优先从已保存的 API 响应恢复这两个字段，不增加网络请求。标题下方显示摄影师和
Unsplash 署名，选中标题并确认可打开照片来源。

## 配置本机 Key

不把 Key 放入源码、主题配置或 APK。从本机 Stretchly 的 `wallpaperUnsplashAccessKey`
读取；未配置时使用 `STRETCHLY_UNSPLASH_ACCESS_KEY` 或 `UNSPLASH_ACCESS_KEY` 环境变量。

确认 `adb devices -l` 中的电视身份并安装 APK、启动桌面一次后：

```sh
python3 tools/unsplash_setup.py --serial <电视ADB序列号>
```

脚本将 Key 写入电视应用目录的 `unsplash.key`，不修改主题或默认桌面。
电视离线时可先准备仅当前用户可读的本机文件：

```sh
python3 tools/unsplash_setup.py --output /tmp/tvhome-unsplash.key
```

## 获取与缓存

参考本机 Stretchly 的 `app/utils/wallpaperTheme.js`，调用官方 `/search/photos`，
使用 `orientation=landscape`、`content_filter=high`。每小时最多一次搜索、加载 12 张新图，其余时间轮换缓存，依次轮换
山川、湖泊、森林、海岸、沙漠、原野主题，每次随机选择尚未缓存的照片。
保留 Unsplash 返回的 CDN URL 和 `ixid`，请求 1920×1080 JPEG，下载成功后调用
`download_location`。图片仅缓存在设备本地（最多 12 张），网络不可用时继续轮换缓存。
缓存由系统管理，被清理后需要联网重新获取。未缓存且首次加载失败时显示提示，之后按轮换间隔重试。
搜索失败也会保留一小时退避，避免桌面重启反复消耗额度。

## 手动验收

1. 设置中切到 Unsplash 风景，检查全屏图片、description、alt_description 及摄影师署名。
2. 轮换设为 1 分钟，确认图片与照片描述一起更换、淡入淡出；进入其它应用期间不轮换。
3. 返回桌面，检查壁纸恢复。等候进入待机，确认时钟和主题文字沿用视频主题排版。
4. 至少缓存两张后断网，确认仍能轮换；恢复网络后继续加载新图。
5. 切回本地图片 / 视频，确认原有视频播放、地点文字和轮换均恢复；重启确认选择持久保存。

接口参考：[Unsplash API 文档](https://unsplash.com/documentation)。
