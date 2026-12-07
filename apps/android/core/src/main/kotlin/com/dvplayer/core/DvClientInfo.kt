package com.dvplayer.core

import android.content.Context

/**
 * 把「设备名 / 应用版本」交给共享核心，供 Emby / Jellyfin 的认证头用。
 *
 * 核心编译期只知道平台（设备名的兜底），应用版本只有 App 自己知道；手机 / TV 又共用
 * 同一份 `.so`，构建期分不开，所以走运行时注入。各端在创建任何媒体源之前调一次
 * [init]；版本号从安装包现读，保证和实际装的那份一致。
 */
object DvClientInfo {

    /** [context] 所在包的安装版本；读不到回空串（核心用编译期兜底）。 */
    fun installedVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()

    /** 注入客户端标识：[device] 固定传平台名，版本从安装包读。 */
    fun init(context: Context, device: String) {
        // jniLibs 里的 .so 是手动重编的产物；旧 .so 没有这个符号时会抛
        // UnsatisfiedLinkError。不能让它崩启动：退到编译期兜底即可（设备名仍
        // 由 cfg! 给对，只是版本回核心版）。和 Windows 端捕获 EntryPointNotFound 同义。
        runCatching { Native.setClientInfo(device, installedVersion(context)) }
    }
}
