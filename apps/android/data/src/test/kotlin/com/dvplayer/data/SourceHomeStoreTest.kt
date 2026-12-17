package com.dvplayer.data

import com.dvplayer.core.MediaItem
import com.dvplayer.core.PlayRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [SourceHomeStore]：源首页首屏磁盘快照的落盘与失效。
 *
 * 口径与 [LastPlayedStoreTest] 一致：缺文件 / 坏文件都当「没有缓存」，
 * 整份覆盖写、临时文件不残留、删源即删快照。
 */
class SourceHomeStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun store(dir: File = folder.root) = SourceHomeStore(dir)

    private fun item(id: String, lib: String = "lib-1") = MediaItem(
        id = id,
        title = "条目 $id",
        kind = "movie",
        sourceId = "src-1",
        posterPath = "poster/$id.jpg",
    )

    private fun record(id: String) = PlayRecord(
        itemId = id,
        title = "记录 $id",
        sourceId = "src-1",
        positionSeconds = 120,
        durationSeconds = 600,
        lastPlayed = 1_734_000_000L,
    )

    private fun snapshot(libIds: List<String> = listOf("lib-1")) = SourceHomeSnapshot(
        libIds = libIds,
        rows = mapOf(
            "lib-1" to listOf(item("a"), item("b")),
            "lib-2" to listOf(item("c")),
        ),
        candidates = listOf(item("a"), item("b"), item("c")),
        watches = listOf(record("a")),
        savedAt = 42L,
    )

    @Test
    fun `missing snapshot loads null`() {
        assertNull(store().load("src-1"))
    }

    @Test
    fun `save then load round-trips`() {
        val snap = snapshot()
        store().save("src-1", snap)
        assertEquals(snap, store().load("src-1"))
    }

    @Test
    fun `save overwrites the whole snapshot`() {
        val dir = folder.root
        store(dir).save("src-1", snapshot())
        val replaced = snapshot(libIds = listOf("lib-9")).copy(rows = emptyMap())
        store(dir).save("src-1", replaced)
        // 整份覆盖：旧的行不能留残留。
        assertEquals(replaced, store(dir).load("src-1"))
        // 临时文件不能留在目录里。
        assertTrue(dir.listFiles { f -> f.name.endsWith(".tmp") }!!.isEmpty())
    }

    @Test
    fun `corrupt snapshot loads null and is rebuilt by save`() {
        val dir = folder.root
        File(dir, "dv_home_src-1.json").writeText("{not json")
        val broken = store(dir)
        assertNull(broken.load("src-1"))
        // 坏文件不抛、当没有缓存；下次成功刷新直接覆盖重建。
        val snap = snapshot()
        broken.save("src-1", snap)
        assertEquals(snap, broken.load("src-1"))
    }

    @Test
    fun `remove deletes the snapshot`() {
        val dir = folder.root
        store(dir).save("src-1", snapshot())
        store(dir).remove("src-1")
        assertNull(store(dir).load("src-1"))
        // 删不存在的源也不炸。
        store(dir).remove("never-existed")
    }

    @Test
    fun `sources are kept in separate files`() {
        val dir = folder.root
        val snap1 = snapshot()
        val snap2 = snapshot().copy(candidates = emptyList())
        store(dir).save("src-1", snap1)
        store(dir).save("src-2", snap2)
        // 单源刷新只动自己那份：删 src-1 不影响 src-2。
        store(dir).remove("src-1")
        assertNull(store(dir).load("src-1"))
        assertEquals(snap2, store(dir).load("src-2"))
    }
}