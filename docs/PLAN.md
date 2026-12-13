# DVPlayer 项目计划（历史注记）

> 状态：M0 / M1（Windows Alpha）/ M3（macOS）已完成，桌面端已发布 0.1.9；
> M2（Android / TV）手机端可用、已出侧载版 0.1.7，TV 界面未做。
> 本文是计划与里程碑的历史注记；能力矩阵现态见 [DECODE.md](DECODE.md)，
> 各端实现见 [M2-ANDROID.md](M2-ANDROID.md)、[M2-MACOS.md](M2-MACOS.md)、
> [M2-WINDOWS.md](M2-WINDOWS.md)，构建见 [BUILD-WINDOWS.md](BUILD-WINDOWS.md)。

## 1. 目标

做一个跨 macOS、Windows、Android、Android TV 的原生播放器，三条并列主线：

1. **格式覆盖**——HEVC / H.264 / AV1 / VP9、Dolby Vision（P5 / P7 / P8）、
   HDR10 / HDR10+ / HLG、DTS-HD / TrueHD / Atmos 直通、PGS / ASS 字幕。
   设备做不到的要**明确降级并说明**，不能黑屏、花屏或假装支持。
2. **资源库整合**——飞牛、Emby、Jellyfin、Plex，以及 SMB / NFS / WebDAV 目录，
   统一接入、统一浏览、统一播放。新增一种源只写一个适配器，界面不动（ADR-0008）。
3. **聚合搜索与统一进度**——一次搜索覆盖所有已接入的源，播放记录与续播点合并展示，
   同一部片在多个源里出现时按规则去重、选最优的一路播。

非目标（v1）：Linux、iOS、DV 编码 / 制作、服务端转码、跨端媒体库同步（推迟到 M4）。

## 2. 里程碑

| 里程碑 | 范围 | 状态 |
| --- | --- | --- |
| M0 技术验证 | FEL 重建 / Windows `wid` / macOS render API / 解码与蓝光 | **完成**（[M0.md](M0.md)） |
| M1 Windows Alpha | 多源接入、聚合搜索、播放与续播、打包、更新检查 | **已发布 0.1.9**（[M1.md](M1.md)）；剩 Jellyfin 12.x 真机与 Plex |
| M2 Android / TV | 双壳、双内核、原盘、VFS、TV 焦点 | 手机端可用、侧载版 0.1.7；TV 界面未做（[M2-ANDROID.md](M2-ANDROID.md)） |
| M3 macOS | 进程内 libmpv + render API、DV / HDR10 或 SDR 回退、签名公证 | **已发布 0.1.9**（[M2-MACOS.md](M2-MACOS.md)）；签名 / 公证、HDR 真屏目视待做 |
| M4 共性层 | 跨端播放记录同步、元数据缓存 | 本机跨源续播与 Trakt playback 读取已完成；跨端合并未做 |

剩余的外部条件缺口（缺设备 / 凭据 / 样片）：Jellyfin 12.x 实例、HDR 显示器、
AVR（直通听感）、PGS / AV1 样片、蓝光原盘样片、Android DV 真机与 TV 盒子。
格式验证命令与矩阵见 [DECODE.md](DECODE.md)。

## 3. 关键决策

决策全文见 `docs/adr/`：

| 编号 | 决策 |
| --- | --- |
| ADR-0001 | 桌面嵌入：mpv 自管窗口，零 fork |
| ADR-0002 | Windows 壳：.NET 10 + WPF + WPF-UI |
| ADR-0003 | macOS v1：render API + HDR10，不含 DV（已被 ADR-0011 取代） |
| ADR-0004 | Android：Media3 主 + libass NDK（部分被 ADR-0014 取代） |
| ADR-0005 | 徽标：DV P7 (FEL/MEL) 明确区分 |
| ADR-0007 | 正式壳是媒体库聚合客户端（M0 壳只做验证） |
| ADR-0008 | 共享媒体库核心：Rust + C ABI，四端复用 |
| ADR-0009 | Windows 改用 mpv 子进程 + JSON IPC（修正 ADR-0001 的备选判断） |
| ADR-0011 | macOS 改用进程内 libmpv + render API + 单窗口（取代 ADR-0003，拿到 DV） |
| ADR-0012 | Windows 加一条进程内 libmpv 后端（保留子进程为默认） |
| ADR-0013 | Android 拆两个壳，共享一套核心 |
| ADR-0014 | Android 双内核：默认 mpv，按设备能力兜底 |
| ADR-0015 | Android 存储：Kotlin VFS + 核心虚拟源 |

关键约束：桌面端**零 fork**，不维护 libmpv 私有补丁；mpv pin 到 `1eb941f`
（gpu-next 的 DV/FEL 依赖该版本），升级后跑 `fel-ab.sh` 回归；依赖版本钉在
`deps/pins.env`，vendored 构建不依赖系统库。

## 4. 相关

- 架构与聚合规则：[ARCHITECTURE.md](ARCHITECTURE.md)
- 界面规范：[UI-DESIGN.md](UI-DESIGN.md)
- 目录结构：见根 [README.md](../README.md)
