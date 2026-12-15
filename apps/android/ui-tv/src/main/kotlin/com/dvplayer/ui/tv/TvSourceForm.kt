package com.dvplayer.ui.tv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.dvplayer.core.SourceConfig
import com.dvplayer.data.SourceAddress
import com.dvplayer.data.friendlyError
import java.io.File
import java.util.UUID

/**
 * TV 源管理：添加 / 编辑表单、源动作菜单、删除确认与类型弹层。
 *
 * 口径对齐手机侧 AddSourceSheet（字段、校验、按钮文案、错误文案都走
 * :data 的同一套 [SourceAddress] / [friendlyError]），交互按 TV 的 DPAD
 * 约定重做：所有输入走 [TvKeyboard]（不拉 IME）、焦点环 2dp 主色永不隐藏、
 * 弹层 BACK 先收自己再收外层。
 *
 * 类型是手机侧 SourceKindCatalog 的 TV 子集：Plex 授权登录、网盘扫码在
 * TV 上做不了（没浏览器 / 没法扫码），IPTV 没有 TV 屏；Plex 在 TV 降级为
 * 手填地址 + 令牌。SMB / NFS / WebDAV 三端都还没有挂载流程。
 */

/** TV 可添加的源类型；id 与核心适配器 / [SourceConfig.kind] 一致。 */
internal object TvSourceKinds {
    /** 弹层里的顺序：媒体服务器在前、本地文件夹在后。 */
    val ids = listOf("fnos", "emby", "jellyfin", "plex", "local", "strm")

    fun isLocal(kind: String): Boolean = kind == "local" || kind == "strm"

    /** 名称可留空：登录后核心会回报服务器真名（同手机侧 usesServerName）。 */
    fun usesServerName(kind: String): Boolean =
        kind == "plex" || kind == "emby" || kind == "jellyfin"
}

/** 表单里一个可编辑字段：决定键盘符号层、中文层、掩码与提交时的过滤。 */
internal enum class TvSourceField(
    val label: String,
    val secret: Boolean = false,
    /** 端口只要数字，不开符号层，少按一个键。 */
    val symbols: Boolean = true,
    /** 中文字段开屏上拼音候选层：源名称要能输中文，地址 / 账号类保持英文键盘。 */
    val chinese: Boolean = false,
) {
    Name("名称", chinese = true),
    Dir("目录"),
    Host("服务器地址"),
    Port("端口", symbols = false),
    User("用户名"),
    Password("密码", secret = true),
    Proxy("HTTP 代理（可选）"),
}

// ------------------------------------------------------------------ 本地源口径

/**
 * TV 端本地源可读目录：应用私有目录一定可用；外部私有目录只在设备有
 * 共享存储时存在。表单里作为提示与快速填入项——TV 沙箱读不到手机侧
 * 路径，填了也连不上，不如把能用的直接给出来。
 */
fun tvReadableDirs(context: Context): List<String> = buildList {
    add(context.filesDir.absolutePath)
    context.getExternalFilesDir(null)?.absolutePath?.let { add(it) }
}.distinct()

/**
 * 本地目录的保存前校验：null = 可用，否则一句说清缘由的报错。
 *
 * TV 上本地源能不能用只取决于应用进程读不读得到这个路径（核心在进程内
 * 直接扫文件系统）：不存在 / 无权限都在保存时就拦住并说明原因，不做
 * 「保存了再连失败」的假失败。文案里的「可读目录」指 [tvReadableDirs]。
 */
fun checkLocalDir(path: String): String? {
    val text = path.trim()
    if (text.isEmpty()) return "目录不能为空"
    if (!text.startsWith("/")) return "目录需为以 / 开头的绝对路径"
    val file = File(text)
    if (!file.exists()) {
        return "目录不存在：TV 端只能读应用私有目录与共享存储（见下方可读目录）"
    }
    if (!file.isDirectory || file.listFiles() == null) {
        return "目录不可读：TV 端只能读应用私有目录与共享存储"
    }
    return null
}

// ------------------------------------------------------------------ 表单目标与弹层组

/**
 * 本次提交该用的源 id：[savedId] 是本轮弹层会话里已落盘过的 id——
 * 测连失败留在弹层改完再提交时复用它，addSource 的 upsert 变更新，
 * 不会重复加出一条同配置的新源；[initialId] 是编辑目标的 id；
 * 两者都没有才是新增，生成新 id。
 */
internal fun submitSourceId(savedId: String?, initialId: String?): String =
    savedId ?: initialId ?: "s-" + UUID.randomUUID().toString().take(8)

/** 表单弹层的目标：[initial] 为空是新增，[presetKind] 是类型弹层选中的类型。 */
class TvSourceFormTarget(val initial: SourceConfig?, val presetKind: String?)

/**
 * 源管理弹层组的持有状态：类型弹层 / 表单 / 动作菜单 / 删除确认四件事。
 * 源列表页与设置页各 remember 一份，弹层本体由 [TvSourceManagerDialogs] 渲染。
 */
class TvSourceManager {
    // 弹层开关由本文件的 TvSourceManagerDialogs 直接读写（同一套状态机）。
    var kindPicker by mutableStateOf(false)
    var form by mutableStateOf<TvSourceFormTarget?>(null)
    var actionsFor by mutableStateOf<SourceConfig?>(null)
    var deleteTarget by mutableStateOf<SourceConfig?>(null)

    fun openAdd() {
        kindPicker = true
    }

    fun openEdit(cfg: SourceConfig) {
        actionsFor = null
        form = TvSourceFormTarget(cfg, null)
    }

    fun openActions(cfg: SourceConfig) {
        actionsFor = cfg
    }

    fun openDelete(cfg: SourceConfig) {
        actionsFor = null
        deleteTarget = cfg
    }

    fun closeAll() {
        kindPicker = false
        form = null
        actionsFor = null
        deleteTarget = null
    }
}
