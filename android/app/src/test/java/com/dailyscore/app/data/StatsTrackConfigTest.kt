package com.dailyscore.app.data

import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StatsTrackConfigTest {
    private val sampleTracksJson = """
        {
          "tracks": [
            {"id": "dk", "name": "资格考试"},
            {"id": "ip", "name": "英语阅读"},
            {"id": "iw", "name": "英语单词"}
          ]
        }
    """.trimIndent()

    @Test
    fun `availableBuiltInTracks lists tracks from json plus my`() {
        val list = StatsTrackConfig.availableBuiltInTracks(sampleTracksJson)
        assertEquals(listOf("dk", "ip", "iw", "my"), list.map { it.first })
    }

    @Test
    fun `serialize and parse roundtrips config`() {
        val original = TrackDisplayConfig(
            enabledBuiltIn = setOf("dk", "my"),
            customRules = listOf(
                CustomTrackRule(
                    id = "c1",
                    name = "物理",
                    keywords = listOf("电磁", "力学"),
                    colorHex = 0xFF30A46CL,
                ),
            ),
        )
        val parsed = StatsTrackConfig.parse(StatsTrackConfig.serialize(original), setOf("dk", "ip", "iw", "my"))
        assertEquals(original, parsed)
    }

    @Test
    fun `computeStats matches custom keywords and ignores unincluded or notice items`() {
        val available = StatsTrackConfig.availableBuiltInTracks(sampleTracksJson)
        val config = TrackDisplayConfig(
            enabledBuiltIn = setOf("dk", "ip"),
            customRules = listOf(
                CustomTrackRule(id = "c1", name = "电磁专项", keywords = listOf("电磁"), colorHex = 0xFF3B82F6L),
            ),
        )
        val items = listOf(
            item("静电磁界", ItemKind.StudyTask, "dk", ItemStatus.Done, included = true),
            item("电力计算", ItemKind.StudyTask, "dk", ItemStatus.Pending, included = true),
            item("不计入电磁", ItemKind.StudyTask, "dk", ItemStatus.Done, included = false),
            item("提示电磁", ItemKind.Notice, null, ItemStatus.Pending, included = true),
        )
        val stats = StatsTrackConfig.computeStats(items, available, config)
        assertEquals(3, stats.size)
        // dk: 1 done / 2 total
        assertEquals(1, stats[0].done)
        assertEquals(2, stats[0].total)
        // ip: 0 / 0 (shows —)
        assertEquals(0, stats[1].total)
        // custom: 1 done / 1 total
        assertEquals(1, stats[2].done)
        assertEquals(1, stats[2].total)
    }

    private fun item(
        title: String,
        kind: ItemKind,
        track: String?,
        status: ItemStatus,
        included: Boolean,
    ) = PlannedItemEntity(
        dayDate = "2026-12-04",
        itemId = "u:$title",
        title = title,
        kindRaw = kind.raw,
        placeRaw = "any",
        weight = if (kind == ItemKind.Notice) 0.0 else 3.0,
        track = track,
        included = included,
        statusRaw = status.raw,
    )
}
