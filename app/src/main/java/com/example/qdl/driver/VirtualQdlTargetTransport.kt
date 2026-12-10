package com.example.qdl.driver

import com.example.qdl.protocol.SaharaProtocol
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlin.math.min

/**
 * In-memory virtual Qualcomm EDL 9008 (Sahara v2 + Firehose XML) target responder
 * for safe dry-run protocol testing without touching physical hardware.
 */
class VirtualQdlTargetTransport(
    initialStorageType: String = "ufs"
) : QdlTransport {

    private enum class Phase {
        SAHARA_INIT,
        SAHARA_WAIT_HELLO_RESP,
        SAHARA_CMD_MODE,
        SAHARA_TX_PROG,
        SAHARA_WAIT_DONE,
        FIREHOSE_XML,
        FIREHOSE_PROGRAM_RAW
    }

    override val maxPacketSize: Int = 512

    private var phase = Phase.SAHARA_INIT
    private var programmerBytesExpected = 4096
    private var programmerOffset = 0
    private var pendingExecCmd = 0
    private var activeStorageType = if (initialStorageType.equals("emmc", ignoreCase = true)) "emmc" else "ufs"

    private val txQueue = ArrayDeque<ByteArray>()
    private val xmlBuffer = StringBuilder()

    // Active Firehose <program> reception state
    private var progLun = 0
    private var progStartSector = 0L
    private var progNumSectors = 0L
    private var progExpectedBytes = 0L
    private var progReceivedBytes = 0L
    private var progDigest = MessageDigest.getInstance("SHA-256")
    private val writtenDigests = mutableMapOf<Triple<Int, Long, Long>, String>()

    override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        if (phase == Phase.SAHARA_INIT) {
            enqueueSaharaHello(SaharaProtocol.MODE_IMAGE_TX_PENDING)
            phase = Phase.SAHARA_WAIT_HELLO_RESP
        }
        val next = txQueue.removeFirstOrNull() ?: return 0
        val count = min(length, next.size)
        System.arraycopy(next, 0, buffer, 0, count)
        if (count < next.size) {
            txQueue.addFirst(next.copyOfRange(count, next.size))
        }
        return count
    }

    override fun write(data: ByteArray, length: Int, timeoutMs: Int, sendZlp: Boolean): Int {
        val slice = if (length == data.size) data else data.copyOf(length)
        when (phase) {
            Phase.SAHARA_WAIT_HELLO_RESP, Phase.SAHARA_CMD_MODE -> handleSaharaCommand(slice)
            Phase.SAHARA_TX_PROG -> handleSaharaProgrammerChunk(slice)
            Phase.SAHARA_WAIT_DONE -> handleSaharaDone(slice)
            Phase.FIREHOSE_XML -> handleFirehoseXml(slice)
            Phase.FIREHOSE_PROGRAM_RAW -> handleFirehoseRawData(slice)
            Phase.SAHARA_INIT -> Unit
        }
        return length
    }

    override fun close() {
        txQueue.clear()
    }

    fun setExpectedProgrammerSize(sizeBytes: Int) {
        programmerBytesExpected = sizeBytes.coerceAtLeast(16)
    }

    fun skipSaharaForCommandSession() {
        phase = Phase.FIREHOSE_XML
    }

    private fun handleSaharaCommand(bytes: ByteArray) {
        if (bytes.size < 8) return
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        bb.int // len
        when (cmd) {
            SaharaProtocol.CMD_HELLO_RESP -> {
                bb.int // version
                bb.int // minVersion
                bb.int // status
                val mode = bb.int
                if (mode == SaharaProtocol.MODE_COMMAND) {
                    phase = Phase.SAHARA_CMD_MODE
                    enqueuePacket(8) { it.putInt(SaharaProtocol.CMD_CMD_READY).putInt(8) }
                } else {
                    phase = Phase.SAHARA_TX_PROG
                    programmerOffset = 0
                    enqueueNextReadData()
                }
            }
            SaharaProtocol.CMD_EXEC -> {
                pendingExecCmd = bb.int
                val payload = execPayloadFor(pendingExecCmd)
                enqueuePacket(16) {
                    it.putInt(SaharaProtocol.CMD_EXEC_RESP)
                        .putInt(16)
                        .putInt(pendingExecCmd)
                        .putInt(payload.size)
                }
            }
            SaharaProtocol.CMD_EXEC_DATA -> {
                val reqCmd = bb.int
                txQueue.addLast(execPayloadFor(reqCmd))
            }
            SaharaProtocol.CMD_SWITCH_MODE -> {
                val targetMode = bb.int
                enqueueSaharaHello(targetMode)
                phase = Phase.SAHARA_WAIT_HELLO_RESP
            }
        }
    }

    private fun handleSaharaProgrammerChunk(bytes: ByteArray) {
        programmerOffset += bytes.size
        if (programmerOffset >= programmerBytesExpected) {
            enqueuePacket(16) {
                it.putInt(SaharaProtocol.CMD_END_IMAGE_TX)
                    .putInt(16)
                    .putInt(13)
                    .putInt(SaharaProtocol.STATUS_SUCCESS)
            }
            phase = Phase.SAHARA_WAIT_DONE
        } else {
            enqueueNextReadData()
        }
    }

    private fun handleSaharaDone(bytes: ByteArray) {
        if (bytes.size < 8) return
        val cmd = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
        if (cmd == SaharaProtocol.CMD_DONE) {
            enqueuePacket(12) {
                it.putInt(SaharaProtocol.CMD_DONE_RESP).putInt(12).putInt(0)
            }
            phase = Phase.FIREHOSE_XML
        }
    }

    private fun handleFirehoseXml(bytes: ByteArray) {
        xmlBuffer.append(String(bytes, Charsets.UTF_8))
        val text = xmlBuffer.toString()
        if (!text.contains("</data>")) return
        xmlBuffer.clear()

        when {
            text.contains("<configure") -> {
                val reqMem = Regex("""MemoryName="([^"]+)"""", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.get(1)
                if (reqMem != null) {
                    activeStorageType = if (reqMem.equals("emmc", ignoreCase = true)) "emmc" else "ufs"
                }
                val maxPayload = Regex("""MaxPayloadSizeToTargetInBytes="(\d+)"""")
                    .find(text)?.groupValues?.get(1) ?: "1048576"
                enqueueXml("""<data><log value="[DRY-RUN] Firehose configured MemoryName=$activeStorageType" /><response value="ACK" MaxPayloadSizeToTargetInBytes="$maxPayload" /></data>""")
            }
            text.contains("<getstorageinfo") -> {
                val isEmmc = activeStorageType == "emmc"
                val blkSize = if (isEmmc) 512 else 4096
                val numBlocks = if (isEmmc) 122142720L else 62500000L
                val tag = if (isEmmc) "eMMC" else "UFS"
                enqueueXml("""<data><log value="$tag Virtual Target block_size=$blkSize num_blocks=$numBlocks" /><response value="ACK" /></data>""")
            }
            text.contains("<nop") -> {
                enqueueXml("""<data><log value="[DRY-RUN] Firehose NOP OK ($activeStorageType)" /><response value="ACK" /></data>""")
            }
            text.contains("<read") -> {
                val defaultSector = if (activeStorageType == "emmc") 512 else 4096
                val lun = attrInt(text, "physical_partition_number", 0)
                val start = attrLong(text, "start_sector", 0L)
                val num = attrLong(text, "num_partition_sectors", 1L)
                val sectorSize = attrInt(text, "SECTOR_SIZE_IN_BYTES", defaultSector)

                enqueueXml("""<data><response value="ACK" rawmode="true" /></data>""")
                val dataBytes = if (start == 0L && num == 6L) {
                    buildVirtualGptSectors(lun, sectorSize, 6, activeStorageType == "emmc")
                } else {
                    ByteArray((num * sectorSize.toLong()).toInt().coerceAtMost(2 * 1024 * 1024)) { idx ->
                        ((idx + lun + start) and 0xFF).toByte()
                    }
                }
                var off = 0
                while (off < dataBytes.size) {
                    val len = min(16384, dataBytes.size - off)
                    txQueue.addLast(dataBytes.copyOfRange(off, off + len))
                    off += len
                }
                enqueueXml("""<data><response value="ACK" /></data>""")
            }
            text.contains("<program") -> {
                val defaultSector = if (activeStorageType == "emmc") 512 else 4096
                progLun = attrInt(text, "physical_partition_number", 0)
                progStartSector = attrLong(text, "start_sector", 0L)
                progNumSectors = attrLong(text, "num_partition_sectors", 1L)
                val sectorSize = attrInt(text, "SECTOR_SIZE_IN_BYTES", defaultSector)
                progExpectedBytes = progNumSectors * sectorSize.toLong()
                progReceivedBytes = 0L
                progDigest = MessageDigest.getInstance("SHA-256")
                phase = Phase.FIREHOSE_PROGRAM_RAW
                enqueueXml("""<data><response value="ACK" rawmode="true" /></data>""")
            }
            text.contains("<erase") -> {
                val lun = attrInt(text, "physical_partition_number", 0)
                val start = attrLong(text, "start_sector", 0L)
                val num = attrLong(text, "num_partition_sectors", 1L)
                writtenDigests.remove(Triple(lun, start, num))
                enqueueXml("""<data><log value="[DRY-RUN] Erased LUN$lun start=$start sectors=$num ($activeStorageType)" /><response value="ACK" /></data>""")
            }
            text.contains("<getsha256digest") -> {
                val lun = attrInt(text, "physical_partition_number", 0)
                val start = attrLong(text, "start_sector", 0L)
                val num = attrLong(text, "num_partition_sectors", 1L)
                val digest = writtenDigests[Triple(lun, start, num)]
                    ?: "0000000000000000000000000000000000000000000000000000000000000000"
                enqueueXml("""<data><log value="[DRY-RUN] SHA256: $digest" /><response value="ACK" /></data>""")
            }
            text.contains("<patch") ||
                text.contains("<setbootablestoragedrive") ||
                text.contains("<power") -> {
                enqueueXml("""<data><log value="[DRY-RUN] Command simulated OK ($activeStorageType)" /><response value="ACK" /></data>""")
            }
            else -> {
                enqueueXml("""<data><log value="[DRY-RUN] Custom Firehose XML ACK" /><response value="ACK" /></data>""")
            }
        }
    }

    private fun handleFirehoseRawData(bytes: ByteArray) {
        progDigest.update(bytes)
        progReceivedBytes += bytes.size
        if (progReceivedBytes >= progExpectedBytes) {
            val hex = progDigest.digest().joinToString("") { "%02x".format(it) }
            writtenDigests[Triple(progLun, progStartSector, progNumSectors)] = hex
            phase = Phase.FIREHOSE_XML
            enqueueXml("""<data><log value="[DRY-RUN] Programmed $progReceivedBytes bytes" /><response value="ACK" /></data>""")
        }
    }

    private fun enqueueSaharaHello(mode: Int) {
        enqueuePacket(48) {
            it.putInt(SaharaProtocol.CMD_HELLO)
                .putInt(48)
                .putInt(SaharaProtocol.SAHARA_VERSION)
                .putInt(SaharaProtocol.SAHARA_MIN_VERSION)
                .putInt(1024)
                .putInt(mode)
                .putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0)
        }
    }

    private fun enqueueNextReadData() {
        val chunkLen = min(4096, programmerBytesExpected - programmerOffset)
        enqueuePacket(20) {
            it.putInt(SaharaProtocol.CMD_READ_DATA)
                .putInt(20)
                .putInt(13)
                .putInt(programmerOffset)
                .putInt(chunkLen)
        }
    }

    private fun execPayloadFor(cmd: Int): ByteArray = when (cmd) {
        SaharaProtocol.EXEC_CMD_SERIAL_NUM -> byteArrayOf(0xA9.toByte(), 0xF3.toByte(), 0xC0.toByte(), 0x42)
        SaharaProtocol.EXEC_CMD_MSM_HW_ID -> byteArrayOf(0x00, 0x14, 0xE0.toByte(), 0xE1.toByte(), 0x00, 0x00, 0x00, 0x00)
        else -> ByteArray(32) { 0xAB.toByte() }
    }

    private fun enqueuePacket(size: Int, build: (ByteBuffer) -> Unit) {
        val bb = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        build(bb)
        txQueue.addLast(bb.array())
    }

    private fun enqueueXml(xml: String) {
        txQueue.addLast(xml.toByteArray(Charsets.UTF_8))
    }

    private fun attrInt(xml: String, name: String, defaultVal: Int): Int =
        Regex("""$name="(\d+)"""").find(xml)?.groupValues?.get(1)?.toIntOrNull() ?: defaultVal

    private fun attrLong(xml: String, name: String, defaultVal: Long): Long =
        Regex("""$name="(\d+)"""").find(xml)?.groupValues?.get(1)?.toLongOrNull() ?: defaultVal

    private fun buildVirtualGptSectors(
        lun: Int,
        sectorSize: Int,
        totalSectors: Int,
        isEmmc: Boolean
    ): ByteArray {
        val disk = ByteArray(sectorSize * totalSectors)
        val names = if (isEmmc) {
            if (lun == 0) {
                listOf(
                    "sbl1" to 1024L,
                    "rpm" to 1024L,
                    "tz" to 2048L,
                    "aboot" to 2048L,
                    "persist" to 2048L,
                    "modemst1" to 1024L,
                    "modemst2" to 1024L,
                    "devinfo" to 512L,
                    "frp" to 512L,
                    "boot" to 4096L,
                    "recovery" to 4096L,
                    "system" to 8192L,
                    "vendor" to 4096L,
                    "userdata" to 16384L
                )
            } else {
                emptyList()
            }
        } else {
            when (lun) {
                0 -> listOf("persist" to 64L, "modemst1" to 32L, "modemst2" to 32L, "devinfo" to 16L, "frp" to 16L, "super" to 128L)
                1 -> listOf("xbl_a" to 64L, "xbl_config_a" to 16L)
                2 -> listOf("xbl_b" to 64L, "xbl_config_b" to 16L)
                4 -> listOf("abl_a" to 32L, "boot_a" to 64L, "init_boot_a" to 32L, "vbmeta_a" to 16L, "modem_a" to 64L)
                5 -> listOf("abl_b" to 32L, "boot_b" to 64L, "init_boot_b" to 32L, "vbmeta_b" to 16L, "modem_b" to 64L)
                else -> emptyList()
            }
        }

        if (names.isEmpty()) return disk

        var nextLba = 34L
        val entriesOffset = sectorSize * 2
        names.forEachIndexed { idx, (partName, count) ->
            val pos = entriesOffset + idx * 128
            if (pos + 128 <= disk.size) {
                val ebb = ByteBuffer.wrap(disk, pos, 128).order(ByteOrder.LITTLE_ENDIAN)
                ebb.put(ByteArray(16) { (idx + 1).toByte() })
                ebb.put(ByteArray(16) { (idx + 0x21).toByte() })
                ebb.putLong(nextLba)
                ebb.putLong(nextLba + count - 1)
                ebb.putLong(0L)
                partName.forEach { ch ->
                    ebb.put(ch.code.toByte())
                    ebb.put(0)
                }
                nextLba += count
            }
        }

        val hdrOffset = sectorSize
        val hbb = ByteBuffer.wrap(disk, hdrOffset, 92).order(ByteOrder.LITTLE_ENDIAN)
        hbb.put("EFI PART".toByteArray(Charsets.US_ASCII))
        hbb.putInt(0x00010000)
        hbb.putInt(92)
        hbb.putInt(0)
        hbb.putInt(0)
        hbb.putLong(1L)
        hbb.putLong(99999L)
        hbb.putLong(34L)
        hbb.putLong(99900L)
        hbb.put(ByteArray(16) { 0x55 })
        hbb.putLong(2L)
        hbb.putInt(names.size)
        hbb.putInt(128)
        hbb.putInt(0)

        val crc = CRC32().apply { update(disk, hdrOffset, 92) }.value.toInt()
        ByteBuffer.wrap(disk, hdrOffset + 16, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
        return disk
    }
}

class VirtualFastbootTransport(
    private val storageType: String = "ufs"
) : QdlTransport {
    override val maxPacketSize: Int = 512
    private val rxQueue = ArrayDeque<ByteArray>()
    private var unlocked = false
    private var activeSlot = if (storageType.equals("emmc", ignoreCase = true)) "" else "a"
    private var remainingDownloadBytes = 0L

    override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        val next = rxQueue.removeFirstOrNull() ?: return 0
        val count = min(length, next.size)
        System.arraycopy(next, 0, buffer, 0, count)
        return count
    }

    override fun write(data: ByteArray, length: Int, timeoutMs: Int, sendZlp: Boolean): Int {
        if (remainingDownloadBytes > 0L) {
            remainingDownloadBytes -= length
            if (remainingDownloadBytes <= 0L) {
                remainingDownloadBytes = 0L
                rxQueue.addLast("OKAY".toByteArray())
            }
            return length
        }

        val cmd = String(data, 0, length, Charsets.US_ASCII)
        val isEmmc = storageType.equals("emmc", ignoreCase = true)
        when {
            cmd == "getvar:all" -> {
                rxQueue.addLast("INFOproduct: virtual_${storageType}_target".toByteArray())
                rxQueue.addLast("INFOstorage-type: $storageType".toByteArray())
                if (!isEmmc) {
                    rxQueue.addLast("INFOcurrent-slot: ${activeSlot.ifEmpty { "a" }}".toByteArray())
                    rxQueue.addLast("INFOslot-count: 2".toByteArray())
                }
                rxQueue.addLast("INFOmax-download-size: 0x20000000".toByteArray())
                rxQueue.addLast("INFOunlocked: ${if (unlocked) "yes" else "no"}".toByteArray())
                rxQueue.addLast("INFOsecure: yes".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd.startsWith("getvar:") -> {
                val key = cmd.removePrefix("getvar:")
                val value = when (key) {
                    "unlocked" -> if (unlocked) "yes" else "no"
                    "current-slot" -> activeSlot.ifEmpty { "a" }
                    "storage-type" -> storageType
                    "product" -> "virtual_${storageType}_target"
                    else -> "ok"
                }
                rxQueue.addLast("OKAY$value".toByteArray())
            }
            cmd.startsWith("download:") -> {
                val hex = cmd.removePrefix("download:")
                val size = hex.toLongOrNull(16) ?: 0L
                remainingDownloadBytes = size
                rxQueue.addLast("DATA%08x".format(size).toByteArray())
            }
            cmd.startsWith("flash:") -> {
                val part = cmd.removePrefix("flash:")
                rxQueue.addLast("INFOWriting '$part' ($storageType virtual)".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd.startsWith("erase:") -> {
                val part = cmd.removePrefix("erase:")
                rxQueue.addLast("INFOErasing '$part' ($storageType virtual)".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd.startsWith("set_active:") -> {
                activeSlot = cmd.removePrefix("set_active:").ifBlank { "a" }
                rxQueue.addLast("INFOSetting current slot to '$activeSlot'".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd == "oem device-info" -> {
                rxQueue.addLast("INFO(bootloader) Verity mode: true".toByteArray())
                rxQueue.addLast("INFO(bootloader) Device unlocked: $unlocked".toByteArray())
                rxQueue.addLast("INFO(bootloader) Device critical unlocked: $unlocked".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd == "flashing get_unlock_ability" -> {
                rxQueue.addLast("INFOunlock_ability = 1".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd.startsWith("flashing unlock") || cmd == "oem unlock" -> {
                unlocked = true
                rxQueue.addLast("INFO[DRY-RUN] Bootloader unlock simulated".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd == "flashing lock" -> {
                unlocked = false
                rxQueue.addLast("INFO[DRY-RUN] Bootloader lock simulated".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            cmd == "oem get_unlock_data" -> {
                rxQueue.addLast("INFO3A95F10023C84B10#5649525455414C#".toByteArray())
                rxQueue.addLast("OKAY".toByteArray())
            }
            else -> {
                rxQueue.addLast("OKAY".toByteArray())
            }
        }
        return length
    }

    override fun close() {
        rxQueue.clear()
    }
}
