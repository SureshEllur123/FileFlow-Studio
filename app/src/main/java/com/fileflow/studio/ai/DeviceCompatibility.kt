package com.fileflow.studio.ai

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs

data class DeviceCapabilities(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuCores: Int,
    val supportedAbis: List<String>,
    val hasVulkanSupport: Boolean,
    val vulkanLevel: Int,
    val freeStorageMb: Long,
) {
    val primaryAbi: String get() = supportedAbis.firstOrNull().orEmpty()
    val accelerationLabel: String get() = if (hasVulkanSupport) "Vulkan GPU (with CPU fallback)" else "CPU fallback (no Vulkan)"
}

data class CompatibilityCheckResult(
    val isCompatible: Boolean,
    val hasEnoughStorage: Boolean,
    val hasEnoughRam: Boolean,
    val hasCompatibleAbi: Boolean,
    val accelerationSummary: String,
    val issues: List<String>,
)

object DeviceCompatibilityChecker {

    fun probe(context: Context): DeviceCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)

        val pm = context.packageManager
        val hasVulkan = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val vulkanLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && hasVulkan) {
            pm.systemAvailableFeatures.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL }?.version ?: 0
        } else 0

        val freeStorageMb = runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)

        return DeviceCapabilities(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            hasVulkanSupport = hasVulkan,
            vulkanLevel = vulkanLevel,
            freeStorageMb = freeStorageMb,
        )
    }

    fun evaluate(spec: AiModelSpec, caps: DeviceCapabilities): CompatibilityCheckResult {
        val issues = mutableListOf<String>()
        val abiOk = spec.supportedAbis.isEmpty() || caps.supportedAbis.any { it in spec.supportedAbis }
        if (!abiOk) {
            issues.add("CPU architecture (${caps.primaryAbi}) is not supported by this model.")
        }
        val ramOk = caps.totalRamMb <= 0L || caps.totalRamMb >= spec.minRamMb
        if (!ramOk) {
            issues.add("Requires at least ${spec.minRamMb / 1024.0} GB RAM (device has ${"%.1f".format(caps.totalRamMb / 1024.0)} GB).")
        }
        val requiredStorageMb = maxOf(
            spec.minStorageMb.toLong(),
            ((spec.downloadSizeBytes + spec.installedSizeBytes) / (1024L * 1024L)) + 64L,
        )
        val storageOk = caps.freeStorageMb <= 0L || caps.freeStorageMb >= requiredStorageMb
        if (!storageOk) {
            issues.add("Needs ~$requiredStorageMb MB free storage (${caps.freeStorageMb} MB available).")
        }
        return CompatibilityCheckResult(
            isCompatible = abiOk && ramOk && storageOk,
            hasEnoughStorage = storageOk,
            hasEnoughRam = ramOk,
            hasCompatibleAbi = abiOk,
            accelerationSummary = caps.accelerationLabel,
            issues = issues,
        )
    }
}
