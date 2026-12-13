package com.dvplayer.data

import com.dvplayer.core.PlayRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [LastPlayedStore] / [aggregateLastPlayed]：首页「最后播放」磁盘快照的落盘与聚合。 */
class LastPlayedStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun store(name: String = "dv_last_played.json") =
        LastPlayedStore(File(folder.root, name))

    @Test
    fun `missing file loads empty`() {
        assertEquals(emptyMap<String, Long>(), store().load())
    }

    @Test
    fun `save then load round-trips`() {
        val snapshot = mapOf("emby-1" to 1_734_000_000_000L, "fnos-2" to 42L)
        store().save(snapshot)
        assertEquals(snapshot, store().load())
    }

    @Test
    fun `save overwrites the whole snapshot`() {
        val file = File(folder.root, "snap.json")
        LastPlayedStore(file).save(mapOf("a" to 1L, "b" to 2L))
        LastPlayedStore(file).save(mapOf("b" to 9L))
        // 整表覆盖：删掉的源不能留残留。
        assertEquals(mapOf("b" to 9L), LastPlayedStore(file).load())
        // 临时文件不能留在目录里。
        assertTrue(file.parentFile!!.listFiles { f -> f.name.endsWith(".tmp") }!!.isEmpty())
    }

    @Test
    fun `corrupt file loads empty and is rebuilt by save`() {
        val file = File(folder.root, "snap.json")
        file.writeText("{not json")
        assertEquals(emptyMap<String, Long>(), LastPlayedStore(file).load())
        LastPlayedStore(file).save(mapOf("a" to 5L))
        assertEquals(mapOf("a" to 5L), LastPlayedStore(file).load())
    }

    @Test
    fun `aggregate takes the latest record per source in millis`() {
        fun rec(source: String, played: Long?) = PlayRecord(
            itemId = "$source:i",
            title = "t",
            sourceId = source,
            lastPlayed = played,
        )
        val records = listOf(
            rec("a", 100L),
            rec("a", 300L),   // 同源取最新
            rec("b", 200L),
            rec("c", null),   // 没时间的跳过
            rec("d", 0L),     // 非正数跳过
        )
        // 核心给的是秒，落盘/展示用毫秒。
        assertEquals(
            mapOf("a" to 300_000L, "b" to 200_000L),
            aggregateLastPlayed(records),
        )
        assertEquals(emptyMap<String, Long>(), aggregateLastPlayed(emptyList()))
    }
}
