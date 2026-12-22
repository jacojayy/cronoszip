package herz.cronos.utility.game

import java.util.Locale
import kotlin.math.roundToInt

/** Pure, JVM-testable helpers for the Games performance engine. */
object PerfLogic {
    const val SNAPSHOT_FILE_NAME = "perf_revert_snapshot.json"
    const val FALLBACK_CEILING_C = 85
    const val MIN_CEILING_C = 60
    const val MAX_CEILING_C = 125

    private val THERMAL_SENSOR_TOKENS = listOf(
        "cpu", "gpu", "soc", "cluster", "tsens", "mtktscpu", "mtktsgpu", "g3d", "kgsl",
        "mali", "apu", "silicon", "big", "little", "cpuss", "gpuss",
    )

    private val GPU_NODE_TOKENS = listOf(
        "g3d", "kgsl", "mali", "panfrost", "pvr", "powervr", "xclipse", "sgpu",
    )

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun readCmd(path: String): String = "cat ${shellQuote(path)}"

    fun writeCmd(path: String, value: String): String =
        "printf %s ${shellQuote(value)} > ${shellQuote(path)}"

    fun normalizeTempC(raw: String?): Float? {
        val value = raw?.trim()?.toFloatOrNull() ?: return null
        val celsius = when {
            value > 1000f -> value / 1000f
            value > 200f -> value / 10f
            else -> value
        }
        return celsius.takeIf { it in 5f..150f }
    }

    fun parseTripC(raw: String?): Int? {
        val value = raw?.trim()?.toFloatOrNull() ?: return null
        val celsius = when {
            value > 1000f -> value / 1000f
            value > 200f -> value / 10f
            else -> value
        }.roundToInt()
        return celsius.takeIf { it in 40..200 }
    }

    fun isThermalSensorType(type: String): Boolean {
        val lower = type.lowercase(Locale.US)
        return THERMAL_SENSOR_TOKENS.any { lower.contains(it) }
    }

    fun isGpuNodeName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return GPU_NODE_TOKENS.any { lower.contains(it) }
    }

    fun ceilingFor(settings: ThermalLimitSettings, tripsC: List<Int>): Int {
        val resolved = when (settings.mode) {
            ThermalLimitMode.Auto -> {
                tripsC.filter { it in MIN_CEILING_C..MAX_CEILING_C }.minOrNull()
                    ?: tripsC.minOrNull()?.coerceIn(MIN_CEILING_C, MAX_CEILING_C)
                    ?: FALLBACK_CEILING_C
            }
            ThermalLimitMode.Manual -> settings.manualCeilingC
        }
        return resolved.coerceIn(MIN_CEILING_C, MAX_CEILING_C)
    }

    fun shouldRevert(currentTempC: Float?, ceilingC: Int): Boolean =
        currentTempC != null && currentTempC >= ceilingC

    fun sessionDurationSeconds(startedAtMillis: Long, endedAtMillis: Long): Long =
        if (startedAtMillis <= 0L) 0L else ((endedAtMillis - startedAtMillis) / 1000L).coerceAtLeast(0L)

    fun displayTempC(watchdogTempC: Float?, metrics: herz.cronos.utility.fps.SensorReadings): Float? =
        listOfNotNull(watchdogTempC, metrics.cpuTempC, metrics.batteryTempC).maxOrNull()

    fun decodeList(raw: String?): Set<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun encodeList(values: Collection<String>): String =
        values.filter { it.isNotBlank() }.distinct().joinToString(",")

    fun decodeFeatures(raw: String?): Set<TurboFeature> =
        decodeList(raw).mapNotNull { TurboFeature.fromKey(it) }.toSet()

    fun encodeFeatures(features: Collection<TurboFeature>): String =
        encodeList(features.map { it.key })

    fun decodeOptions(raw: String?): Set<SessionOption> =
        decodeList(raw).mapNotNull { SessionOption.fromKey(it) }.toSet()

    fun encodeOptions(options: Collection<SessionOption>): String =
        encodeList(options.map { it.key })

    /**
     * One shell probe that reports CPU, GPU, thermal, fan and capability inventory as
     * tab-separated records. Per-node failures are swallowed so the script always exits 0.
     */
    fun probeScript(): String = """
rd() { cat "${'$'}1" 2>/dev/null | head -n 1 | tr -d '\r\n'; }
exists() { [ -f "${'$'}1" ] && echo 1 || echo 0; }
writable() { [ -w "${'$'}1" ] && echo 1 || echo 0; }

for dir in /sys/devices/system/cpu/cpu[0-9]*; do
  [ -d "${'$'}dir" ] || continue
  idx=${'$'}{dir##*cpu}
  cf="${'$'}dir/cpufreq"
  gp="${'$'}cf/scaling_governor"
  mp="${'$'}cf/scaling_min_freq"
  xp="${'$'}cf/scaling_max_freq"
  op="${'$'}dir/online"
  gex=${'$'}(exists "${'$'}gp"); gw=${'$'}(writable "${'$'}gp"); gov=""
  [ "${'$'}gex" = 1 ] && gov=${'$'}(rd "${'$'}gp")
  govs=""
  [ -f "${'$'}cf/scaling_available_governors" ] && govs=${'$'}(cat "${'$'}cf/scaling_available_governors" 2>/dev/null | tr '\r\n' '  ')
  mex=${'$'}(exists "${'$'}mp"); mw=${'$'}(writable "${'$'}mp"); min=""
  [ "${'$'}mex" = 1 ] && min=${'$'}(rd "${'$'}mp")
  xex=${'$'}(exists "${'$'}xp"); xw=${'$'}(writable "${'$'}xp"); max=""; hwmax=""
  [ "${'$'}xex" = 1 ] && max=${'$'}(rd "${'$'}xp")
  [ -f "${'$'}cf/cpuinfo_max_freq" ] && hwmax=${'$'}(rd "${'$'}cf/cpuinfo_max_freq")
  oex=${'$'}(exists "${'$'}op"); ow=${'$'}(writable "${'$'}op"); online=""
  [ "${'$'}oex" = 1 ] && online=${'$'}(rd "${'$'}op")
  printf 'CPU\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "${'$'}idx" "${'$'}gp" "${'$'}gex" "${'$'}gw" "${'$'}gov" "${'$'}govs" "${'$'}mp" "${'$'}mex" "${'$'}mw" "${'$'}min" "${'$'}xp" "${'$'}xex" "${'$'}xw" "${'$'}max" "${'$'}hwmax" "${'$'}op" "${'$'}oex" "${'$'}ow" "${'$'}online"
done

for dir in /sys/class/devfreq/* /sys/devices/virtual/devfreq/*; do
  [ -d "${'$'}dir" ] || continue
  low=${'$'}(printf '%s' "${'$'}dir" | tr 'A-Z' 'a-z')
  case "${'$'}low" in
    *g3d*|*kgsl*|*mali*|*panfrost*|*pvr*|*powervr*|*xclipse*|*sgpu*) ;;
    *) continue ;;
  esac
  gp="${'$'}dir/governor"
  mp="${'$'}dir/min_freq"
  xp="${'$'}dir/max_freq"
  gex=${'$'}(exists "${'$'}gp"); gw=${'$'}(writable "${'$'}gp"); gov=""
  [ "${'$'}gex" = 1 ] && gov=${'$'}(rd "${'$'}gp")
  govs=""
  [ -f "${'$'}dir/available_governors" ] && govs=${'$'}(cat "${'$'}dir/available_governors" 2>/dev/null | tr '\r\n' '  ')
  mex=${'$'}(exists "${'$'}mp"); mw=${'$'}(writable "${'$'}mp"); min=""
  [ "${'$'}mex" = 1 ] && min=${'$'}(rd "${'$'}mp")
  xex=${'$'}(exists "${'$'}xp"); xw=${'$'}(writable "${'$'}xp"); max=""
  [ "${'$'}xex" = 1 ] && max=${'$'}(rd "${'$'}xp")
  printf 'DEVFREQ\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "${'$'}dir" "${'$'}gp" "${'$'}gex" "${'$'}gw" "${'$'}gov" "${'$'}govs" "${'$'}mp" "${'$'}mex" "${'$'}mw" "${'$'}min" "${'$'}xp" "${'$'}xex" "${'$'}xw" "${'$'}max"
done

kgsl=""
[ -d /sys/class/kgsl/kgsl-3d0 ] && kgsl=/sys/class/kgsl/kgsl-3d0
[ -z "${'$'}kgsl" ] && [ -d /sys/devices/virtual/kgsl/kgsl-3d0 ] && kgsl=/sys/devices/virtual/kgsl/kgsl-3d0
if [ -n "${'$'}kgsl" ]; then
  gp="${'$'}kgsl/devfreq/governor"
  mcp="${'$'}kgsl/min_clock_mhz"; xcp="${'$'}kgsl/max_clock_mhz"
  fcp="${'$'}kgsl/force_clk_on"; fbp="${'$'}kgsl/force_bus_on"
  gex=${'$'}(exists "${'$'}gp"); gw=${'$'}(writable "${'$'}gp"); gov=""
  [ "${'$'}gex" = 1 ] && gov=${'$'}(rd "${'$'}gp")
  govs=""
  [ -f "${'$'}kgsl/devfreq/available_governors" ] && govs=${'$'}(cat "${'$'}kgsl/devfreq/available_governors" 2>/dev/null | tr '\r\n' '  ')
  mcx=${'$'}(exists "${'$'}mcp"); mcw=${'$'}(writable "${'$'}mcp"); mcv=""
  [ "${'$'}mcx" = 1 ] && mcv=${'$'}(rd "${'$'}mcp")
  xcx=${'$'}(exists "${'$'}xcp"); xcw=${'$'}(writable "${'$'}xcp"); xcv=""
  [ "${'$'}xcx" = 1 ] && xcv=${'$'}(rd "${'$'}xcp")
  fcx=${'$'}(exists "${'$'}fcp"); fcw=${'$'}(writable "${'$'}fcp"); fcv=""
  [ "${'$'}fcx" = 1 ] && fcv=${'$'}(rd "${'$'}fcp")
  fbx=${'$'}(exists "${'$'}fbp"); fbw=${'$'}(writable "${'$'}fbp"); fbv=""
  [ "${'$'}fbx" = 1 ] && fbv=${'$'}(rd "${'$'}fbp")
  printf 'KGSL\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "${'$'}kgsl" "${'$'}gp" "${'$'}gex" "${'$'}gw" "${'$'}gov" "${'$'}govs" "${'$'}mcp" "${'$'}mcx" "${'$'}mcw" "${'$'}mcv" "${'$'}xcp" "${'$'}xcx" "${'$'}xcw" "${'$'}xcv" "${'$'}fcp" "${'$'}fcx" "${'$'}fcw" "${'$'}fcv" "${'$'}fbp" "${'$'}fbx" "${'$'}fbw" "${'$'}fbv"
fi

for base in /sys/class/thermal /sys/devices/virtual/thermal; do
  [ -d "${'$'}base" ] || continue
  for zone in "${'$'}base"/thermal_zone*; do
    [ -d "${'$'}zone" ] || continue
    type=${'$'}(rd "${'$'}zone/type")
    temp=${'$'}(rd "${'$'}zone/temp")
    mp="${'$'}zone/mode"
    mex=${'$'}(exists "${'$'}mp"); mw=${'$'}(writable "${'$'}mp"); mv=""
    [ "${'$'}mex" = 1 ] && mv=${'$'}(rd "${'$'}mp")
    printf 'ZONE\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "${'$'}zone" "${'$'}type" "${'$'}temp" "${'$'}mp" "${'$'}mex" "${'$'}mw" "${'$'}mv"
    for i in 0 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
      tp="${'$'}zone/trip_point_${'$'}{i}_temp"
      [ -f "${'$'}tp" ] || continue
      printf 'TRIP\t%s\n' "${'$'}(rd "${'$'}tp")"
    done
  done
done

for hd in /sys/class/hwmon/hwmon*; do
  [ -d "${'$'}hd" ] || continue
  type=${'$'}(rd "${'$'}hd/name")
  for f in "${'$'}hd"/pwm[0-9]* "${'$'}hd"/fan[0-9]*_target; do
    [ -f "${'$'}f" ] || continue
    bn=${'$'}{f##*/}
    case "${'$'}bn" in
      *_enable) maxv=1 ;;
      *_target) maxv=1 ;;
      pwm*) maxv=255 ;;
      *) continue ;;
    esac
    cur=${'$'}(rd "${'$'}f")
    w=${'$'}(writable "${'$'}f")
    printf 'FAN\t%s\t%s\t%s\t%s\t%s\n' "${'$'}f" "${'$'}type" "${'$'}cur" "${'$'}maxv" "${'$'}w"
  done
done

for cd in /sys/class/thermal/cooling_device*; do
  [ -d "${'$'}cd" ] || continue
  type=${'$'}(rd "${'$'}cd/type")
  low=${'$'}(printf '%s' "${'$'}type" | tr 'A-Z' 'a-z')
  case "${'$'}low" in
    *fan*) ;;
    *) continue ;;
  esac
  cp="${'$'}cd/cur_state"
  mxp="${'$'}cd/max_state"
  [ -f "${'$'}cp" ] || continue
  cur=${'$'}(rd "${'$'}cp")
  mx=${'$'}(rd "${'$'}mxp")
  w=${'$'}(writable "${'$'}cp")
  printf 'FAN\t%s\t%s\t%s\t%s\t%s\n' "${'$'}cp" "${'$'}type" "${'$'}cur" "${'$'}mx" "${'$'}w"
done

amok=0
if command -v am >/dev/null 2>&1 || [ -x /system/bin/am ]; then amok=1; fi
drop=0
[ -w /proc/sys/vm/drop_caches ] && drop=1
kmaj=0
[ -e /dev/kgsl-3d0 ] && kmaj=1
printf 'CAP\t%s\t%s\t%s\n' "${'$'}amok" "${'$'}drop" "${'$'}kmaj"
exit 0
""".trimIndent()

    fun parseInventory(output: String): PerfInventory {
        val cpu = ArrayList<CpuNode>()
        val devfreqMap = LinkedHashMap<String, GpuDevfreqNode>()
        val zoneMap = LinkedHashMap<String, ThermalZoneNode>()
        val fanMap = LinkedHashMap<String, FanNode>()
        val trips = ArrayList<Int>()
        var kgsl: KgslNode? = null
        var amAvailable = false
        var dropWritable = false

        for (rawLine in output.lineSequence()) {
            if (rawLine.isBlank()) continue
            val f = rawLine.split('\t')
            fun field(index: Int): String = f.getOrElse(index) { "" }
            fun flag(index: Int): Boolean = field(index) == "1"
            fun value(index: Int): String? = field(index).takeIf { it.isNotEmpty() }
            when (field(0)) {
                "CPU" -> {
                    val index = field(1).toIntOrNull() ?: continue
                    cpu.add(
                        CpuNode(
                            index = index,
                            governorPath = field(2),
                            governorExists = flag(3),
                            governorWritable = flag(4),
                            governor = value(5),
                            availableGovernors = field(6).split(Regex("\\s+")).filter { it.isNotEmpty() },
                            minPath = field(7),
                            minExists = flag(8),
                            minWritable = flag(9),
                            minValue = value(10),
                            maxPath = field(11),
                            maxExists = flag(12),
                            maxWritable = flag(13),
                            maxValue = value(14),
                            cpuinfoMaxKhz = value(15)?.toLongOrNull(),
                            onlinePath = field(16),
                            onlineExists = flag(17),
                            onlineWritable = flag(18),
                            onlineValue = value(19),
                        ),
                    )
                }
                "DEVFREQ" -> {
                    val node = GpuDevfreqNode(
                        path = field(1),
                        governorPath = field(2),
                        governorExists = flag(3),
                        governorWritable = flag(4),
                        governor = value(5),
                        availableGovernors = field(6).split(Regex("\\s+")).filter { it.isNotEmpty() },
                        minPath = field(7),
                        minExists = flag(8),
                        minWritable = flag(9),
                        minValue = value(10),
                        maxPath = field(11),
                        maxExists = flag(12),
                        maxWritable = flag(13),
                        maxValue = value(14),
                    )
                    if (node.path.isNotBlank()) devfreqMap[node.path] = node
                }
                "KGSL" -> {
                    if (kgsl == null && field(1).isNotBlank()) {
                        kgsl = KgslNode(
                            root = field(1),
                            governorPath = field(2),
                            governorWritable = flag(4),
                            governor = value(5),
                            availableGovernors = field(6).split(Regex("\\s+")).filter { it.isNotEmpty() },
                            minClockPath = field(7),
                            minClockWritable = flag(9),
                            minClockMhz = value(10),
                            maxClockPath = field(11),
                            maxClockWritable = flag(13),
                            maxClockMhz = value(14),
                            forceClkPath = field(15),
                            forceClkWritable = flag(17),
                            forceClkValue = value(18),
                            forceBusPath = field(19),
                            forceBusWritable = flag(21),
                            forceBusValue = value(22),
                        )
                    }
                }
                "ZONE" -> {
                    val path = field(1)
                    val baseName = path.substringAfterLast('/')
                    if (path.isBlank() || zoneMap.containsKey(baseName)) continue
                    val rawTemp = value(3)
                    zoneMap[baseName] = ThermalZoneNode(
                        path = path,
                        type = field(2),
                        tempRaw = rawTemp,
                        tempC = normalizeTempC(rawTemp),
                        modePath = field(4),
                        modeExists = flag(5),
                        modeWritable = flag(6),
                        modeValue = value(7),
                    )
                }
                "TRIP" -> parseTripC(field(1))?.let { trips.add(it) }
                "FAN" -> {
                    val path = field(1)
                    if (path.isBlank() || fanMap.containsKey(path)) continue
                    fanMap[path] = FanNode(
                        path = path,
                        type = field(2),
                        currentValue = value(3),
                        maxValue = value(4)?.takeIf { it != "0" },
                        writable = flag(5),
                    )
                }
                "CAP" -> {
                    amAvailable = field(1) == "1"
                    dropWritable = field(2) == "1"
                }
            }
        }
        return PerfInventory(
            cpu = cpu.sortedBy { it.index },
            gpuDevfreq = devfreqMap.values.toList(),
            kgsl = kgsl,
            thermalZones = zoneMap.values.toList(),
            thermalTripsC = trips.distinct().sorted(),
            fans = fanMap.values.toList(),
            amAvailable = amAvailable,
            dropCachesWritable = dropWritable,
        )
    }

    fun plan(inventory: PerfInventory, feature: TurboFeature): FeaturePlan = when (feature) {
        TurboFeature.CpuGovernor -> planCpuGovernor(inventory)
        TurboFeature.CpuLockMax -> planCpuLockMax(inventory)
        TurboFeature.AllCoresOnline -> planAllCoresOnline(inventory)
        TurboFeature.GpuMaxClock -> planGpuMaxClock(inventory)
        TurboFeature.ThermalDisable -> planThermalDisable(inventory)
        TurboFeature.FanMax -> planFanMax(inventory)
    }

    private class PlanBuilder {
        val writes = LinkedHashMap<String, String>()
        val originals = LinkedHashMap<String, String>()
        var candidates = 0
        var alreadyAtTarget = 0
        var blocked = 0

        fun target(path: String, original: String?, targetValue: String?): Boolean {
            if (path.isBlank() || original == null || targetValue.isNullOrBlank()) return false
            candidates++
            if (original == targetValue) {
                alreadyAtTarget++
                return true
            }
            writes[path] = targetValue
            originals[path] = original
            return true
        }

        fun finish(
            feature: TurboFeature,
            missingReason: String,
            blockedReason: String,
            doneNote: String,
        ): FeaturePlan {
            if (candidates <= 0) {
                return FeaturePlan(
                    feature = feature,
                    supported = false,
                    reason = if (blocked > 0) blockedReason else missingReason,
                )
            }
            val note = when {
                writes.isEmpty() -> doneNote
                blocked > 0 -> "Skipped $blocked read-only node(s)."
                else -> null
            }
            return FeaturePlan(
                feature = feature,
                supported = true,
                writes = writes,
                originals = originals,
                note = note,
            )
        }
    }

    private fun planCpuGovernor(inventory: PerfInventory): FeaturePlan {
        val b = PlanBuilder()
        for (core in inventory.cpu) {
            if (!core.governorExists) continue
            val governors = core.availableGovernors
            if (!core.governorWritable || core.governor == null) {
                // Already performance on a read-only node still counts as satisfied.
                if (core.governor == "performance") {
                    b.candidates++
                    b.alreadyAtTarget++
                } else {
                    b.blocked++
                }
                continue
            }
            if (governors.isNotEmpty() && "performance" !in governors) {
                b.blocked++
                continue
            }
            b.target(core.governorPath, core.governor, "performance")
        }
        return b.finish(
            TurboFeature.CpuGovernor,
            missingReason = "No CPU cpufreq governor nodes were found.",
            blockedReason = "CPU governors are not writable or do not offer performance here.",
            doneNote = "CPU governors are already set to performance.",
        )
    }

    private fun planCpuLockMax(inventory: PerfInventory): FeaturePlan {
        val b = PlanBuilder()
        for (core in inventory.cpu) {
            if (!core.minExists) continue
            val target = core.effectiveMaxKhz?.toString()
            if (!core.minWritable || core.minValue == null || target == null) {
                if (target != null && core.minValue == target) {
                    b.candidates++
                    b.alreadyAtTarget++
                } else {
                    b.blocked++
                }
                continue
            }
            b.target(core.minPath, core.minValue, target)
        }
        return b.finish(
            TurboFeature.CpuLockMax,
            missingReason = "No CPU scaling_min_freq controls were found.",
            blockedReason = "CPU frequency controls are not writable with this privilege level.",
            doneNote = "CPU cores are already locked to their maximum frequency.",
        )
    }

    private fun planAllCoresOnline(inventory: PerfInventory): FeaturePlan {
        if (inventory.cpu.none { it.onlineExists }) {
            return FeaturePlan(
                feature = TurboFeature.AllCoresOnline,
                supported = false,
                reason = "This kernel does not expose per-core online controls.",
            )
        }
        val b = PlanBuilder()
        for (core in inventory.cpu) {
            if (!core.onlineExists) continue
            if (core.onlineValue == "1") {
                b.candidates++
                b.alreadyAtTarget++
                continue
            }
            if (!core.onlineWritable || core.onlineValue == null) {
                b.blocked++
                continue
            }
            b.target(core.onlinePath, core.onlineValue, "1")
        }
        return b.finish(
            TurboFeature.AllCoresOnline,
            missingReason = "No hot-pluggable CPU cores expose an online control.",
            blockedReason = "CPU online controls are not writable with this privilege level.",
            doneNote = "All exposed CPU cores are already online.",
        )
    }

    private fun planGpuMaxClock(inventory: PerfInventory): FeaturePlan {
        val writes = LinkedHashMap<String, String>()
        val originals = LinkedHashMap<String, String>()
        var clockCandidates = 0
        var alreadyAtTarget = 0
        var blocked = 0

        fun add(path: String, original: String?, targetValue: String?) {
            if (path.isBlank() || original == null || targetValue.isNullOrBlank()) return
            clockCandidates++
            if (original == targetValue) {
                alreadyAtTarget++
                return
            }
            writes[path] = targetValue
            originals[path] = original
        }

        inventory.kgsl?.let { kgsl ->
            var kgslCandidate = 0
            val govAllowed = kgsl.availableGovernors.isEmpty() || "performance" in kgsl.availableGovernors
            if (kgsl.governorPath.isNotBlank() && kgsl.governorWritable && kgsl.governor != null && govAllowed) {
                val before = clockCandidates
                add(kgsl.governorPath, kgsl.governor, "performance")
                if (clockCandidates > before) kgslCandidate++
            } else if (kgsl.governor != null && kgsl.governor != "performance") {
                blocked++
            }
            if (kgsl.minClockWritable && kgsl.minClockMhz != null && kgsl.maxClockMhz != null && kgsl.maxClockMhz != "0") {
                val before = clockCandidates
                add(kgsl.minClockPath, kgsl.minClockMhz, kgsl.maxClockMhz)
                if (clockCandidates > before) kgslCandidate++
            } else if (kgsl.minClockMhz != null && kgsl.maxClockMhz != null && kgsl.maxClockMhz != "0") {
                blocked++
            }
            if (kgslCandidate > 0) {
                if (kgsl.forceClkWritable && kgsl.forceClkValue != null) {
                    if (kgsl.forceClkValue == "1") {
                        alreadyAtTarget++
                    } else {
                        writes[kgsl.forceClkPath] = "1"
                        originals[kgsl.forceClkPath] = kgsl.forceClkValue
                    }
                }
                if (kgsl.forceBusWritable && kgsl.forceBusValue != null) {
                    if (kgsl.forceBusValue == "1") {
                        alreadyAtTarget++
                    } else {
                        writes[kgsl.forceBusPath] = "1"
                        originals[kgsl.forceBusPath] = kgsl.forceBusValue
                    }
                }
            }
        }

        for (node in inventory.gpuDevfreq) {
            val govAllowed = node.availableGovernors.isEmpty() || "performance" in node.availableGovernors
            if (node.governorPath.isNotBlank() && node.governorWritable && node.governor != null && govAllowed) {
                add(node.governorPath, node.governor, "performance")
            } else if (node.governor != null && node.governor != "performance") {
                blocked++
            }
            if (node.minWritable && node.minValue != null && node.maxValue != null && node.maxValue != "0") {
                add(node.minPath, node.minValue, node.maxValue)
            } else if (node.minValue != null && node.maxValue != null && node.maxValue != "0") {
                blocked++
            }
        }

        if (clockCandidates <= 0) {
            return FeaturePlan(
                feature = TurboFeature.GpuMaxClock,
                supported = false,
                reason = if (inventory.gpuNodeCount == 0) {
                    "No supported GPU clock controls (KGSL or devfreq) were found."
                } else {
                    "GPU clock nodes are present but not writable with this privilege level."
                },
            )
        }
        val note = when {
            writes.isEmpty() -> "GPU is already at its maximum clock."
            blocked > 0 -> "Skipped $blocked read-only GPU control(s)."
            else -> null
        }
        return FeaturePlan(
            feature = TurboFeature.GpuMaxClock,
            supported = true,
            writes = writes,
            originals = originals,
            note = note,
        )
    }

    private fun planThermalDisable(inventory: PerfInventory): FeaturePlan {
        val b = PlanBuilder()
        for (zone in inventory.thermalZones) {
            if (!zone.modeExists) continue
            if (!zone.modeWritable || zone.modeValue == null) {
                if (zone.modeValue == "disabled") {
                    b.candidates++
                    b.alreadyAtTarget++
                } else {
                    b.blocked++
                }
                continue
            }
            if (zone.modeValue == "disabled") {
                b.candidates++
                b.alreadyAtTarget++
                continue
            }
            b.target(zone.modePath, zone.modeValue, "disabled")
        }
        return b.finish(
            TurboFeature.ThermalDisable,
            missingReason = "No thermal zone mode controls were found.",
            blockedReason = "Thermal zone mode controls are read-only with this privilege level.",
            doneNote = "Thermal zone limits are already disabled.",
        )
    }

    private fun planFanMax(inventory: PerfInventory): FeaturePlan {
        val b = PlanBuilder()
        for (fan in inventory.fans) {
            if (!fan.writable || fan.currentValue == null || fan.maxValue.isNullOrBlank()) {
                b.blocked++
                continue
            }
            if (fan.currentValue == fan.maxValue) {
                b.candidates++
                b.alreadyAtTarget++
                continue
            }
            b.target(fan.path, fan.currentValue, fan.maxValue)
        }
        return b.finish(
            TurboFeature.FanMax,
            missingReason = "No controllable fan nodes were found on this device.",
            blockedReason = "Fan controls are present but read-only with this privilege level.",
            doneNote = "Supported fans are already at maximum.",
        )
    }

    /** Writes each node and reads it back in the same elevated shell call. */
    fun writeVerifyScript(writes: Map<String, String>): String = buildString {
        for ((path, value) in writes) {
            append("if printf %s ")
            append(shellQuote(value))
            append(" > ")
            append(shellQuote(path))
            append(" 2>/dev/null; then ")
            append("v=${'$'}(cat ")
            append(shellQuote(path))
            append(" 2>/dev/null | head -n 1 | tr -d '\\r\\n'); ")
            append("printf 'WROTE\\t%s\\t%s\\n' ")
            append(shellQuote(path))
            append(" \"${'$'}v\"; ")
            append("else printf 'FAILED\\t%s\\n' ")
            append(shellQuote(path))
            append("; fi\n")
        }
        append("exit 0\n")
    }

    fun evaluateWrites(writes: Map<String, String>, output: String): Map<String, NodeWriteResult> {
        val results = LinkedHashMap<String, NodeWriteResult>()
        for (line in output.lineSequence()) {
            val f = line.split('\t')
            when (f.firstOrNull()) {
                "WROTE" -> {
                    val path = f.getOrElse(1) { "" }
                    if (path !in writes) continue
                    val actual = f.getOrElse(2) { "" }
                    results[path] = NodeWriteResult(
                        path = path,
                        target = writes.getValue(path),
                        actual = actual,
                        success = valuesMatch(actual, writes.getValue(path)),
                    )
                }
                "FAILED" -> {
                    val path = f.getOrElse(1) { "" }
                    if (path !in writes) continue
                    results[path] = NodeWriteResult(
                        path = path,
                        target = writes.getValue(path),
                        actual = null,
                        success = false,
                    )
                }
            }
        }
        for ((path, target) in writes) {
            if (path !in results) {
                results[path] = NodeWriteResult(path, target, null, false)
            }
        }
        return results
    }

    fun valuesMatch(actual: String?, expected: String): Boolean {
        val a = actual?.trim().orEmpty()
        val e = expected.trim()
        if (a == e) return true
        val an = a.toLongOrNull()
        val en = e.toLongOrNull()
        return an != null && en != null && an == en
    }

    fun deepCleanScript(): String = """
b=${'$'}(awk '/MemAvailable/ {print ${'$'}2}' /proc/meminfo 2>/dev/null | head -n 1)
if command -v am >/dev/null 2>&1 || [ -x /system/bin/am ]; then
  out=${'$'}(am kill-all 2>&1)
  rc=${'$'}?
  out=${'$'}(printf '%s' "${'$'}out" | tr '\r\n' '  ')
  if [ "${'$'}rc" -eq 0 ]; then
    printf 'KILL\tOK\n'
  else
    printf 'KILL\tFAIL\t%s\n' "${'$'}out"
  fi
else
  printf 'KILL\tUNAVAILABLE\n'
fi
sync
if printf 3 > /proc/sys/vm/drop_caches 2>/dev/null; then
  printf 'DROP\tOK\n'
else
  printf 'DROP\tFAIL\n'
fi
a=${'$'}(awk '/MemAvailable/ {print ${'$'}2}' /proc/meminfo 2>/dev/null | head -n 1)
printf 'MEM\t%s\t%s\n' "${'$'}b" "${'$'}a"
exit 0
""".trimIndent()

    fun parseDeepClean(output: String): DeepCleanResult {
        var killOk = false
        var killDetail: String? = null
        var dropOk = false
        var before: Long? = null
        var after: Long? = null
        for (line in output.lineSequence()) {
            val f = line.split('\t')
            when (f.firstOrNull()) {
                "KILL" -> {
                    killOk = f.getOrElse(1) { "" } == "OK"
                    killDetail = when (f.getOrElse(1) { "" }) {
                        "OK" -> null
                        "UNAVAILABLE" -> "am command unavailable"
                        else -> f.drop(2).joinToString(" ").trim().ifEmpty { "am kill-all failed" }
                    }
                }
                "DROP" -> dropOk = f.getOrElse(1) { "" } == "OK"
                "MEM" -> {
                    before = f.getOrElse(1) { "" }.toLongOrNull()
                    after = f.getOrElse(2) { "" }.toLongOrNull()
                }
            }
        }
        return DeepCleanResult(
            killOk = killOk,
            killDetail = killDetail,
            dropOk = dropOk,
            availableBeforeKb = before,
            availableAfterKb = after,
        )
    }

    fun thermalSensorPaths(inventory: PerfInventory): List<String> {
        val relevant = inventory.thermalZones
            .filter { it.tempC != null && isThermalSensorType(it.type) }
            .map { "${it.path}/temp" }
        if (relevant.isNotEmpty()) return relevant.distinct()
        return inventory.thermalZones
            .filter { it.tempC != null }
            .map { "${it.path}/temp" }
            .distinct()
    }

    fun tempSampleScript(paths: List<String>): String = buildString {
        for (path in paths.distinct()) {
            append("printf 'TEMP\\t%s\\t' ")
            append(shellQuote(path))
            append("; cat ")
            append(shellQuote(path))
            append(" 2>/dev/null | head -n 1 | tr -d '\\r\\n'; printf '\\n'\n")
        }
        append("exit 0\n")
    }

    fun parseSampledTemps(output: String): Map<String, Float> {
        val result = LinkedHashMap<String, Float>()
        for (line in output.lineSequence()) {
            if (!line.startsWith("TEMP\t")) continue
            val f = line.split('\t')
            val path = f.getOrElse(1) { "" }
            val temp = normalizeTempC(f.getOrElse(2) { "" }) ?: continue
            if (path.isNotEmpty()) result[path] = temp
        }
        return result
    }
}

data class RevertSnapshot(
    val dirty: Boolean = false,
    val nodes: LinkedHashMap<String, String> = LinkedHashMap(),
)

/** Minimal JSON codec for the persisted revert snapshot: {"dirty":true,"nodes":{...}}. */
object PerfSnapshotCodec {
    fun encode(snapshot: RevertSnapshot): String {
        val nodes = snapshot.nodes.entries.joinToString(",") { (key, value) ->
            "\"${escape(key)}\":\"${escape(value)}\""
        }
        return "{\"dirty\":${snapshot.dirty},\"nodes\":{$nodes}}"
    }

    fun decode(raw: String?): RevertSnapshot? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val cursor = Cursor(raw)
            cursor.skipWhitespace()
            cursor.expect('{')
            var dirty = false
            var nodes = LinkedHashMap<String, String>()
            cursor.skipWhitespace()
            while (!cursor.peek('}')) {
                val key = cursor.readString()
                cursor.skipWhitespace()
                cursor.expect(':')
                cursor.skipWhitespace()
                when (key) {
                    "dirty" -> dirty = cursor.readBoolean()
                    "nodes" -> {
                        cursor.expect('{')
                        val map = LinkedHashMap<String, String>()
                        cursor.skipWhitespace()
                        while (!cursor.peek('}')) {
                            val nodeKey = cursor.readString()
                            cursor.skipWhitespace()
                            cursor.expect(':')
                            cursor.skipWhitespace()
                            map[nodeKey] = cursor.readString()
                            cursor.skipWhitespace()
                            if (cursor.peek(',')) {
                                cursor.advance()
                                cursor.skipWhitespace()
                            } else {
                                break
                            }
                        }
                        cursor.expect('}')
                        nodes = LinkedHashMap(map)
                    }
                    else -> cursor.skipValue()
                }
                cursor.skipWhitespace()
                if (cursor.peek(',')) {
                    cursor.advance()
                    cursor.skipWhitespace()
                } else {
                    break
                }
            }
            cursor.expect('}')
            cursor.skipWhitespace()
            if (cursor.hasMore()) return null
            if (nodes.isEmpty()) {
                RevertSnapshot(dirty = false, nodes = LinkedHashMap())
            } else {
                RevertSnapshot(dirty = dirty, nodes = nodes)
            }
        }.getOrNull()
    }

    private fun escape(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u")
                        append(String.format(Locale.US, "%04x", ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }

    private class Cursor(private val source: String) {
        private var index = 0

        fun hasMore(): Boolean = index < source.length

        fun skipWhitespace() {
            while (index < source.length && source[index].isWhitespace()) index++
        }

        fun peek(ch: Char): Boolean =
            index < source.length && source[index] == ch

        fun expect(ch: Char) {
            if (!peek(ch)) throw IllegalArgumentException("Expected $ch at $index")
            index++
        }

        fun advance() {
            if (index >= source.length) throw IllegalArgumentException("Unexpected end")
            index++
        }

        fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (index < source.length) {
                val ch = source[index++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (index >= source.length) throw IllegalArgumentException("Bad escape")
                        when (val esc = source[index++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > source.length) throw IllegalArgumentException("Bad unicode escape")
                                val hex = source.substring(index, index + 4)
                                out.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Unknown escape $esc")
                        }
                    }
                    else -> out.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        fun readBoolean(): Boolean {
            return when {
                source.startsWith("true", index) -> {
                    index += 4
                    true
                }
                source.startsWith("false", index) -> {
                    index += 5
                    false
                }
                else -> throw IllegalArgumentException("Expected boolean")
            }
        }

        fun skipValue() {
            skipWhitespace()
            if (!hasMore()) throw IllegalArgumentException("Missing value")
            when (source[index]) {
                '"' -> readString()
                '{' -> {
                    expect('{')
                    skipWhitespace()
                    while (!peek('}')) {
                        readString()
                        skipWhitespace()
                        expect(':')
                        skipValue()
                        skipWhitespace()
                        if (peek(',')) {
                            advance()
                            skipWhitespace()
                        } else {
                            break
                        }
                    }
                    expect('}')
                }
                '[' -> {
                    expect('[')
                    skipWhitespace()
                    while (!peek(']')) {
                        skipValue()
                        skipWhitespace()
                        if (peek(',')) {
                            advance()
                            skipWhitespace()
                        } else {
                            break
                        }
                    }
                    expect(']')
                }
                't' -> {
                    if (!source.startsWith("true", index)) throw IllegalArgumentException("Bad literal")
                    index += 4
                }
                'f' -> {
                    if (!source.startsWith("false", index)) throw IllegalArgumentException("Bad literal")
                    index += 5
                }
                'n' -> {
                    if (!source.startsWith("null", index)) throw IllegalArgumentException("Bad literal")
                    index += 4
                }
                else -> {
                    val start = index
                    while (index < source.length && (source[index].isDigit() || source[index] in "-+.eE")) index++
                    if (index == start) throw IllegalArgumentException("Bad value")
                }
            }
        }
    }
}
