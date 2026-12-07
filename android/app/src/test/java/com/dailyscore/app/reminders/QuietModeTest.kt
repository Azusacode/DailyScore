package com.dailyscore.app.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** 应用内免打扰的时段计算（对应 iOS QuietModeTests）。 */
class QuietModeTest {
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)

    @Test
    fun `start, stop and auto end`() {
        val now = at(7, 10)
        var list = QuietMode.startingNow(emptyList(), at(7, 12), now)
        assertEquals(1, list.size)
        assertTrue(QuietMode.isQuiet(at(7, 11, 59), list))
        assertFalse(QuietMode.isQuiet(at(7, 12), list)) // 到时间自动结束
        assertEquals(at(7, 12), QuietMode.quietUntil(now, list))

        // 再开一次是替换
        list = QuietMode.startingNow(list, at(7, 11), now)
        assertEquals(1, list.size)
        assertEquals(at(7, 11), list[0].end)

        // 最多 24 小时
        assertEquals(at(8, 10), QuietMode.startingNow(emptyList(), at(9, 10), now)[0].end)

        // 结束：正在生效的去掉，以后的保留
        val later = QuietWindow("item:x", at(7, 15), at(7, 17), "面试")
        list = QuietMode.stopping(list + later, at(7, 10, 30))
        assertEquals(listOf(later), list)
        assertNull(QuietMode.quietUntil(at(7, 10, 30), list))
        assertTrue(QuietMode.pruned(list, at(7, 18)).isEmpty())
    }

    @Test
    fun `chained windows end at the last one`() {
        val a = QuietWindow("manual", at(7, 9), at(7, 10), "手动开启")
        val b = QuietWindow("item:exam", at(7, 9, 50), at(7, 12), "考试")
        assertEquals(at(7, 12), QuietMode.quietUntil(at(7, 9, 30), listOf(a, b)))
    }

    @Test
    fun `item window toggles`() {
        val now = at(7, 8)
        assertNull(QuietMode.itemWindow("a", "随时", null, null, now))
        assertNull(QuietMode.itemWindow("a", "已结束", at(7, 6), at(7, 7), now))
        val window = QuietMode.itemWindow("c:exam", "期末考试", at(7, 13), at(7, 15), now)!!
        assertEquals("item:c:exam", window.id)
        assertTrue(window.isItem)
        var list = QuietMode.toggling(emptyList(), window, now)
        assertEquals(listOf(window), list)
        list = QuietMode.toggling(list, window, now)
        assertTrue(list.isEmpty())
    }

    @Test
    fun `presets and picked end time`() {
        assertEquals(listOf("1 小时", "2 小时", "3 小时", "到今天结束"), QuietMode.presets(at(7, 10)).map { it.title })
        assertEquals(listOf("1 小时", "2 小时", "3 小时"), QuietMode.presets(at(7, 22)).map { it.title })
        assertEquals(at(8, 0), QuietMode.presets(at(7, 10)).last().end)
        assertEquals(at(7, 11, 30), QuietMode.endAt(11, 30, at(7, 10)))
        assertEquals(at(8, 9), QuietMode.endAt(9, 0, at(7, 10))) // 比现在早 → 明天
    }

    @Test
    fun `encode and decode round trip`() {
        val zone = ZoneId.of("Asia/Tokyo")
        val list = listOf(
            QuietWindow("manual", at(7, 10), at(7, 12), "手动开启"),
            QuietWindow("item:t:iw:3", at(8, 13), at(8, 15), "期末\t考试"),
        )
        val decoded = QuietMode.decode(QuietMode.encode(list, zone), zone)
        assertEquals(2, decoded.size)
        assertEquals(list[0], decoded[0])
        assertEquals("期末 考试", decoded[1].title)
        assertEquals(at(8, 15), decoded[1].end)
        assertTrue(QuietMode.decode("坏数据", zone).isEmpty())
        assertTrue(QuietMode.decode(null, zone).isEmpty())
    }
}
