package com.dailyscore.app

import com.dailyscore.app.planner.PlannerBridge
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** 公开版：空白数据，每天生成的计划都是空的（与 iOS 版 PlannerBridgeTests 对应） */
class PlannerBridgeTest {
    private fun asset(name: String) = File("src/main/assets/$name").readText()
    private val bridge get() = PlannerBridge(asset("planner-core.js"), asset("planner_snapshot.json"), asset("tracks.json"))

    @Test fun emptyDataGivesEmptyPlan() {
        for (d in listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 6), LocalDate.of(2027, 3, 1))) {
            assertTrue(bridge.dayPlan(d).items.isEmpty())
        }
    }
}
