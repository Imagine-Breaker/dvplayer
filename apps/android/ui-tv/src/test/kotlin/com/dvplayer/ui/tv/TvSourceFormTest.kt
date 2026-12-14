package com.dvplayer.ui.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 源管理纯逻辑的单测：本地目录校验（[checkLocalDir]）与 TV 可添加类型口径
 * （[TvSourceKinds]）。这两块决定表单里「保存前拦下什么、提示什么」，
 * 文案变化会被这里钉住。
 */
class TvSourceFormTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ------------------------------------------------------------ 本地目录校验

    @Test
    fun `空目录报不能为空`() {
        assertEquals("目录不能为空", checkLocalDir(""))
        assertEquals("目录不能为空", checkLocalDir("   "))
    }

    @Test
    fun `相对路径报需绝对路径`() {
        val error = checkLocalDir("Movies")
        assertTrue("应为：$error", error!!.startsWith("目录需为以 / 开头"))
    }

    @Test
    fun `不存在的路径报不存在并指向可读目录`() {
        val error = checkLocalDir("/definitely/not/here")
        assertTrue("应为：$error", error!!.startsWith("目录不存在"))
        assertTrue(error.contains("可读目录"))
    }

    @Test
    fun `可读目录通过校验`() {
        assertNull(checkLocalDir(tmp.root.absolutePath))
    }

    @Test
    fun `文件不是目录报不可读`() {
        val file = tmp.newFile("movies.txt")
        val error = checkLocalDir(file.absolutePath)
        assertTrue("应为：$error", error!!.startsWith("目录不可读"))
    }

    // ------------------------------------------------------------ 类型口径

    @Test
    fun `本地类类型包含 local 与 strm`() {
        assertTrue(TvSourceKinds.isLocal("local"))
        assertTrue(TvSourceKinds.isLocal("strm"))
        assertTrue(!TvSourceKinds.isLocal("emby"))
        assertTrue(!TvSourceKinds.isLocal("fnos"))
    }

    @Test
    fun `服务器类型名称可留空`() {
        assertTrue(TvSourceKinds.usesServerName("emby"))
        assertTrue(TvSourceKinds.usesServerName("jellyfin"))
        assertTrue(TvSourceKinds.usesServerName("plex"))
        // fnos 登录后核心不回报服务器名，名称必填。
        assertTrue(!TvSourceKinds.usesServerName("fnos"))
        assertTrue(!TvSourceKinds.usesServerName("local"))
    }

    @Test
    fun `可添加类型是手机目录的 TV 子集`() {
        // Plex 授权登录、网盘扫码在 TV 上做不了，IPTV 没有 TV 屏；
        // 这个集合变了要重新对齐交付说明。
        assertEquals(
            listOf("fnos", "emby", "jellyfin", "plex", "local", "strm"),
            TvSourceKinds.ids,
        )
    }

    // ------------------------------------------------------------ 提交 id 复用

    @Test
    fun `测连失败后再提交复用已落盘的 id`() {
        // 评审 Medium：新增首提落盘成功后测连失败，再提交若重新生成 UUID，
        // upsert 会加出一条重复源；复用 savedId 才是更新。
        assertEquals("s-abc12345", submitSourceId("s-abc12345", null))
    }

    @Test
    fun `编辑时用目标源的 id`() {
        assertEquals("s-oldid01", submitSourceId(null, "s-oldid01"))
    }

    @Test
    fun `savedId 优先于 initialId`() {
        assertEquals("s-saved01", submitSourceId("s-saved01", "s-init01"))
    }

    @Test
    fun `首次新增生成 s- 前缀的 8 位新 id 且不重复`() {
        val a = submitSourceId(null, null)
        val b = submitSourceId(null, null)
        assertTrue("id 形态应为 s- + 8 位：$a", a.startsWith("s-") && a.length == 10)
        assertTrue("两次新增不应撞 id", a != b)
    }

    // ------------------------------------------------------------ 目录浏览器

    @Test
    fun `目录浏览只列非隐藏子目录并按名字排序`() {
        val base = tmp.newFolder("base")
        val b = base.resolve("Beta").apply { mkdirs() }
        val a = base.resolve("alpha").apply { mkdirs() }
        base.resolve(".hidden").apply { mkdirs() }
        base.resolve("notes.txt").apply { writeText("x") }
        val entries = tvFolderEntries(base)
        assertEquals(listOf(a, b), entries)
    }

    @Test
    fun `读不到的目录返回空表而不是抛错`() {
        val missing = tmp.root.toPath().resolve("definitely-not-here").toFile()
        assertTrue(tvFolderEntries(missing).isEmpty())
    }

    @Test
    fun `空目录返回空表`() {
        val empty = tmp.newFolder("empty")
        assertTrue(tvFolderEntries(empty).isEmpty())
    }
}