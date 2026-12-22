package herz.cronos.utility.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfLogicTest {
    private val cpu0Gov = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"
    private val cpu0Min = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq"
    private val cpu0Max = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_max_freq"
    private val cpu4Gov = "/sys/devices/system/cpu/cpu4/cpufreq/scaling_governor"
    private val cpu4Online = "/sys/devices/system/cpu/cpu4/online"
    private val devfreqDir = "/sys/class/devfreq/5000000.qcom,kgsl-3d0"
    private val kgslRoot = "/sys/class/kgsl/kgsl-3d0"

    @Test
    fun shellQuotingAndCommandsAreInjectionSafe() {
        assertEquals("'/sys/a'", PerfLogic.shellQuote("/sys/a"))
        assertEquals("'it'\\''s'", PerfLogic.shellQuote("it's"))
        assertEquals("cat '/sys/gov'", PerfLogic.readCmd("/sys/gov"))
        assertEquals(
            "printf %s 'performance' > '/sys/gov'",
            PerfLogic.writeCmd("/sys/gov", "performance"),
        )
    }

    @Test
    fun normalizesRawTemperatureScales() {
        assertEquals(45f, PerfLogic.normalizeTempC("45000")!!, 0.001f)
        assertEquals(45f, PerfLogic.normalizeTempC("450")!!, 0.001f)
        assertEquals(45f, PerfLogic.normalizeTempC("45")!!, 0.001f)
        assertNull(PerfLogic.normalizeTempC("0"))
        assertNull(PerfLogic.normalizeTempC("not-a-number"))
        assertNull(PerfLogic.normalizeTempC(null))
        assertNull(PerfLogic.normalizeTempC("500000"))
    }

    @Test
    fun parsesTripPointsWithinValidatedRange() {
        assertEquals(85, PerfLogic.parseTripC("85000")!!)
        assertEquals(85, PerfLogic.parseTripC("850")!!)
        assertEquals(85, PerfLogic.parseTripC("85")!!)
        assertNull(PerfLogic.parseTripC("30000"))
        assertNull(PerfLogic.parseTripC("250"))
        assertNull(PerfLogic.parseTripC(""))
        assertNull(PerfLogic.parseTripC(null))
    }

    @Test
    fun detectsSensorAndGpuTokens() {
        assertTrue(PerfLogic.isThermalSensorType("cpu-0-0"))
        assertTrue(PerfLogic.isThermalSensorType("mtktsGPU"))
        assertTrue(PerfLogic.isThermalSensorType("soc_thermal"))
        assertFalse(PerfLogic.isThermalSensorType("battery"))
        assertFalse(PerfLogic.isThermalSensorType("pmic"))
        assertTrue(PerfLogic.isGpuNodeName("/sys/class/devfreq/5000000.qcom,kgsl-3d0"))
        assertTrue(PerfLogic.isGpuNodeName("mali0"))
        assertFalse(PerfLogic.isGpuNodeName("/sys/class/devfreq/soc:bus"))
    }

    @Test
    fun resolvesThermalCeilingFromTripPointsAndManualClamp() {
        val auto = ThermalLimitSettings(ThermalLimitMode.Auto, 90)
        assertEquals(85, PerfLogic.ceilingFor(auto, listOf(110, 85, 95)))
        assertEquals(60, PerfLogic.ceilingFor(auto, listOf(45, 130)))
        assertEquals(PerfLogic.FALLBACK_CEILING_C, PerfLogic.ceilingFor(auto, emptyList()))

        assertEquals(70, PerfLogic.ceilingFor(ThermalLimitSettings(ThermalLimitMode.Manual, 70), listOf(85)))
        assertEquals(PerfLogic.MIN_CEILING_C, PerfLogic.ceilingFor(ThermalLimitSettings(ThermalLimitMode.Manual, 20), emptyList()))
        assertEquals(PerfLogic.MAX_CEILING_C, PerfLogic.ceilingFor(ThermalLimitSettings(ThermalLimitMode.Manual, 200), emptyList()))
    }

    @Test
    fun watchdogRevertsAtOrAboveCeiling() {
        assertFalse(PerfLogic.shouldRevert(null, 85))
        assertFalse(PerfLogic.shouldRevert(84.9f, 85))
        assertTrue(PerfLogic.shouldRevert(85f, 85))
        assertTrue(PerfLogic.shouldRevert(95f, 85))
    }

    @Test
    fun sessionDurationIsClampedAndNonNegative() {
        assertEquals(0L, PerfLogic.sessionDurationSeconds(0L, 10_000L))
        assertEquals(5L, PerfLogic.sessionDurationSeconds(10_000L, 15_999L))
        assertEquals(0L, PerfLogic.sessionDurationSeconds(20_000L, 10_000L))
    }

    @Test
    fun encodesAndDecodesProfilesAndLists() {
        assertEquals(setOf("a", "b", "c"), PerfLogic.decodeList(" a, b ,,c "))
        assertTrue(PerfLogic.decodeList(null).isEmpty())
        assertEquals("cpu_governor,fan_max", PerfLogic.encodeList(listOf("cpu_governor", "fan_max", "cpu_governor")))

        val features = setOf(TurboFeature.CpuGovernor, TurboFeature.ThermalDisable, TurboFeature.FanMax)
        assertEquals(features, PerfLogic.decodeFeatures(PerfLogic.encodeFeatures(features)))
        assertEquals(setOf(TurboFeature.CpuGovernor), PerfLogic.decodeFeatures("bogus,cpu_governor"))

        val options = setOf(SessionOption.PauseDownloads, SessionOption.Dnd)
        assertEquals(options, PerfLogic.decodeOptions(PerfLogic.encodeOptions(options)))
    }

    @Test
    fun parsesDeviceProbeInventory() {
        val rows = listOf(
            row(
                "CPU", "0", cpu0Gov, "1", "1", "schedutil", "schedutil performance powersave",
                cpu0Min, "1", "1", "1000000", cpu0Max, "1", "1", "2800000", "3000000",
                "/sys/devices/system/cpu/cpu0/online", "0", "0", "",
            ),
            row(
                "CPU", "4", cpu4Gov, "1", "0", "performance", "performance schedutil",
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_min_freq", "0", "0", "",
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_max_freq", "0", "0", "", "2000000",
                cpu4Online, "1", "1", "0",
            ),
            row(
                "DEVFREQ", devfreqDir, "$devfreqDir/governor", "1", "1", "msm-adreno-tz",
                "msm-adreno-tz performance simple_ondemand", "$devfreqDir/min_freq", "1", "1", "180000000",
                "$devfreqDir/max_freq", "1", "1", "840000000",
            ),
            row(
                "KGSL", kgslRoot, "$kgslRoot/devfreq/governor", "1", "1", "msm-adreno-tz",
                "msm-adreno-tz performance", "$kgslRoot/min_clock_mhz", "1", "1", "180",
                "$kgslRoot/max_clock_mhz", "1", "1", "840", "$kgslRoot/force_clk_on", "1", "1", "0",
                "$kgslRoot/force_bus_on", "1", "1", "0",
            ),
            row(
                "ZONE", "/sys/class/thermal/thermal_zone0", "cpu-0-0", "45000",
                "/sys/class/thermal/thermal_zone0/mode", "1", "1", "enabled",
            ),
            row(
                "ZONE", "/sys/devices/virtual/thermal/thermal_zone0", "duplicate", "49000",
                "/sys/devices/virtual/thermal/thermal_zone0/mode", "1", "0", "enabled",
            ),
            row(
                "ZONE", "/sys/class/thermal/thermal_zone1", "battery", "33000",
                "/sys/class/thermal/thermal_zone1/mode", "0", "0", "",
            ),
            row(
                "ZONE", "/sys/class/thermal/thermal_zone2", "gpu", "42000",
                "/sys/class/thermal/thermal_zone2/mode", "1", "0", "enabled",
            ),
            row("TRIP", "75000"),
            row("TRIP", "850"),
            row("TRIP", "110000"),
            row("TRIP", "30000"),
            row("TRIP", "130000"),
            row("TRIP", "85000"),
            row("FAN", "/sys/class/hwmon/hwmon0/pwm1", "fan1", "128", "255", "1"),
            row("FAN", "/sys/class/thermal/cooling_device0/cur_state", "fan0", "2", "5", "1"),
            row("FAN", "/sys/class/thermal/cooling_device0/cur_state", "fan0", "2", "5", "1"),
            row("CAP", "1", "0", "0"),
            "GARBAGE",
            row("TRIP", "not-a-number"),
        ).joinToString("\n")

        val inventory = PerfLogic.parseInventory(rows)

        assertEquals(2, inventory.cpu.size)
        val core0 = inventory.cpu[0]
        assertEquals(0, core0.index)
        assertEquals("schedutil", core0.governor)
        assertEquals(listOf("schedutil", "performance", "powersave"), core0.availableGovernors)
        assertEquals("1000000", core0.minValue)
        assertEquals("2800000", core0.maxValue)
        assertEquals(2_800_000L, core0.effectiveMaxKhz ?: -1L)
        assertFalse(core0.onlineExists)
        val core4 = inventory.cpu[1]
        assertEquals(4, core4.index)
        assertFalse(core4.governorWritable)
        assertEquals(2_000_000L, core4.effectiveMaxKhz ?: -1L)
        assertEquals("0", core4.onlineValue)

        assertEquals(1, inventory.gpuDevfreq.size)
        assertEquals("840000000", inventory.gpuDevfreq[0].maxValue)
        val kgsl = inventory.kgsl
        assertNotNull(kgsl)
        assertEquals("840", kgsl!!.maxClockMhz)
        assertEquals("0", kgsl.forceClkValue)
        assertEquals(2, inventory.gpuNodeCount)

        assertEquals(3, inventory.thermalZones.size)
        assertEquals("cpu-0-0", inventory.thermalZones[0].type)
        assertEquals(45f, inventory.thermalZones[0].tempC!!, 0.001f)
        assertTrue(inventory.thermalZones[1].tempC!! < 40f)
        assertFalse(inventory.thermalZones[2].modeWritable)
        assertEquals(listOf(75, 85, 110, 130), inventory.thermalTripsC)

        assertEquals(2, inventory.fans.size)
        assertEquals("255", inventory.fans[0].maxValue)
        assertEquals("5", inventory.fans[1].maxValue)
        assertTrue(inventory.amAvailable)
        assertFalse(inventory.dropCachesWritable)
    }

    @Test
    fun buildsCpuPlansWithWritesAndAlreadySatisfiedCores() {
        val inventory = sampleInventory()

        val governor = PerfLogic.plan(inventory, TurboFeature.CpuGovernor)
        assertTrue(governor.supported)
        assertEquals(mapOf(cpu0Gov to "performance"), governor.writes)
        assertEquals(mapOf(cpu0Gov to "schedutil"), governor.originals)

        val lockMax = PerfLogic.plan(inventory, TurboFeature.CpuLockMax)
        assertTrue(lockMax.supported)
        assertEquals(mapOf(cpu0Min to "2800000"), lockMax.writes)
        assertEquals(mapOf(cpu0Min to "1000000"), lockMax.originals)

        val online = PerfLogic.plan(inventory, TurboFeature.AllCoresOnline)
        assertTrue(online.supported)
        assertEquals(mapOf(cpu4Online to "1"), online.writes)
        assertEquals(mapOf(cpu4Online to "0"), online.originals)
    }

    @Test
    fun buildsGpuThermalAndFanPlans() {
        val inventory = sampleInventory()

        val gpu = PerfLogic.plan(inventory, TurboFeature.GpuMaxClock)
        assertTrue(gpu.supported)
        assertEquals("performance", gpu.writes["$kgslRoot/devfreq/governor"])
        assertEquals("840", gpu.writes["$kgslRoot/min_clock_mhz"])
        assertEquals("1", gpu.writes["$kgslRoot/force_clk_on"])
        assertEquals("1", gpu.writes["$kgslRoot/force_bus_on"])
        assertEquals("performance", gpu.writes["$devfreqDir/governor"])
        assertEquals("840000000", gpu.writes["$devfreqDir/min_freq"])
        assertEquals("180", gpu.originals["$kgslRoot/min_clock_mhz"])
        assertNull(gpu.note)
        assertEquals(6, gpu.writes.size)

        val thermal = PerfLogic.plan(inventory, TurboFeature.ThermalDisable)
        assertTrue(thermal.supported)
        assertEquals(
            mapOf("/sys/class/thermal/thermal_zone0/mode" to "disabled"),
            thermal.writes,
        )
        assertEquals("Skipped 1 read-only node(s).", thermal.note)

        val fan = PerfLogic.plan(inventory, TurboFeature.FanMax)
        assertTrue(fan.supported)
        assertEquals(
            mapOf(
                "/sys/class/hwmon/hwmon0/pwm1" to "255",
                "/sys/class/thermal/cooling_device0/cur_state" to "5",
            ),
            fan.writes,
        )
    }

    @Test
    fun reportsUnsupportedAndBlockedFeaturesHonestly() {
        val empty = PerfInventory()
        TurboFeature.entries.forEach { feature ->
            val plan = PerfLogic.plan(empty, feature)
            assertFalse("${feature.key} should be unsupported on empty inventory", plan.supported)
            assertNotNull(plan.reason)
            assertTrue(plan.writes.isEmpty())
        }

        val inventory = sampleInventory()
        val readOnlyGovernor = PerfLogic.plan(
            inventory.copy(
                cpu = listOf(inventory.cpu[0].copy(governorWritable = false)),
            ),
            TurboFeature.CpuGovernor,
        )
        assertFalse(readOnlyGovernor.supported)
        assertEquals("CPU governors are not writable or do not offer performance here.", readOnlyGovernor.reason)

        val noPerformance = PerfLogic.plan(
            inventory.copy(
                cpu = listOf(inventory.cpu[0].copy(availableGovernors = listOf("schedutil"))),
            ),
            TurboFeature.CpuGovernor,
        )
        assertFalse(noPerformance.supported)

        val satisfied = PerfLogic.plan(
            inventory.copy(
                cpu = listOf(inventory.cpu[0].copy(governor = "performance", governorWritable = false)),
            ),
            TurboFeature.CpuGovernor,
        )
        assertTrue(satisfied.supported)
        assertTrue(satisfied.writes.isEmpty())
        assertEquals("CPU governors are already set to performance.", satisfied.note)
    }

    @Test
    fun writeScriptVerifiesValuesAndReportsFailures() {
        val writes = linkedMapOf(
            "/sys/a" to "2800000",
            "/sys/b" to "1",
            "/sys/c" to "disabled",
            "/sys/missing" to "x",
        )
        val script = PerfLogic.writeVerifyScript(writes)
        assertTrue(script.contains("printf %s '2800000' > '/sys/a'"))
        assertTrue(script.contains("WROTE"))
        assertTrue(script.trimEnd().endsWith("exit 0"))

        val output = listOf(
            "WROTE\t/sys/a\t2800000",
            "WROTE\t/sys/b\t0",
            "FAILED\t/sys/c",
        ).joinToString("\n")
        val results = PerfLogic.evaluateWrites(writes, output)
        assertTrue(results.getValue("/sys/a").success)
        assertFalse(results.getValue("/sys/b").success)
        assertFalse(results.getValue("/sys/c").success)
        assertNull(results.getValue("/sys/c").actual)
        assertFalse(results.getValue("/sys/missing").success)

        assertTrue(PerfLogic.valuesMatch("2800000 ", "2800000"))
        assertTrue(PerfLogic.valuesMatch("001", "1"))
        assertFalse(PerfLogic.valuesMatch("002", "1"))
        assertFalse(PerfLogic.valuesMatch(null, "1"))
    }

    @Test
    fun parsesDeepCleanAndTemperatureSamples() {
        val ok = PerfLogic.parseDeepClean(
            "KILL\tOK\nDROP\tOK\nMEM\t2048000\t4096000",
        )
        assertTrue(ok.killOk)
        assertTrue(ok.dropOk)
        assertEquals(2048000L, ok.freedKb ?: -1L)
        assertTrue(ok.summary().contains("Background processes cleared and caches dropped."))
        assertTrue(ok.summary().contains("GB"))

        val failed = PerfLogic.parseDeepClean("KILL\tFAIL\tnot allowed\nDROP\tFAIL\nMEM\t100\t100")
        assertFalse(failed.killOk)
        assertFalse(failed.dropOk)
        assertEquals("not allowed", failed.killDetail)
        assertTrue(failed.summary().startsWith("Deep clean could not change this device."))
        assertTrue(failed.summary().contains("not allowed"))
        assertEquals(0L, failed.freedKb ?: -1L)

        val temps = PerfLogic.parseSampledTemps(
            "TEMP\t/a\t45000\nTEMP\t/b\tbad\nTEMP\t/c\t820\nignored\n",
        )
        assertEquals(2, temps.size)
        assertEquals(45f, temps.getValue("/a"), 0.001f)
        assertEquals(82f, temps.getValue("/c"), 0.001f)

        val inventory = sampleInventory()
        val sensorPaths = PerfLogic.thermalSensorPaths(inventory)
        assertTrue(sensorPaths.contains("/sys/class/thermal/thermal_zone0/temp"))
        assertTrue(sensorPaths.contains("/sys/class/thermal/thermal_zone2/temp"))
        assertFalse(sensorPaths.any { it.contains("thermal_zone1") })
        val script = PerfLogic.tempSampleScript(sensorPaths)
        assertTrue(script.contains("TEMP"))
        assertTrue(script.trimEnd().endsWith("exit 0"))
    }

    @Test
    fun snapshotCodecRoundTripsAndRejectsCorruptData() {
        val snapshot = RevertSnapshot(
            dirty = true,
            nodes = linkedMapOf(
                "/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor" to "schedutil",
                "/sys/weird\"path" to "line1\nline2\t\"quoted\"\\slash",
            ),
        )
        assertEquals(snapshot, PerfSnapshotCodec.decode(PerfSnapshotCodec.encode(snapshot)))

        val empty = RevertSnapshot(dirty = false, nodes = linkedMapOf())
        assertEquals(empty, PerfSnapshotCodec.decode(PerfSnapshotCodec.encode(empty)))
        assertEquals(empty, PerfSnapshotCodec.decode("{\"dirty\":true,\"nodes\":{}}"))

        val withUnknown = PerfSnapshotCodec.decode(
            "{\"extra\":{\"x\":[1,true,null,\"s\"]},\"dirty\":true,\"nodes\":{\"/a\":\"1\"}}",
        )
        assertEquals(RevertSnapshot(true, linkedMapOf("/a" to "1")), withUnknown)

        assertNull(PerfSnapshotCodec.decode(null))
        assertNull(PerfSnapshotCodec.decode(""))
        assertNull(PerfSnapshotCodec.decode("not json"))
        assertNull(PerfSnapshotCodec.decode("{\"dirty\":true,\"nodes\":{\"/a\":\"1\"}} trailing"))
        assertNull(PerfSnapshotCodec.decode("{\"dirty\":true,\"nodes\":{"))
    }

    private fun sampleInventory(): PerfInventory = PerfLogic.parseInventory(
        listOf(
            row(
                "CPU", "0", cpu0Gov, "1", "1", "schedutil", "schedutil performance powersave",
                cpu0Min, "1", "1", "1000000", cpu0Max, "1", "1", "2800000", "3000000",
                "/sys/devices/system/cpu/cpu0/online", "0", "0", "",
            ),
            row(
                "CPU", "4", cpu4Gov, "1", "0", "performance", "performance schedutil",
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_min_freq", "0", "0", "",
                "/sys/devices/system/cpu/cpu4/cpufreq/scaling_max_freq", "0", "0", "", "2000000",
                cpu4Online, "1", "1", "0",
            ),
            row(
                "DEVFREQ", devfreqDir, "$devfreqDir/governor", "1", "1", "msm-adreno-tz",
                "msm-adreno-tz performance simple_ondemand", "$devfreqDir/min_freq", "1", "1", "180000000",
                "$devfreqDir/max_freq", "1", "1", "840000000",
            ),
            row(
                "KGSL", kgslRoot, "$kgslRoot/devfreq/governor", "1", "1", "msm-adreno-tz",
                "msm-adreno-tz performance", "$kgslRoot/min_clock_mhz", "1", "1", "180",
                "$kgslRoot/max_clock_mhz", "1", "1", "840", "$kgslRoot/force_clk_on", "1", "1", "0",
                "$kgslRoot/force_bus_on", "1", "1", "0",
            ),
            row(
                "ZONE", "/sys/class/thermal/thermal_zone0", "cpu-0-0", "45000",
                "/sys/class/thermal/thermal_zone0/mode", "1", "1", "enabled",
            ),
            row(
                "ZONE", "/sys/class/thermal/thermal_zone1", "battery", "33000",
                "/sys/class/thermal/thermal_zone1/mode", "0", "0", "",
            ),
            row(
                "ZONE", "/sys/class/thermal/thermal_zone2", "gpu", "42000",
                "/sys/class/thermal/thermal_zone2/mode", "1", "0", "enabled",
            ),
            row("TRIP", "85000"),
            row("FAN", "/sys/class/hwmon/hwmon0/pwm1", "fan1", "128", "255", "1"),
            row("FAN", "/sys/class/thermal/cooling_device0/cur_state", "fan0", "2", "5", "1"),
            row("CAP", "1", "0", "0"),
        ).joinToString("\n"),
    )

    private fun row(vararg fields: String): String = fields.joinToString("\t")
}
