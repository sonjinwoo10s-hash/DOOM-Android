package com.example.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import java.io.RandomAccessFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

const val DOOM_RAM_BUDGET_MB = 1024L

data class TelemetrySnapshot(
    val cpuPercent: Float = 0f,
    val memPercent: Float = 0f,
    val memUsedMb: Long = 0L,
    val memTotalMb: Long = 0L,
    val appRamPssMb: Long = 0L,
    val appRamPeakMb: Long = 0L,
    val appRamHeapMb: Long = 0L,
    val appRamBudgetMb: Long = DOOM_RAM_BUDGET_MB,
    val batteryPercent: Int = -1,
    val batteryCharging: Boolean = false,
    val tempCelsius: Float = -1f,
    val netMbPerSec: Float = 0f,
    val netHistory: List<Float> = List(36) { 0f },
    val uptimeLabel: String = "00:00",
    val cores: Int = Runtime.getRuntime().availableProcessors(),
    val androidVersion: String = "ANDROID ${Build.VERSION.RELEASE}"
) {
    val appRamBudgetPercent: Float
        get() = ((appRamPssMb.toFloat() / appRamBudgetMb.toFloat()) * 100f).coerceIn(0f, 100f)

    val netFormatted: String
        get() = if (netMbPerSec < 1f) {
            "${(netMbPerSec * 1024f).toInt()} KB/s"
        } else {
            String.format("%.1f MB/s", netMbPerSec)
        }

    fun toSummaryLine(): String {
        val temp = if (tempCelsius >= 0f) String.format("%.1f°C", tempCelsius) else "N/A"
        val batt = if (batteryPercent >= 0) "$batteryPercent%${if (batteryCharging) " (charging)" else ""}" else "N/A"
        return "App RAM ${appRamPssMb}MB / ${appRamBudgetMb}MB (peak ${appRamPeakMb}MB), CPU ${cpuPercent.toInt()}%, Device Mem ${memPercent.toInt()}%, Battery $batt, Temp $temp, Network $netFormatted."
    }
}

/**
 * Reads genuine Android device telemetry and measures Doctor Doom's actual runtime
 * memory footprint (Debug.MemoryInfo PSS + JVM heap + peak MB) against the 1024 MB budget.
 */
class DeviceTelemetry(context: Context) {
    private val appContext = context.applicationContext
    private val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    private var lastNetBytes: Long = readTotalBytes()
    private var lastNetTimeMs: Long = SystemClock.elapsedRealtime()
    private var lastProcCpuMs: Long = Process.getElapsedCpuTime()
    private var lastWallTimeMs: Long = SystemClock.elapsedRealtime()
    private var lastStatTotal: Long = 0L
    private var lastStatIdle: Long = 0L
    private var peakAppPssMb: Long = 0L
    private val netRing = ArrayDeque<Float>(36).apply {
        repeat(36) { addLast(0f) }
    }

    fun stream(intervalMs: Long = 2000L): Flow<TelemetrySnapshot> = flow {
        while (true) {
            emit(sample())
            delay(intervalMs)
        }
    }

    fun sample(): TelemetrySnapshot {
        val nowMs = SystemClock.elapsedRealtime()

        // Device Memory
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
        val usedMb = (totalMb - availMb).coerceAtLeast(0L)
        val memPct = ((usedMb.toFloat() / totalMb.toFloat()) * 100f).coerceIn(0f, 100f)

        // App process runtime RAM (PSS) vs 1 GB budget
        val dbgMem = Debug.MemoryInfo()
        Debug.getMemoryInfo(dbgMem)
        val appPssMb = (dbgMem.totalPss / 1024L).coerceAtLeast(1L)
        if (appPssMb > peakAppPssMb) peakAppPssMb = appPssMb
        val rt = Runtime.getRuntime()
        val heapMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).coerceAtLeast(1L)

        // CPU
        val cpuPct = readCpuPercent(nowMs)

        // Network rate
        val currentBytes = readTotalBytes()
        val dtSec = ((nowMs - lastNetTimeMs) / 1000f).coerceAtLeast(0.1f)
        val deltaBytes = (currentBytes - lastNetBytes).coerceAtLeast(0L)
        val mbPerSec = if (lastNetBytes >= 0L && currentBytes >= 0L) {
            (deltaBytes / (1024f * 1024f)) / dtSec
        } else {
            0f
        }
        lastNetBytes = currentBytes
        lastNetTimeMs = nowMs
        if (netRing.size >= 36) netRing.removeFirst()
        netRing.addLast(mbPerSec.coerceAtLeast(0f))

        // Battery & Temperature
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val battPct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tenthsC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempC = if (tenthsC > 0) tenthsC / 10f else -1f

        // Uptime
        val uptimeSec = nowMs / 1000L
        val hours = uptimeSec / 3600L
        val minutes = (uptimeSec % 3600L) / 60L
        val uptimeLabel = String.format("%02d:%02d", hours, minutes)

        return TelemetrySnapshot(
            cpuPercent = cpuPct,
            memPercent = memPct,
            memUsedMb = usedMb,
            memTotalMb = totalMb,
            appRamPssMb = appPssMb,
            appRamPeakMb = peakAppPssMb,
            appRamHeapMb = heapMb,
            appRamBudgetMb = DOOM_RAM_BUDGET_MB,
            batteryPercent = battPct,
            batteryCharging = charging,
            tempCelsius = tempC,
            netMbPerSec = mbPerSec,
            netHistory = netRing.toList(),
            uptimeLabel = uptimeLabel
        )
    }

    private fun readTotalBytes(): Long {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        return if (rx >= 0L && tx >= 0L) rx + tx else -1L
    }

    private fun readCpuPercent(nowMs: Long): Float {
        try {
            RandomAccessFile("/proc/stat", "r").use { raf ->
                val line = raf.readLine() ?: return fallbackCpuPercent(nowMs)
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 5) {
                    val user = parts[1].toLong()
                    val nice = parts[2].toLong()
                    val sys = parts[3].toLong()
                    val idle = parts[4].toLong()
                    val iowait = parts.getOrNull(5)?.toLongOrNull() ?: 0L
                    val total = user + nice + sys + idle + iowait
                    val idleTotal = idle + iowait
                    val diffTotal = total - lastStatTotal
                    val diffIdle = idleTotal - lastStatIdle
                    lastStatTotal = total
                    lastStatIdle = idleTotal
                    if (diffTotal > 0L) {
                        return (((diffTotal - diffIdle).toFloat() / diffTotal.toFloat()) * 100f)
                            .coerceIn(0f, 100f)
                    }
                }
            }
        } catch (_: Exception) {
            // SELinux blocks /proc/stat on newer Android versions; use process CPU delta instead.
        }
        return fallbackCpuPercent(nowMs)
    }

    private fun fallbackCpuPercent(nowMs: Long): Float {
        val procCpu = Process.getElapsedCpuTime()
        val wallDelta = (nowMs - lastWallTimeMs).coerceAtLeast(1L)
        val cpuDelta = (procCpu - lastProcCpuMs).coerceAtLeast(0L)
        lastProcCpuMs = procCpu
        lastWallTimeMs = nowMs
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return ((cpuDelta.toFloat() / (wallDelta * cores)) * 100f).coerceIn(1f, 100f)
    }
}
