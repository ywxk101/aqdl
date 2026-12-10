package com.example.qdl.engine

import android.content.Context
import android.net.Uri
import com.example.qdl.data.SafFirmwareLoader
import com.example.qdl.data.UserSettings
import com.example.qdl.driver.QdlTransport
import com.example.qdl.driver.UsbHostController
import com.example.qdl.driver.VirtualFastbootTransport
import com.example.qdl.driver.VirtualQdlTargetTransport
import com.example.qdl.model.*
import com.example.qdl.protocol.FastbootProtocol
import com.example.qdl.protocol.FirehoseProtocol
import com.example.qdl.protocol.GptParser
import com.example.qdl.protocol.SaharaProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.UUID

class QdlEngineService(
    private val context: Context,
    private val usbHost: UsbHostController,
    private val safLoader: SafFirmwareLoader,
    private val log: (LogLevel, String, String) -> Unit
) {

    data class HandshakeResult(
        val hardwareInfo: DeviceHardwareInfo,
        val partitions: List<GptPartition>,
        val maxPayloadToTarget: Int
    )

    private fun openQdlTransport(
        device: ConnectedUsbDevice,
        dryRun: Boolean,
        storageType: String
    ): QdlTransport {
        return if (dryRun) {
            log(LogLevel.WARN, "模拟空刷", "已启用虚拟 EDL 9008 通道 (${storageType.uppercase()})，不触碰任何真实设备")
            VirtualQdlTargetTransport(initialStorageType = storageType)
        } else {
            usbHost.openTransport(device.deviceId)
        }
    }

    private fun openFastbootTransport(
        device: ConnectedUsbDevice,
        dryRun: Boolean,
        storageType: String
    ): QdlTransport {
        return if (dryRun) {
            log(LogLevel.WARN, "模拟空刷", "已启用虚拟 Fastboot 通道 (${storageType.uppercase()})，不触碰任何真实设备")
            VirtualFastbootTransport(storageType = storageType)
        } else {
            usbHost.openTransport(device.deviceId)
        }
    }

    suspend fun connectSaharaAndReadPartitions(
        device: ConnectedUsbDevice,
        programmerUri: Uri?,
        settings: UserSettings,
        onProgress: (Float, String) -> Unit
    ): HandshakeResult = withContext(Dispatchers.IO) {
        var tempProg: File? = null
        var transport: QdlTransport? = null
        try {
            onProgress(0.05f, "正在打开连接 ${device.vidHex}:${device.pidHex}")
            transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)

            val sahara = SaharaProtocol(transport, log)
            val ids = if (programmerUri != null) {
                tempProg = safLoader.copyUriToTempFile(programmerUri, "qdl_prog")
                val progSize = tempProg.length()
                if (transport is VirtualQdlTargetTransport) {
                    transport.setExpectedProgrammerSize(progSize.toInt())
                }
                log(LogLevel.INFO, "QDL", "已加载引导文件 (${progSize / 1024} KB)")
                RandomAccessFile(tempProg, "r").use { raf ->
                    sahara.uploadProgrammer(
                        programmerSize = progSize,
                        source = SaharaProtocol.FileChannelProgrammerSource(raf),
                        probeCommandIds = settings.probeSaharaIds
                    ) { sent, total ->
                        val frac = if (total > 0) sent.toFloat() / total.toFloat() else 0f
                        onProgress(0.1f + frac * 0.45f, "Sahara 上传引导 ${sent / 1024}/${total / 1024} KB")
                    }
                }
            } else if (settings.dryRunMode) {
                val virtualProg = ByteArray(8192) { 0x51 }
                if (transport is VirtualQdlTargetTransport) {
                    transport.setExpectedProgrammerSize(virtualProg.size)
                }
                log(LogLevel.WARN, "模拟空刷", "未选真实引导文件，使用 8 KB 虚拟引导演练 Sahara 握手 (${settings.preferredStorage.uppercase()})")
                sahara.uploadProgrammer(
                    programmerSize = virtualProg.size.toLong(),
                    source = SaharaProtocol.ByteArrayProgrammerSource(virtualProg),
                    probeCommandIds = settings.probeSaharaIds
                ) { sent, total ->
                    val frac = if (total > 0) sent.toFloat() / total.toFloat() else 0f
                    onProgress(0.1f + frac * 0.45f, "Sahara 模拟上传 ${sent / 1024}/${total / 1024} KB")
                }
            } else {
                throw QdlProtocolException(QdlError.saharaProgrammerRejected(0x01))
            }

            onProgress(0.60f, "正在初始化 Firehose (${settings.preferredStorage.uppercase()})")
            val firehose = FirehoseProtocol(transport, log)
            val storageCfg = firehose.configure(
                preferredMemory = settings.preferredStorage,
                maxPayloadBytes = settings.maxPayloadKb * 1024
            )

            val allPartitions = mutableListOf<GptPartition>()
            val lunLimit = if (storageCfg.memoryName.equals("emmc", ignoreCase = true)) 1 else 6
            for (lun in 0 until lunLimit) {
                onProgress(0.65f + (lun.toFloat() / lunLimit) * 0.30f, "读取 GPT 分区表 LUN $lun")
                val rawGpt = runCatching {
                    firehose.readSectorsToBytes(
                        lun = lun,
                        startSector = 0,
                        numSectors = 6,
                        sectorSize = storageCfg.sectorSizeBytes
                    )
                }.getOrNull() ?: continue
                val parsed = GptParser.parseGpt(lun, storageCfg.sectorSizeBytes, rawGpt)
                allPartitions.addAll(parsed)
            }

            log(
                LogLevel.SUCCESS,
                "GPT",
                "已解析 ${allPartitions.size} 个分区 (${storageCfg.memoryName.uppercase()}, 共 $lunLimit 个 LUN)"
            )
            onProgress(1.0f, "Firehose 与 GPT 分区表就绪")

            HandshakeResult(
                hardwareInfo = DeviceHardwareInfo(
                    socName = device.driverProfile.vendorName,
                    msmHwid = ids.msmHwid,
                    serialHex = ids.serialHex,
                    oemPkHash = ids.oemPkHash,
                    storageType = storageCfg.memoryName,
                    sectorSizeBytes = storageCfg.sectorSizeBytes,
                    totalBlocks = storageCfg.totalBlocks,
                    lunCount = lunLimit
                ),
                partitions = allPartitions,
                maxPayloadToTarget = storageCfg.maxPayloadToTarget
            )
        } finally {
            transport?.close()
            tempProg?.delete()
        }
    }

    suspend fun flashFirmwareItems(
        device: ConnectedUsbDevice,
        programmerUri: Uri?,
        items: List<FlashProgramItem>,
        patches: List<PatchItem>,
        settings: UserSettings,
        payloadSizeToTarget: Int,
        onItemUpdate: (FlashProgramItem) -> Unit,
        onProgress: (Float, String, Double) -> Unit
    ): List<FlashProgramItem> = withContext(Dispatchers.IO) {
        if (!settings.dryRunMode) {
            val missingSelected = items.filter { it.selected && it.fileUriString == null }
            if (missingSelected.isNotEmpty()) {
                val names = missingSelected.take(4).joinToString(", ") { "${it.label}(${it.filename})" }
                throw QdlProtocolException(
                    QdlError.firmwareParseError("已勾选的以下条目尚未关联镜像文件: $names")
                )
            }
        }

        var tempProg: File? = null
        var transport: QdlTransport? = null
        val updated = items.toMutableList()
        try {
            transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)

            if (programmerUri != null) {
                tempProg = safLoader.copyUriToTempFile(programmerUri, "qdl_prog")
                if (transport is VirtualQdlTargetTransport) {
                    transport.setExpectedProgrammerSize(tempProg.length().toInt())
                }
                val sahara = SaharaProtocol(transport, log)
                runCatching {
                    RandomAccessFile(tempProg, "r").use { raf ->
                        sahara.uploadProgrammer(
                            programmerSize = tempProg.length(),
                            source = SaharaProtocol.FileChannelProgrammerSource(raf),
                            probeCommandIds = false
                        ) { sent, _ ->
                            val frac = if (tempProg.length() > 0) sent.toFloat() / tempProg.length() else 0f
                            onProgress(frac * 0.1f, "Sahara 上传引导 ${sent / 1024}KB", 0.0)
                        }
                    }
                }.onFailure {
                    log(LogLevel.INFO, "QDL", "设备已在 Firehose 模式或跳过 Sahara: ${it.message}")
                }
            } else if (settings.dryRunMode && transport is VirtualQdlTargetTransport) {
                val virtualProg = ByteArray(8192) { 0x51 }
                transport.setExpectedProgrammerSize(virtualProg.size)
                SaharaProtocol(transport, log).uploadProgrammer(
                    programmerSize = virtualProg.size.toLong(),
                    source = SaharaProtocol.ByteArrayProgrammerSource(virtualProg),
                    probeCommandIds = false
                ) { _, _ -> }
            }

            val firehose = FirehoseProtocol(transport, log)
            val cfg = firehose.configure(
                preferredMemory = settings.preferredStorage,
                maxPayloadBytes = payloadSizeToTarget.coerceAtLeast(settings.maxPayloadKb * 1024)
            )

            val selected = if (settings.dryRunMode) {
                val chosen = items.filter { it.selected }
                if (chosen.isNotEmpty()) chosen else {
                    val isEmmc = cfg.memoryName.equals("emmc", ignoreCase = true)
                    listOf(
                        FlashProgramItem(
                            id = "dryrun_sample_boot",
                            lun = if (isEmmc) 0 else 4,
                            label = if (isEmmc) "boot (模拟演练)" else "boot_a (模拟演练)",
                            filename = "virtual_boot.img",
                            startSector = 34L,
                            numSectors = if (isEmmc) 16L else 4L,
                            sectorSize = cfg.sectorSizeBytes,
                            isSparse = false,
                            status = FlashItemStatus.READY,
                            selected = true
                        )
                    )
                }
            } else {
                items.filter { it.selected && it.fileUriString != null }
            }

            val totalCount = selected.size.coerceAtLeast(1)

            selected.forEachIndexed { idx, item ->
                val startNs = System.nanoTime()
                val flashingItem = item.copy(status = FlashItemStatus.FLASHING)
                onItemUpdate(flashingItem)

                val useVirtualPayload = settings.dryRunMode && item.fileUriString == null
                val effectiveSectorSize = cfg.sectorSizeBytes.coerceAtLeast(512)
                val effectiveNumSectors = if (useVirtualPayload) {
                    if (effectiveSectorSize == 512) 16L else 4L
                } else {
                    item.numSectors.coerceAtLeast(1L)
                }

                val actualSha256 = if (useVirtualPayload) {
                    val sampleBytes = ByteArray((effectiveNumSectors * effectiveSectorSize).toInt()) { i ->
                        ((i + item.lun + idx) and 0xFF).toByte()
                    }
                    log(
                        LogLevel.WARN,
                        "模拟空刷",
                        "使用 ${sampleBytes.size / 1024}KB (${cfg.memoryName.uppercase()}) 虚拟数据流演练烧录 ${item.label}"
                    )
                    ByteArrayInputStream(sampleBytes).use { stream ->
                        firehose.programStream(
                            lun = item.lun,
                            startSector = item.startSector,
                            numSectors = effectiveNumSectors,
                            sectorSize = effectiveSectorSize,
                            payloadSizeToTarget = cfg.maxPayloadToTarget,
                            inputStream = stream,
                            isSparse = false
                        ) { written, total ->
                            val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            val speedMbps = (written.toDouble() / (1024.0 * 1024.0)) / elapsedSec
                            val itemFrac = if (total > 0) written.toFloat() / total.toFloat() else 0f
                            val overall = 0.1f + ((idx + itemFrac) / totalCount) * 0.8f
                            onProgress(overall, "模拟烧录 ${item.label} (LUN${item.lun})", speedMbps)
                        }
                    }
                } else {
                    val uri = Uri.parse(item.fileUriString!!)
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        firehose.programStream(
                            lun = item.lun,
                            startSector = item.startSector,
                            numSectors = effectiveNumSectors,
                            sectorSize = effectiveSectorSize,
                            payloadSizeToTarget = cfg.maxPayloadToTarget,
                            inputStream = stream,
                            isSparse = item.isSparse
                        ) { written, total ->
                            val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            val speedMbps = (written.toDouble() / (1024.0 * 1024.0)) / elapsedSec
                            val itemFrac = if (total > 0) written.toFloat() / total.toFloat() else 0f
                            val overall = 0.1f + ((idx + itemFrac) / totalCount) * 0.8f
                            val verb = if (settings.dryRunMode) "模拟烧录" else "正在烧录"
                            onProgress(overall, "$verb ${item.label} (LUN${item.lun})", speedMbps)
                        }
                    } ?: throw QdlProtocolException(QdlError.storageIoError("无法打开文件 ${item.filename}"))
                }

                var finalStatus = FlashItemStatus.VERIFIED
                if (settings.autoVerifySha256) {
                    onItemUpdate(flashingItem.copy(status = FlashItemStatus.VERIFYING, sha256Actual = actualSha256))
                    val targetDigest = firehose.getSha256Digest(
                        lun = item.lun,
                        startSector = item.startSector,
                        numSectors = effectiveNumSectors,
                        sectorSize = effectiveSectorSize
                    )
                    if (targetDigest != null && !targetDigest.equals(actualSha256, ignoreCase = true)) {
                        val failed = item.copy(
                            status = FlashItemStatus.FAILED,
                            sha256Expected = actualSha256,
                            sha256Actual = targetDigest
                        )
                        onItemUpdate(failed)
                        throw QdlProtocolException(
                            QdlError.verificationMismatch(item.label, actualSha256, targetDigest)
                        )
                    }
                    if (item.sha256Expected != null && !item.sha256Expected.equals(actualSha256, ignoreCase = true)) {
                        val failed = item.copy(
                            status = FlashItemStatus.FAILED,
                            sha256Expected = item.sha256Expected,
                            sha256Actual = actualSha256
                        )
                        onItemUpdate(failed)
                        throw QdlProtocolException(
                            QdlError.verificationMismatch(item.label, item.sha256Expected, actualSha256)
                        )
                    }
                    log(LogLevel.SUCCESS, "校验", "${item.label} SHA-256 校验通过: ${actualSha256.take(16)}...")
                    finalStatus = FlashItemStatus.VERIFIED
                }

                val doneItem = item.copy(
                    status = finalStatus,
                    sha256Actual = actualSha256
                )
                onItemUpdate(doneItem)
                val replaceIdx = updated.indexOfFirst { it.id == item.id }
                if (replaceIdx >= 0) updated[replaceIdx] = doneItem
            }

            patches.forEachIndexed { pIdx, patch ->
                onProgress(
                    0.92f + (pIdx.toFloat() / patches.size.coerceAtLeast(1)) * 0.06f,
                    "应用补丁: ${patch.what}",
                    0.0
                )
                firehose.applyPatch(
                    lun = patch.lun,
                    startSector = patch.startSector,
                    byteOffset = patch.byteOffset,
                    sizeInBytes = patch.sizeInBytes,
                    value = patch.value,
                    sectorSize = cfg.sectorSizeBytes
                )
            }

            onProgress(
                1.0f,
                if (settings.dryRunMode) "模拟空刷与 SHA-256 校验完成" else "烧录与 SHA-256 校验完成",
                0.0
            )
            updated
        } finally {
            transport?.close()
            tempProg?.delete()
        }
    }

    suspend fun flashSinglePartitionEdl(
        device: ConnectedUsbDevice,
        programmerUri: Uri?,
        partition: GptPartition,
        imageUri: Uri?,
        settings: UserSettings,
        onProgress: (Float, String, Double) -> Unit
    ): String = withContext(Dispatchers.IO) {
        var tempProg: File? = null
        var transport: QdlTransport? = null
        try {
            transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)
            if (transport is VirtualQdlTargetTransport) {
                if (programmerUri != null) {
                    tempProg = safLoader.copyUriToTempFile(programmerUri, "qdl_prog")
                    transport.setExpectedProgrammerSize(tempProg.length().toInt())
                }
                transport.skipSaharaForCommandSession()
            } else if (programmerUri != null) {
                tempProg = safLoader.copyUriToTempFile(programmerUri, "qdl_prog")
                val sahara = SaharaProtocol(transport, log)
                runCatching {
                    RandomAccessFile(tempProg, "r").use { raf ->
                        sahara.uploadProgrammer(
                            programmerSize = tempProg.length(),
                            source = SaharaProtocol.FileChannelProgrammerSource(raf),
                            probeCommandIds = false
                        ) { _, _ -> }
                    }
                }
            }

            val firehose = FirehoseProtocol(transport, log)
            val cfg = firehose.configure(
                preferredMemory = settings.preferredStorage,
                maxPayloadBytes = settings.maxPayloadKb * 1024
            )
            val startNs = System.nanoTime()
            val effectiveSectorSize = partition.sectorSize.coerceAtLeast(cfg.sectorSizeBytes)
            val effectiveNumSectors = if (imageUri == null && settings.dryRunMode) {
                partition.numSectors.coerceAtMost(64L).coerceAtLeast(1L)
            } else {
                partition.numSectors.coerceAtLeast(1L)
            }

            val sha256 = if (imageUri == null) {
                if (!settings.dryRunMode) {
                    throw QdlProtocolException(QdlError.storageIoError("请选择要刷入 ${partition.name} 的镜像文件"))
                }
                val dummy = ByteArray((effectiveNumSectors * effectiveSectorSize).toInt().coerceAtMost(262144)) { i ->
                    ((i + partition.lun) and 0xFF).toByte()
                }
                ByteArrayInputStream(dummy).use { stream ->
                    firehose.programStream(
                        lun = partition.lun,
                        startSector = partition.startSector,
                        numSectors = (dummy.size / effectiveSectorSize).toLong().coerceAtLeast(1L),
                        sectorSize = effectiveSectorSize,
                        payloadSizeToTarget = cfg.maxPayloadToTarget,
                        inputStream = stream,
                        isSparse = false
                    ) { written, total ->
                        val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val speed = (written.toDouble() / (1024.0 * 1024.0)) / sec
                        onProgress(if (total > 0) written.toFloat() / total else 0f, "模拟刷写分区 ${partition.name}", speed)
                    }
                }
            } else {
                val isSparse = safLoader.checkIsSparse(imageUri)
                context.contentResolver.openInputStream(imageUri)?.use { stream ->
                    firehose.programStream(
                        lun = partition.lun,
                        startSector = partition.startSector,
                        numSectors = effectiveNumSectors,
                        sectorSize = effectiveSectorSize,
                        payloadSizeToTarget = cfg.maxPayloadToTarget,
                        inputStream = stream,
                        isSparse = isSparse
                    ) { written, total ->
                        val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val speed = (written.toDouble() / (1024.0 * 1024.0)) / sec
                        onProgress(if (total > 0) written.toFloat() / total else 0f, "正在刷写分区 ${partition.name}", speed)
                    }
                } ?: throw QdlProtocolException(QdlError.storageIoError("无法读取镜像文件"))
            }

            if (settings.autoVerifySha256) {
                val verifySectors = if (imageUri == null && settings.dryRunMode) {
                    ((partition.numSectors * effectiveSectorSize).coerceAtMost(262144L) / effectiveSectorSize).coerceAtLeast(1L)
                } else effectiveNumSectors
                val targetDigest = firehose.getSha256Digest(
                    lun = partition.lun,
                    startSector = partition.startSector,
                    numSectors = verifySectors,
                    sectorSize = effectiveSectorSize
                )
                if (targetDigest != null && !targetDigest.equals(sha256, ignoreCase = true)) {
                    throw QdlProtocolException(QdlError.verificationMismatch(partition.name, sha256, targetDigest))
                }
                log(LogLevel.SUCCESS, "分区刷写", "${partition.name} 刷写并校验完成 SHA-256: ${sha256.take(16)}...")
            }
            sha256
        } finally {
            transport?.close()
            tempProg?.delete()
        }
    }

    suspend fun eraseSinglePartitionEdl(
        device: ConnectedUsbDevice,
        partition: GptPartition,
        settings: UserSettings
    ) = withContext(Dispatchers.IO) {
        var transport: QdlTransport? = null
        try {
            transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)
            if (transport is VirtualQdlTargetTransport) {
                transport.skipSaharaForCommandSession()
            }
            val firehose = FirehoseProtocol(transport, log)
            firehose.configure(
                preferredMemory = settings.preferredStorage,
                maxPayloadBytes = settings.maxPayloadKb * 1024
            )
            firehose.eraseSectors(
                lun = partition.lun,
                startSector = partition.startSector,
                numSectors = partition.numSectors,
                sectorSize = partition.sectorSize
            )
        } finally {
            transport?.close()
        }
    }

    suspend fun backupPartition(
        device: ConnectedUsbDevice,
        partition: GptPartition,
        backupTreeUri: Uri?,
        settings: UserSettings,
        onProgress: (Float, String, Double) -> Unit
    ): BackupRecord = withContext(Dispatchers.IO) {
        var transport: QdlTransport? = null
        try {
            transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)
            if (transport is VirtualQdlTargetTransport) {
                transport.skipSaharaForCommandSession()
            }
            val firehose = FirehoseProtocol(transport, log)
            firehose.configure(
                preferredMemory = settings.preferredStorage,
                maxPayloadBytes = settings.maxPayloadKb * 1024
            )

            val filename = "${partition.name}_lun${partition.lun}_${System.currentTimeMillis()}.img"
            val outUri: Uri = if (backupTreeUri != null) {
                safLoader.createBackupDocument(backupTreeUri, filename)
            } else {
                val appBackupDir = File(context.filesDir, "backups").apply { mkdirs() }
                Uri.fromFile(File(appBackupDir, filename))
            }

            val startNs = System.nanoTime()
            val sha256 = if (outUri.scheme == "file") {
                FileOutputStream(File(outUri.path!!)).use { out ->
                    firehose.readSectors(
                        lun = partition.lun,
                        startSector = partition.startSector,
                        numSectors = partition.numSectors,
                        sectorSize = partition.sectorSize,
                        outputStream = out
                    ) { read, total ->
                        val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val speed = (read.toDouble() / (1024.0 * 1024.0)) / sec
                        onProgress(
                            if (total > 0) read.toFloat() / total else 0f,
                            "正在备份 ${partition.name}",
                            speed
                        )
                    }
                }
            } else {
                context.contentResolver.openOutputStream(outUri)?.use { out ->
                    firehose.readSectors(
                        lun = partition.lun,
                        startSector = partition.startSector,
                        numSectors = partition.numSectors,
                        sectorSize = partition.sectorSize,
                        outputStream = out
                    ) { read, total ->
                        val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val speed = (read.toDouble() / (1024.0 * 1024.0)) / sec
                        onProgress(
                            if (total > 0) read.toFloat() / total else 0f,
                            "正在备份 ${partition.name}",
                            speed
                        )
                    }
                } ?: throw QdlProtocolException(QdlError.storageIoError("无法写入备份输出流"))
            }

            var verified = true
            if (settings.autoVerifySha256) {
                val fileSha = if (outUri.scheme == "file") {
                    java.security.MessageDigest.getInstance("SHA-256").apply {
                        File(outUri.path!!).inputStream().use { inp ->
                            val b = ByteArray(65536)
                            while (true) {
                                val n = inp.read(b)
                                if (n <= 0) break
                                update(b, 0, n)
                            }
                        }
                    }.digest().joinToString("") { "%02x".format(it) }
                } else {
                    safLoader.computeSha256(outUri)
                }
                verified = fileSha.equals(sha256, ignoreCase = true)
                if (!verified) {
                    throw QdlProtocolException(
                        QdlError.verificationMismatch(partition.name, sha256, fileSha)
                    )
                }
                log(LogLevel.SUCCESS, "备份", "${partition.name} SHA-256 校验通过: ${sha256.take(16)}...")
            }

            BackupRecord(
                id = UUID.randomUUID().toString(),
                partitionName = partition.name,
                lun = partition.lun,
                sizeBytes = partition.sizeBytes,
                sha256Hex = sha256,
                verified = verified,
                timestampMs = System.currentTimeMillis(),
                outputUriString = outUri.toString()
            )
        } finally {
            transport?.close()
        }
    }

    suspend fun performFastbootAction(
        device: ConnectedUsbDevice,
        action: String,
        settings: UserSettings
    ): Map<String, String> = withContext(Dispatchers.IO) {
        var transport: QdlTransport? = null
        try {
            transport = openFastbootTransport(device, settings.dryRunMode, settings.preferredStorage)
            val fb = FastbootProtocol(transport, log)
            when (action) {
                "query" -> fb.getAllVars()
                "unlock" -> {
                    fb.flashingUnlock(critical = false)
                    fb.getAllVars()
                }
                "unlock_critical" -> {
                    fb.flashingUnlock(critical = true)
                    fb.getAllVars()
                }
                "lock" -> {
                    fb.flashingLock()
                    fb.getAllVars()
                }
                "oem_unlock" -> {
                    fb.oemUnlock()
                    fb.getAllVars()
                }
                "oem_device_info" -> {
                    val res = fb.oemDeviceInfo()
                    mapOf("device-info" to (res.infoLines + res.payload).filter { it.isNotBlank() }.joinToString(" | "))
                }
                "unlock_ability" -> {
                    val res = fb.getUnlockAbility()
                    mapOf("unlock_ability" to (res.infoLines + res.payload).filter { it.isNotBlank() }.joinToString(" "))
                }
                "unlock_data" -> {
                    val res = fb.oemGetUnlockData()
                    mapOf("unlock_data" to (res.infoLines + res.payload).filter { it.isNotBlank() }.joinToString(" "))
                }
                "set_active_a" -> {
                    fb.setActiveSlot("a")
                    fb.getAllVars()
                }
                "set_active_b" -> {
                    fb.setActiveSlot("b")
                    fb.getAllVars()
                }
                "reboot_bootloader" -> {
                    fb.rebootBootloader()
                    emptyMap()
                }
                "reboot_recovery" -> {
                    fb.rebootRecovery()
                    emptyMap()
                }
                "reboot_fastbootd" -> {
                    fb.rebootFastbootd()
                    emptyMap()
                }
                "reboot_edl" -> {
                    fb.rebootEdl()
                    emptyMap()
                }
                "reboot" -> {
                    fb.reboot()
                    emptyMap()
                }
                else -> emptyMap()
            }
        } finally {
            transport?.close()
        }
    }

    suspend fun flashPartitionFastboot(
        device: ConnectedUsbDevice,
        partitionName: String,
        imageUri: Uri?,
        settings: UserSettings,
        onProgress: (Float, String, Double) -> Unit
    ): String = withContext(Dispatchers.IO) {
        var transport: QdlTransport? = null
        try {
            transport = openFastbootTransport(device, settings.dryRunMode, settings.preferredStorage)
            val fb = FastbootProtocol(transport, log)
            val startNs = System.nanoTime()

            if (imageUri == null) {
                if (!settings.dryRunMode) {
                    throw QdlProtocolException(QdlError.storageIoError("请选择要通过 Fastboot 刷入 $partitionName 的镜像"))
                }
                val virtualImg = ByteArray(65536) { (it and 0xFF).toByte() }
                ByteArrayInputStream(virtualImg).use { stream ->
                    fb.flashPartition(partitionName, stream, virtualImg.size.toLong()) { sent, total ->
                        val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val speed = (sent.toDouble() / (1024.0 * 1024.0)) / sec
                        onProgress(if (total > 0) sent.toFloat() / total else 0f, "Fastboot 模拟刷写 $partitionName", speed)
                    }
                }
            } else {
                val entry = safLoader.inspectSingleFile(imageUri)
                val size = if (entry.sizeBytes > 0L) {
                    entry.sizeBytes
                } else {
                    context.contentResolver.openAssetFileDescriptor(imageUri, "r")?.use { it.length } ?: 0L
                }
                if (size <= 0L) {
                    throw QdlProtocolException(QdlError.storageIoError("无法确定镜像文件大小: ${entry.name}"))
                }
                context.contentResolver.openInputStream(imageUri)?.use { stream ->
                    fb.flashPartition(partitionName, stream, size) { sent, total ->
                        val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                        val speed = (sent.toDouble() / (1024.0 * 1024.0)) / sec
                        onProgress(if (total > 0) sent.toFloat() / total else 0f, "Fastboot 正在刷写 $partitionName", speed)
                    }
                } ?: throw QdlProtocolException(QdlError.storageIoError("无法打开镜像文件 ${entry.name}"))
            }
        } finally {
            transport?.close()
        }
    }

    suspend fun erasePartitionFastboot(
        device: ConnectedUsbDevice,
        partitionName: String,
        settings: UserSettings
    ) = withContext(Dispatchers.IO) {
        var transport: QdlTransport? = null
        try {
            transport = openFastbootTransport(device, settings.dryRunMode, settings.preferredStorage)
            val fb = FastbootProtocol(transport, log)
            fb.erasePartition(partitionName)
        } finally {
            transport?.close()
        }
    }

    suspend fun executeCustomCommand(
        device: ConnectedUsbDevice,
        channel: CommandChannel,
        rawCommand: String,
        settings: UserSettings
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim()
        val effectiveChannel = when (channel) {
            CommandChannel.FIREHOSE -> CommandChannel.FIREHOSE
            CommandChannel.FASTBOOT -> CommandChannel.FASTBOOT
            CommandChannel.AUTO -> when {
                cmd.startsWith("<") -> CommandChannel.FIREHOSE
                cmd.startsWith("fastboot ", ignoreCase = true) ||
                    cmd.startsWith("getvar", ignoreCase = true) ||
                    cmd.startsWith("oem ", ignoreCase = true) ||
                    cmd.startsWith("flashing ", ignoreCase = true) ||
                    cmd.startsWith("erase:", ignoreCase = true) ||
                    cmd.startsWith("erase ", ignoreCase = true) ||
                    cmd.startsWith("set_active", ignoreCase = true) ||
                    cmd.startsWith("reboot", ignoreCase = true) -> CommandChannel.FASTBOOT
                device.driverProfile.supportsFastboot && !device.driverProfile.supportsFirehose -> CommandChannel.FASTBOOT
                else -> CommandChannel.FIREHOSE
            }
        }

        var transport: QdlTransport? = null
        try {
            if (effectiveChannel == CommandChannel.FIREHOSE) {
                transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)
                if (transport is VirtualQdlTargetTransport) {
                    transport.skipSaharaForCommandSession()
                }
                val firehose = FirehoseProtocol(transport, log)
                if (settings.dryRunMode && !cmd.contains("<configure")) {
                    firehose.configure(settings.preferredStorage, settings.maxPayloadKb * 1024)
                }
                val resp = firehose.sendCustomXml(cmd)
                val lines = buildList {
                    addAll(resp.logs)
                    add("ACK=${resp.ack} | ${resp.rawXml.take(400)}")
                }
                resp.ack to lines.joinToString("\n")
            } else {
                val normalizedFb = normalizeFastbootCommand(cmd)
                transport = openFastbootTransport(device, settings.dryRunMode, settings.preferredStorage)
                val fb = FastbootProtocol(transport, log)
                val res = fb.command(normalizedFb, timeoutMs = 10000)
                val lines = buildList {
                    res.infoLines.forEach { add("INFO: $it") }
                    add((if (res.ok) "OKAY " else "FAIL ") + res.payload)
                }
                res.ok to lines.joinToString("\n")
            }
        } finally {
            transport?.close()
        }
    }

    private fun normalizeFastbootCommand(input: String): String {
        var s = input.trim()
        if (s.startsWith("fastboot ", ignoreCase = true)) {
            s = s.substring(9).trim()
        }
        return when {
            s.startsWith("getvar ", ignoreCase = true) -> "getvar:${s.substring(7).trim()}"
            s.startsWith("erase ", ignoreCase = true) -> "erase:${s.substring(6).trim()}"
            s.startsWith("set_active ", ignoreCase = true) -> "set_active:${s.substring(11).trim()}"
            s.equals("reboot bootloader", ignoreCase = true) -> "reboot-bootloader"
            s.equals("reboot recovery", ignoreCase = true) -> "reboot-recovery"
            s.equals("reboot fastboot", ignoreCase = true) -> "reboot-fastboot"
            s.equals("reboot edl", ignoreCase = true) -> "reboot-edl"
            else -> s
        }
    }

    suspend fun switchActiveSlotAndReboot(
        device: ConnectedUsbDevice,
        targetLun: Int,
        rebootAfter: Boolean,
        settings: UserSettings
    ) = withContext(Dispatchers.IO) {
        var transport: QdlTransport? = null
        try {
            transport = openQdlTransport(device, settings.dryRunMode, settings.preferredStorage)
            if (transport is VirtualQdlTargetTransport) {
                transport.skipSaharaForCommandSession()
            }
            val firehose = FirehoseProtocol(transport, log)
            firehose.configure(
                preferredMemory = settings.preferredStorage,
                maxPayloadBytes = settings.maxPayloadKb * 1024
            )
            firehose.setBootableStorageDrive(targetLun)
            log(LogLevel.SUCCESS, "槽位", "已设置启动 LUN=$targetLun")
            if (rebootAfter) {
                firehose.powerReset(delayInSeconds = 1)
                log(LogLevel.INFO, "电源", "已发送 Firehose 重启指令")
            }
        } finally {
            transport?.close()
        }
    }
}
