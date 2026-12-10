package com.example.qdl.model

import androidx.compose.runtime.Immutable

enum class DeviceMode {
    EDL_9008,
    SAHARA,
    FASTBOOT,
    MTK_BROM,
    SAMSUNG_ODIN,
    UNISOC_FDL,
    ADB_MTP,
    UNKNOWN
}

@Immutable
data class DriverProfile(
    val id: String,
    val vendorName: String,
    val protocolName: String,
    val vid: Int,
    val pid: Int,
    val mode: DeviceMode,
    val supportsSahara: Boolean,
    val supportsFirehose: Boolean,
    val supportsFastboot: Boolean,
    val driverNotesKey: String
)

@Immutable
data class ConnectedUsbDevice(
    val deviceId: Int,
    val deviceName: String,
    val productName: String,
    val manufacturerName: String,
    val vid: Int,
    val pid: Int,
    val serialNumber: String?,
    val hasPermission: Boolean,
    val driverProfile: DriverProfile,
    val interfaceIndex: Int,
    val inEndpointAddress: Int,
    val outEndpointAddress: Int,
    val maxPacketSize: Int
) {
    val vidHex: String get() = "0x%04X".format(vid)
    val pidHex: String get() = "0x%04X".format(pid)

    companion object {
        fun virtualDryRunDevice(storageType: String = "ufs"): ConnectedUsbDevice {
            val isEmmc = storageType.equals("emmc", ignoreCase = true)
            val memTag = if (isEmmc) "eMMC 512B" else "UFS 4096B"
            return ConnectedUsbDevice(
                deviceId = -9008,
                deviceName = "virtual://qdl-9008-$storageType",
                productName = "虚拟测试目标机 ($memTag · EDL 9008)",
                manufacturerName = "Virtual QDL Simulator",
                vid = 0x05C6,
                pid = 0x9008,
                serialNumber = "DRYRUN-${storageType.uppercase()}",
                hasPermission = true,
                driverProfile = DriverProfile(
                    id = "virtual_qcom_9008_$storageType",
                    vendorName = "虚拟高通 QDLoader 9008 ($memTag 空刷演练)",
                    protocolName = "Sahara v2 + Firehose XML + Fastboot (模拟)",
                    vid = 0x05C6,
                    pid = 0x9008,
                    mode = DeviceMode.EDL_9008,
                    supportsSahara = true,
                    supportsFirehose = true,
                    supportsFastboot = true,
                    driverNotesKey = "drv_note_qcom_9008"
                ),
                interfaceIndex = 0,
                inEndpointAddress = 0x81,
                outEndpointAddress = 0x01,
                maxPacketSize = 512
            )
        }
    }
}

enum class CommandChannel {
    AUTO,
    FIREHOSE,
    FASTBOOT
}

@Immutable
data class CommandHistoryEntry(
    val id: Long,
    val command: String,
    val channel: CommandChannel,
    val output: String,
    val success: Boolean,
    val timestampMs: Long
)

enum class QdlSessionState {
    DISCONNECTED,
    PERMISSION_REQUIRED,
    SAHARA_HANDSHAKE,
    UPLOADING_PROGRAMMER,
    FIREHOSE_READY,
    FASTBOOT_READY,
    BUSY,
    ERROR
}

@Immutable
data class DeviceHardwareInfo(
    val socName: String = "Unknown",
    val msmHwid: String = "--",
    val serialHex: String = "--",
    val oemPkHash: String = "--",
    val storageType: String = "ufs",
    val sectorSizeBytes: Int = 4096,
    val totalBlocks: Long = 0L,
    val lunCount: Int = 6,
    val activeSlot: String = "a",
    val bootloaderUnlocked: Boolean? = null
) {
    val totalStorageGb: Double
        get() = (totalBlocks.toDouble() * sectorSizeBytes.toDouble()) / (1024.0 * 1024.0 * 1024.0)
}

@Immutable
data class GptPartition(
    val lun: Int,
    val index: Int,
    val name: String,
    val typeGuid: String,
    val uniqueGuid: String,
    val startSector: Long,
    val numSectors: Long,
    val sectorSize: Int,
    val attributes: Long,
    val isCritical: Boolean = false
) {
    val sizeBytes: Long get() = numSectors * sectorSize.toLong()
}

enum class FlashItemStatus {
    READY,
    MISSING_FILE,
    FLASHING,
    VERIFYING,
    VERIFIED,
    FAILED,
    SKIPPED
}

@Immutable
data class XmlManifestFile(
    val id: String,
    val name: String,
    val uriString: String? = null,
    val sizeBytes: Long = 0L,
    val isPatch: Boolean = false,
    val programCount: Int = 0,
    val patchCount: Int = 0,
    val selected: Boolean = true
)

@Immutable
data class FlashProgramItem(
    val id: String,
    val lun: Int,
    val label: String,
    val filename: String,
    val startSector: Long,
    val numSectors: Long,
    val sectorSize: Int,
    val isSparse: Boolean,
    val sourceXmlName: String = "",
    val fileUriString: String? = null,
    val fileSizeBytes: Long = 0L,
    val status: FlashItemStatus = FlashItemStatus.READY,
    val sha256Expected: String? = null,
    val sha256Actual: String? = null,
    val selected: Boolean = true
)

@Immutable
data class PatchItem(
    val lun: Int,
    val startSector: String,
    val byteOffset: Int,
    val sizeInBytes: Int,
    val value: String,
    val what: String,
    val sourceXmlName: String = ""
)

@Immutable
data class BackupRecord(
    val id: String,
    val partitionName: String,
    val lun: Int,
    val sizeBytes: Long,
    val sha256Hex: String,
    val verified: Boolean,
    val timestampMs: Long,
    val outputUriString: String
)

enum class LogLevel {
    DEBUG,
    INFO,
    TX,
    RX,
    WARN,
    ERROR,
    SUCCESS
}

@Immutable
data class LogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String
)

enum class OneClickStage {
    USB_HANDSHAKE,
    SAHARA_UPLOAD,
    FIREHOSE_INIT,
    BACKUP_CRITICAL,
    FLASH_FIRMWARE,
    VERIFY_SHA256,
    SAFE_REBOOT
}

enum class OneClickStageStatus {
    PENDING,
    RUNNING,
    DONE,
    SKIPPED,
    FAILED
}

@Immutable
data class OneClickStepProgress(
    val stage: OneClickStage,
    val status: OneClickStageStatus = OneClickStageStatus.PENDING,
    val detail: String = ""
)

enum class AppLanguage(val code: String, val nativeLabel: String, val englishLabel: String) {
    ENGLISH("en", "English", "English"),
    SIMPLIFIED_CHINESE("zh-CN", "简体中文", "Simplified Chinese"),
    TRADITIONAL_CHINESE("zh-TW", "繁體中文", "Traditional Chinese"),
    JAPANESE("ja", "日本語", "Japanese"),
    KOREAN("ko", "한국어", "Korean"),
    SPANISH("es", "Español", "Spanish"),
    RUSSIAN("ru", "Русский", "Russian"),
    GERMAN("de", "Deutsch", "German")
}
