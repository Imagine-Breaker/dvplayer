# 本地文件夹源

把「不在服务器上的东西」也放进媒体库：一个目录（或单个 ISO）就是一个源，
卡片墙、详情、选集、续播、继续观看全走媒体库那一套，不再有一个单独的
「打开原盘」入口。

实现放在共享核心 `core/media/src/sources/local.rs`，两端界面只调
`MediaSource`，所以季集推断、标题清理、进度格式只有一份。

## 1. 怎么加

- **Windows / macOS**：「服务器」页 → 添加 → 类型选「本地文件夹」→
  「选择文件夹…」选目录（ISO 也可以直接在路径框里填完整路径）；
  相邻的 SMB / NFS / WebDAV 三个类型填共享地址，见 §6。
  侧栏不再有单独的本地文件夹入口，加源的地方只有服务器页。
- **一个源可以加多个文件夹**：选完一个点「+ 添加一个」再选下一个，
  多个目录合并成同一套媒体库（列表、搜索、继续观看都在一个源里）。
  各个目录互不影响：某个移动硬盘没插时只跳过它，其它目录照常能读。
  加目录不丢进度：旧观看记录会挂回它原来所在的目录，不是固定算给第一个目录。
  删掉某个目录时只清这个目录名下的旧记录，其它目录的进度不动；
  文件已经不存在的旧记录会清掉，不会在「继续观看」里留下点不开的卡片。

源的类型是 `local`，配置里 `base` 是第一个目录（老配置只有它），
`paths` 是全部目录（只有一个时不写，老版本核心也能直接读）；
`dataDir` 是进度文件所在目录（界面自动填成配置目录，不用手写）。
添加后和飞牛 / Emby 并列在侧栏「服务器」列表里，状态点同样区分连上 / 失败。

## 2. 目录怎么读

根目录下每一项单独判断：

| 情况 | 结果 |
| --- | --- |
| 视频 / ISO 文件 | 一个电影条目 |
| 带 `BDMV` 的目录 | 一个蓝光原盘条目（不展开 STREAM，见下） |
| 目录里 ≥2 个视频，或有季子目录，或唯一视频带集号 | 一部剧（剧集） |
| 目录里只有一个视频且不像剧 | 一个电影，标题取视频文件名 |

剧的下面：

- 季目录认 `Season 01`、`S02`、`第 3 季`、`第二季`；认不出季的子目录
  里的视频并进第一季；
- 集号从文件名认 `S01E02`、`第 12 集`、`EP06`；认不出就按文件名排序编号，
  顺序不会乱；
- 只有一季时详情页直接列集（`singleChildId` 指向那一季），有第二季才先列季。

标题清理：去掉扩展名和常见发布标签（`2160p`、`BluRay`、`x265`、`DDP5.1`…），
把 `.` `_` 换成空格，`(2021)` 这种年份同时作为条目年份。

海报：视频同目录按优先级找 `<视频文件名>-poster`、`<视频文件名>`、
`poster`、`folder`、`cover`（`jpg/jpeg/png/webp`），剧目录还会找
`<剧目录名>-poster` 和 `show`。找不到就用渐变占位。

**解开的蓝光目录也是一个原盘条目**，不展开 `BDMV/STREAM`（否则一张盘会变成
几千个「集」）：目录里有 `BDMV/index.bdmv` 或 `BDMV/MovieObject.bdmv` 就认成
原盘，标题优先取同目录的 `movie.nfo` / `<目录名>.nfo`，其次目录名；海报 / 背景 /
logo 也在盘目录里找。`合集/Disc1/BDMV`、`Disc2/BDMV` 这种多碟合集每个子目录
一条。直接把 `BDMV` 目录加进源时上跳到它的父目录当盘根，标题用父目录名。
条目 `disc=true`，播放和 ISO 一样走原盘流程（含盘内菜单，见 `BLU-RAY.md` §5.6）。

### 同目录刮削信息

已经用 Kodi / Emby / Jellyfin 刮削过的目录，不用再刮一遍：
核心直接读同目录的 NFO 和图片，详情页显示简介、评分、上映日期、背景图、
演职人员，列表里的标题和年份也用刮削结果。

| 文件 | 位置 | 读到的内容 |
| --- | --- | --- |
| `<视频文件名>.nfo`、`movie.nfo` | 电影 / 单集旁边 | 标题、原名、年份、简介、评分、时长、导演、演员、TMDB / IMDb id |
| `tvshow.nfo` | 剧目录根 | 剧名、简介、评分、演职人员 |
| `<剧目录名>-poster` / `poster` / `folder` / `cover` / `show` | 剧目录根 | 剧封面 |
| `<视频文件名>-fanart`、`fanart`、`backdrop` | 视频或剧目录 | 详情页背景图 |
| `<视频文件名>-logo`、`logo`、`clearlogo` | 视频或剧目录 | 标志图（详情页有就用） |

NFO 里 `<thumb>` 指向的图片只认磁盘上真实存在的本地路径，**远程 URL 不下载**
（核心不联网）；`<actor>` 的头像同理。多目录时每个目录的 NFO / 海报各算各的。

## 3. 怎么播

- 普通视频：`playSource` 直接给绝对路径，mpv 当本地文件打开；
- 原盘：`playSource` 带 `disc: true`，界面走原来的原盘流程——
  ISO 与解开的蓝光目录都算（含 `BDMV` 的那一层目录），
  Windows 用 `mpv.com` 读 title 后 `bd://mpls/<n>`（`BLU-RAY.md` §5.1），
  macOS `hdiutil` 挂载 ISO / 直接读目录 + `mpls` → EDL（§5.2）。
  打开先进盘里自带的菜单（`--disc-menu` + `discnav`，`BLU-RAY.md` §5.4），
  选完按钮 mpv 自己切正片；BD-J 菜单盘（`BDMV/JAR/*.jar`）跑不了菜单，
  直接播最长正片。起播后其它标题在播放器右侧「标题」面板切，播完直接关窗。
  `.iso` 里是 **DVD-Video**（`VIDEO_TS`）时按 DVD 处理：Windows 进 DVD
  菜单，macOS 按 VOB 顺序连播（§5.5）。
  续播点仍按这一集的条目 id 回写。

### 同目录外挂字幕

视频旁边的字幕文件由客户端自己找、自己 `sub-add`，同时关掉 mpv 的
`sub-auto`（它只认和视频完全同名的文件，且会和这里的规则冲突、加载两次）。

| 规则 | 说明 |
| --- | --- |
| 位置 | 视频所在目录，**不递归**子目录；网络直链 / 原盘 EDL 不找 |
| 扩展名 | `srt` / `ass` / `ssa` / `vtt` / `sup` / `idx` |
| 名字配对 | 两边去掉分隔符后相等，或互为前缀；多出来的部分**全是数字**才拒绝 |
| 语言 | 从字幕名比视频名多出来的整词认（`chs` / `zh-Hans` / `简中` / `eng`…） |
| 签名 | 「外挂」+ 语言标签（`中文 · 简体`、`英语`、`强制`…）；认不出语言写「外挂」 |

名字配对举例：`Movie.2024.srt` 配得上 `Movie.2024.1080p.mkv`；
`E01.srt` **不配** `E010.mkv`（多出来的 `0` 全是数字）；`Movie.2025.srt`
不配 `Movie.2024.1080p.mkv`。

外挂字幕必须在文件真正加载之后 `sub-add`（macOS `@file-loaded` 事件、
Windows 观察 mpv 的 `path` 属性）：`loadfile` 之后立即加会被静默丢掉。
加完再查一次 `track-list`，按 `external-filename` 找到对应轨，用文件名认出的
语言 / 标题补上 mpv 猜不出的部分。字幕偏好（记住的「第 N 张字幕」）要等
外挂轨全部到齐再套用，否则会把外挂偏好套到内嵌轨上。

## 4. 进度和记录

本地源没有服务器可回写，进度落
`<dataDir>/local-library-progress-<源 id>.json`（Windows `%LOCALAPPDATA%\dvplayer`，
macOS `~/Library/Application Support/DvPlayer`；每个本地源一个文件，多目录源
之间不会互相覆盖）。

**注意文件名**：侧栏直接打开原盘的续播点用的是 `local-progress.json`
（`LocalProgressStore` / `LocalProgress.cs`，结构是 `{ 条目 id: {...} }`），
这里的文件是 `local-library-progress-*.json`、多一层 `items` 且带标题、季集号，
两者不能混用一个文件。

有了进度文件，「记录 → 观看」里会自然出现本地条目（剧会显示
「剧名 · 第 N 集」），点进去按条目 id 续播。

### 4.1 扫描缓存

整棵目录扫一遍在 NAS 上要好几秒，冷启动不该每次都等。扫描结果存
`<dataDir>/local-library-index-<源 id>.json`，登录时先对每个根算一个**内容签名**：
只 `readdir` + 取元数据，不读文件内容，BDMV 里几千个 m2ts 也不展开。

- 签名一致：直接复用上次的索引，不重扫；
- 增删 / 改名 / 同名替换文件和目录都会让签名变，自动重扫并写回；
- `.nfo` 改了内容也会变（文件 mtime 进了签名）；只有「内容变了但 mtime
  被刻意保留」这种极端情况认不出来，删掉上面那个索引缓存文件再进一次源即可；
- 单文件根（路径直接填一个 ISO / 视频文件）**不缓存**：它的刮削信息在同目录
  的 NFO / 海报里，只签这个文件覆盖不到，而它自己的扫描本来就很快；
- 进度和缓存都写在数据目录里，写它们不算「目录变了」；
- 缓存里带核心版本，升级核心后第一次登录会自动重扫一次。

## 5. 自检

核心自带一个只看扫描结果的命令行：

```bash
cd core
~/.cargo/bin/cargo run -p dvplayer-media --example local -- /path/to/dir
```

打印库、条目、季集和 `play_source` 的 URL / `disc` 标志，不启动界面。

端上自检：本地源的条目和服务器条目一样，用 `DVPLAYER_DETAIL` /
`DVPLAYER_PLAY`（macOS）、`--play`（Windows）指定
`<源 id>:f/<相对路径>` 或 `<源 id>:d/<目录>` 即可。

文件协议源（SMB / NFS / WebDAV）挂载以后也是本地目录，同样用上面的命令：

```bash
DVPLAYER_PLAY='smb-1:f/某部电影/某部电影.mkv' \
DVPLAYER_PLAY_SECONDS=10 \
apps/macos/DvPlayer/build/DV Player.app/Contents/MacOS/DV Player
```

## 6. 文件协议源（SMB / NFS / WebDAV）

最初定的协议类型在同一个「添加」表单里：类型选 SMB / NFS / WebDAV，
填共享地址（可带账号密码）。

做法是**让系统先挂载，再把挂载后的本地路径交给核心**（核心看到的仍是
`kind=local`）：

| 平台 | SMB | NFS | WebDAV |
| --- | --- | --- | --- |
| macOS | `mount_smbfs`，挂到 `~/Library/Caches/DvPlayer/mounts/<源 id>` | `mount -t nfs -o vers=3,resvport,nolocks,soft` | `mount_webdav` |
| Windows | `WNetAddConnection2`（mpr.dll），直接用 `\\host\share` | `mount -o anon` 到盘符 | `net use` 到盘符 |

地址写法：

- `smb://192.168.1.10/影视`、`//192.168.1.10/影视`、`\\192.168.1.10\影视`；
- `nfs://192.168.1.10:/volume1/media`；
- `https://192.168.1.10:5006/dav`。

SMB / WebDAV 的账号密码可以填在表单里，也可以随地址一起写（地址里的账号密码会做百分号解码）；NFS 一般匿名，账号密码留空。

为什么不把 SMB 客户端编进核心：随包 mpv 没有 libsmbclient，核心能列目录也
打不开 `smb://`。挂载以后扫描、播放、ISO 原盘都只认本地路径，和本地文件夹
源完全一样（§2–§4 全部适用）。

Windows 的 NFS / WebDAV 依赖系统组件：NFS 需要在「启用或关闭 Windows 功能」
里装「NFS 客户端」，WebDAV 需要启动「WebClient」服务；缺组件时表单直接回
对应提示。SMB 不需要额外组件。

> 实测：macOS 上 `smb://<账号>@<nas-ip>/影视` 挂载后列出 12 个条目
> （剧 3 部、电影 9 部，含 ISO），普通视频与 UHD 原盘都能从条目起播。
> 扫描一个 12 项、其中一部 579 集的共享约 7–8 秒：顶层目录并发，且用
> `readdir` 自带的类型，不再每个文件 `stat` 一次。
>
> Windows 侧已完成编译与界面回归：类型行、SMB / NFS / WebDAV 三种表单、
> 失败回显都验证过（SMB 报「找不到网络名」；NFS 先探 `mount` 命令，直接提示
> 装「NFS 客户端」；WebDAV 报 `net use` 的系统错误并提示 WebClient 服务）。
> 测试机的网段连不到 NAS，所以「Windows 成功挂载 SMB」还差一次有 NAS 的机器实测。
