package com.wumin.terminal


import android.os.Build
import java.io.File

/**
 * Android ABI 检测工具类
 */
object AbiDetector {

    /**
     * 支持的 ABI 类型
     */
    enum class AbiType(val abiString: String, val clangTriple: String, val ndkDir: String) {
        ARM64_V8A("arm64-v8a", "aarch64-linux-android", "arm64-v8a"),
        ARMEABI_V7A("armeabi-v7a", "armv7a-linux-androideabi", "armeabi-v7a"),
        X86_64("x86_64", "x86_64-linux-android", "x86_64"),
        X86("x86", "i686-linux-android", "x86"),
        UNKNOWN("unknown", "unknown", "unknown");

        companion object {
            fun fromString(abi: String): AbiType {
                return values().find { it.abiString == abi } ?: UNKNOWN
            }
        }
    }

    /**
     * 获取当前设备的主 ABI
     */
    @JvmStatic
    fun getCurrentAbi(): String {
        return Build.SUPPORTED_ABIS?.firstOrNull() ?: Build.CPU_ABI ?: "unknown"
    }

    /**
     * 获取当前 ABI 类型枚举
     */
    @JvmStatic
    fun getCurrentAbiType(): AbiType {
        return AbiType.fromString(getCurrentAbi())
    }

    /**
     * 获取所有支持的 ABI 列表（按优先级排序）
     */
    @JvmStatic
    fun getSupportedAbis(): List<String> {
        return Build.SUPPORTED_ABIS?.toList() ?: emptyList()
    }

    /**
     * 获取 64 位 ABI（如果支持）
     */
    @JvmStatic
    fun get64BitAbi(): String? {
        return getSupportedAbis().find {
            it == "arm64-v8a" || it == "x86_64"
        }
    }

    /**
     * 获取 32 位 ABI（如果支持）
     */
    @JvmStatic
    fun get32BitAbi(): String? {
        return getSupportedAbis().find {
            it == "armeabi-v7a" || it == "x86" || it == "armeabi"
        }
    }

    /**
     * 判断当前是否为 64 位架构
     */
    @JvmStatic
    fun is64Bit(): Boolean {
        val abi = getCurrentAbi()
        return abi == "arm64-v8a" || abi == "x86_64"
    }

    /**
     * 判断当前是否为 ARM 架构
     */
    @JvmStatic
    fun isArm(): Boolean {
        val abi = getCurrentAbi()
        return abi.startsWith("arm")
    }

    /**
     * 获取 NDK 工具链前缀
     * 例如：aarch64-linux-android24-
     */
    @JvmStatic
    fun getNdkToolchainPrefix(apiLevel: Int = 24): String {
        val abiType = getCurrentAbiType()
        return if (abiType == AbiType.UNKNOWN) {
            "unknown"
        } else {
            "${abiType.clangTriple}$apiLevel-"
        }
    }

    /**
     * 获取 Clang 编译器名称
     */
    @JvmStatic
    fun getClangCompilerName(apiLevel: Int = 24): String {
        val abiType = getCurrentAbiType()
        return if (abiType == AbiType.UNKNOWN) {
            "clang"
        } else {
            "${abiType.clangTriple}$apiLevel-clang"
        }
    }

    /**
     * 获取适合当前 ABI 的本地库路径
     */
    @JvmStatic
    fun getNativeLibDirName(): String {
        return getCurrentAbiType().ndkDir
    }

    /**
     * 获取设备架构信息（详细）
     */
    @JvmStatic
    fun getDetailedArchInfo(): ArchInfo {
        return ArchInfo(
            abi = getCurrentAbi(),
            supportedAbis = getSupportedAbis(),
            is64Bit = is64Bit(),
            isArm = isArm(),
            processor = getProcessorInfo(),
            hardware = getHardwareInfo()
        )
    }

    data class ArchInfo(
        val abi: String,
        val supportedAbis: List<String>,
        val is64Bit: Boolean,
        val isArm: Boolean,
        val processor: String,
        val hardware: String
    )

    /**
     * 从 /proc/cpuinfo 获取处理器信息
     */
    private fun getProcessorInfo(): String {
        return try {
            File("/proc/cpuinfo").readLines()
                .find { it.startsWith("Processor") || it.startsWith("model name") }
                ?.substringAfter(":")
                ?.trim()
                ?: "unknown"
        } catch (e: Exception) {
            "unknown"
        }
    }

    /**
     * 从 /proc/cpuinfo 获取硬件信息
     */
    private fun getHardwareInfo(): String {
        return try {
            File("/proc/cpuinfo").readLines()
                .find { it.startsWith("Hardware") }
                ?.substringAfter(":")
                ?.trim()
                ?: "unknown"
        } catch (e: Exception) {
            "unknown"
        }
    }

    /**
     * 打印调试信息
     */
    @JvmStatic
    fun printDebugInfo(): String {
        val info = getDetailedArchInfo()
        return buildString {
            appendLine("=== ABI Detection Result ===")
            appendLine("Current ABI: ${info.abi}")
            appendLine("Supported ABIs: ${info.supportedAbis.joinToString()}")
            appendLine("Is 64-bit: ${info.is64Bit}")
            appendLine("Is ARM: ${info.isArm}")
            appendLine("Processor: ${info.processor}")
            appendLine("Hardware: ${info.hardware}")
            appendLine("NDK Toolchain: ${getNdkToolchainPrefix()}")
            appendLine("Clang Compiler: ${getClangCompilerName()}")
            appendLine("===========================")
        }
    }
}
