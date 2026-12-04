package com.dvplayer.app

/**
 * 弹幕（弹弹play）凭据：打包时由 `build.gradle.kts` 从本地密钥文件读出，
 * 写进 [BuildConfig]。仓库里、APK 源码里都不出现，用户也不用填。
 *
 * 开发构建没配凭据时为空串 → [isConfigured] 为 false，播放页安静关闭弹幕，
 * 不发请求也不报错（和桌面端开发构建一致）。
 */
object DanmakuCredential {
    val appId: String = BuildConfig.DANMAKU_APP_ID
    val appSecret: String = BuildConfig.DANMAKU_APP_SECRET

    val isConfigured: Boolean
        get() = appId.isNotBlank() && appSecret.isNotBlank()
}
