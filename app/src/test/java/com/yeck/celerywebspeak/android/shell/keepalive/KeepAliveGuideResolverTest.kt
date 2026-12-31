package com.yeck.celerywebspeak.android.shell.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保活引导解析器的高层接缝测试。
 *
 * 只验证纯 JVM 决策：厂商识别、候选 Intent 规格的选择与兜底。
 * 不伪造 Android OS 的 resolveActivity / 厂商 ROM 行为：
 * 可解析性由测试注入的回调决定，真实的 PackageManager 判定由 Android 适配器负责。
 */
class KeepAliveGuideResolverTest {

    @Test
    fun `five vendor camps and their sub-brands normalize to the expected vendor`() {
        val cases = mapOf(
            "Xiaomi" to KeepAliveVendor.XIAOMI,
            "Redmi" to KeepAliveVendor.XIAOMI,
            "POCO" to KeepAliveVendor.XIAOMI,
            "HUAWEI" to KeepAliveVendor.HUAWEI,
            "HONOR" to KeepAliveVendor.HUAWEI,
            "Honor" to KeepAliveVendor.HUAWEI,
            "OPPO" to KeepAliveVendor.OPPO,
            "OnePlus" to KeepAliveVendor.OPPO,
            "realme" to KeepAliveVendor.OPPO,
            "vivo" to KeepAliveVendor.VIVO,
            "iQOO" to KeepAliveVendor.VIVO,
            "samsung" to KeepAliveVendor.SAMSUNG,
            "SAMSUNG" to KeepAliveVendor.SAMSUNG
        )

        cases.forEach { (manufacturer, vendor) ->
            assertEquals(manufacturer, vendor, keepAliveVendorFor(manufacturer))
        }
        listOf("Google", "Fairphone", "Nothing", "").forEach { manufacturer ->
            assertNull(manufacturer, keepAliveVendorFor(manufacturer))
        }
    }

    @Test
    fun `every vendor gets its own card, candidates, steps and recent-tasks lock tip`() {
        vendorManufacturers().forEach { (vendor, manufacturer) ->
            val guide = resolveKeepAliveGuide(manufacturer, isIgnoringBatteryOptimizations = false) { false }

            assertEquals(manufacturer, vendor, guide.vendor)
            val vendorGuide = guide.vendorGuide
            assertNotNull(manufacturer, vendorGuide)
            assertEquals(manufacturer, vendor, vendorGuide!!.vendor)
            assertTrue(manufacturer, vendorGuide.steps.isNotEmpty())
            assertTrue(manufacturer, vendorGuide.candidates.isNotEmpty())
            assertNotNull(manufacturer, guide.recentTasksLockTip)
        }
    }

    @Test
    fun `first resolvable candidate wins and candidates are probed in order`() {
        vendorManufacturers().forEach { (_, manufacturer) ->
            val guide = resolveKeepAliveGuide(manufacturer, false) { false }
            val candidates = guide.vendorGuide!!.candidates
            assertTrue(candidates.size > 1)
            val target = candidates.last()
            val probed = mutableListOf<KeepAliveIntentSpec>()

            val result = resolveKeepAliveGuide(manufacturer, false) { spec ->
                probed += spec
                spec == target
            }

            val action = result.vendorAction
            assertTrue(manufacturer, action is KeepAliveVendorAction.Launch)
            assertEquals(manufacturer, target, (action as KeepAliveVendorAction.Launch).spec)
            assertEquals(manufacturer, candidates.takeWhile { it != target } + target, probed)
        }
    }

    @Test
    fun `first candidate is chosen when every candidate resolves`() {
        val manufacturer = "Xiaomi"
        val candidates = resolveKeepAliveGuide(manufacturer, false) { false }
            .vendorGuide!!.candidates

        val result = resolveKeepAliveGuide(manufacturer, false) { true }

        assertEquals(
            candidates.first(),
            (result.vendorAction as KeepAliveVendorAction.Launch).spec
        )
    }

    @Test
    fun `all candidates unresolvable falls back to app details`() {
        vendorManufacturers().forEach { (vendor, manufacturer) ->
            val guide = resolveKeepAliveGuide(manufacturer, false) { false }

            assertEquals(manufacturer, vendor, guide.vendor)
            assertEquals(manufacturer, KeepAliveVendorAction.OpenAppDetails, guide.vendorAction)
        }
    }

    @Test
    fun `a failing resolvability probe is treated as unresolvable`() {
        val guide = resolveKeepAliveGuide("HUAWEI", false) { throw IllegalStateException("boom") }

        assertEquals(KeepAliveVendorAction.OpenAppDetails, guide.vendorAction)
    }

    @Test
    fun `unknown or native Android gets only the generic guide`() {
        listOf("Google", "unknown", "").forEach { manufacturer ->
            var probeCalls = 0
            val guide = resolveKeepAliveGuide(manufacturer, isIgnoringBatteryOptimizations = false) {
                probeCalls++
                true
            }

            assertNull(manufacturer, guide.vendor)
            assertNull(manufacturer, guide.vendorGuide)
            assertNull(manufacturer, guide.vendorAction)
            assertNull(manufacturer, guide.recentTasksLockTip)
            assertNotNull(manufacturer, guide.genericHint)
            assertEquals(manufacturer, 0, probeCalls)
            assertNotNull(manufacturer, guide.batteryOptimization)
        }
    }

    @Test
    fun `battery optimization state drives the status copy and action availability`() {
        val notExempt = resolveKeepAliveGuide("Google", false) { true }.batteryOptimization
        assertFalse(notExempt.ignoringBatteryOptimizations)
        assertTrue(notExempt.status.isNotBlank())
        assertNotNull(notExempt.actionLabel)

        val exempt = resolveKeepAliveGuide("Google", true) { true }.batteryOptimization
        assertTrue(exempt.ignoringBatteryOptimizations)
        assertTrue(exempt.status.isNotBlank())
        assertNull(exempt.actionLabel)
    }

    private fun vendorManufacturers(): List<Pair<KeepAliveVendor, String>> = listOf(
        KeepAliveVendor.XIAOMI to "Xiaomi",
        KeepAliveVendor.HUAWEI to "HONOR",
        KeepAliveVendor.OPPO to "OnePlus",
        KeepAliveVendor.VIVO to "iQOO",
        KeepAliveVendor.SAMSUNG to "samsung"
    )
}
