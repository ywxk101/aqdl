package com.example.qdl.protocol

import com.example.qdl.driver.QdlTransport
import com.example.qdl.model.LogLevel
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.math.min

/**
 * Pure Kotlin implementation of the open-source Qualcomm Firehose XML protocol (linux-msm/qdl firehose.c).
 */
class FirehoseProtocol(
    private val transport: QdlTransport,
    private val log: (LogLevel, String, String) -> Unit
) {
    data class StorageConfig(
        val memoryName: String,
        val maxPayloadToTarget: Int,
        val sectorSizeBytes: Int,
        val totalBlocks: Long
    )

    data class FirehoseResponse(
        val ack: Boolean,
        val rawXml: String,
        val logs: List<String>,
        val attributes: Map<String, String>
    )

    fun configure(
        preferredMemory: String = "ufs",
        maxPayloadBytes: Int = 1048576
    ): StorageConfig {
        val candidates = listOf(
            preferredMemory to maxPayloadBytes,
            preferredMemory to 131072,
            "emmc" to 131072,
            "emmc" to 16384
        ).distinct()

        var lastError: String = "No response"
        for ((mem, payload) in candidates) {
            val xml = """<?xml version="1.0" encoding="UTF-8" ?>
                |<data><configure MemoryName="$mem" Verbose="0" AlwaysValidate="0" MaxDigestTableSizeInBytes="8192" MaxPayloadSizeToTargetInBytes="$payload" ZlpAwareHost="1" SkipStorageInit="0" /></data>""".trimMargin()
            val resp = sendXmlAndAwaitResponse("configure", xml, timeoutMs = 4000)
            if (resp.ack) {
                val negotiatedPayload = resp.attributes["MaxPayloadSizeToTargetInBytes"]?.toIntOrNull()
                    ?: payload
                val sectorSize = if (mem.equals("emmc", ignoreCase = true)) 512 else 4096
                val info = runCatching { getStorageInfo(0) }.getOrNull()
                val actualSector = info?.first ?: sectorSize
                val totalBlocks = info?.second ?: 0L
                log(
                    LogLevel.SUCCESS,
                    "Firehose",
                    "Configured Memory=$mem Payload=${negotiatedPayload / 1024}KB Sector=${actualSector}B"
                )
                return StorageConfig(
                    memoryName = mem,
                    maxPayloadToTarget = negotiatedPayload,
                    sectorSizeBytes = actualSector,
                    totalBlocks = totalBlocks
                )
            }
            lastError = resp.rawXml
        }
        throw QdlProtocolException(QdlError.firehoseNak("configure", lastError))
    }

    fun nop(): Boolean {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?><data><nop /></data>"""
        return sendXmlAndAwaitResponse("nop", xml, timeoutMs = 3000).ack
    }

    fun getStorageInfo(lun: Int = 0): Pair<Int, Long>? {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?><data><getstorageinfo physical_partition_number="$lun" /></data>"""
        val resp = sendXmlAndAwaitResponse("getstorageinfo", xml, timeoutMs = 3000)
        if (!resp.ack) return null
        val combined = (resp.logs + resp.rawXml).joinToString("\n")
        val blockSize = Regex("""block_size[=:]\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(combined)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""SECTOR_SIZE_IN_BYTES[=:]"?(\d+)""", RegexOption.IGNORE_CASE)
                .find(combined)?.groupValues?.get(1)?.toIntOrNull()
            ?: 4096
        val totalBlocks = Regex("""num_blocks[=:]\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(combined)?.groupValues?.get(1)?.toLongOrNull()
            ?: Regex("""total_blocks[=:]\s*(\d+)""", RegexOption.IGNORE_CASE)
                .find(combined)?.groupValues?.get(1)?.toLongOrNull()
            ?: 0L
        return blockSize to totalBlocks
    }

    fun readSectorsToBytes(
        lun: Int,
        startSector: Long,
        numSectors: Long,
        sectorSize: Int
    ): ByteArray {
        val totalBytes = (numSectors * sectorSize.toLong()).toInt()
        val out = java.io.ByteArrayOutputStream(totalBytes)
        readSectors(lun, startSector, numSectors, sectorSize, out)
        return out.toByteArray()
    }

    /**
     * Streams sectors from target via Firehose <read> into outputStream and computes SHA-256 on the fly.
     */
    fun readSectors(
        lun: Int,
        startSector: Long,
        numSectors: Long,
        sectorSize: Int,
        outputStream: OutputStream,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): String {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?>
            |<data><read SECTOR_SIZE_IN_BYTES="$sectorSize" num_partition_sectors="$numSectors" physical_partition_number="$lun" start_sector="$startSector" /></data>""".trimMargin()
        writeXml(xml)

        val ackStart = awaitResponse(expectRawMode = true, timeoutMs = 5000)
        if (!ackStart.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("read", ackStart.rawXml))
        }

        val totalBytes = numSectors * sectorSize.toLong()
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16384)
        var remaining = totalBytes
        var received = 0L

        while (remaining > 0) {
            val toRead = min(buf.size.toLong(), remaining).toInt()
            val n = transport.read(buf, toRead, timeoutMs = 8000)
            if (n <= 0) {
                throw QdlProtocolException(
                    QdlError.usbTransferTimeout("Firehose read stalled at $received / $totalBytes bytes")
                )
            }
            outputStream.write(buf, 0, n)
            digest.update(buf, 0, n)
            remaining -= n
            received += n
            onProgress(received, totalBytes)
        }
        outputStream.flush()

        val ackEnd = awaitResponse(expectRawMode = false, timeoutMs = 8000)
        if (!ackEnd.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("read-end", ackEnd.rawXml))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Programs raw or sparse image stream to target sectors and computes SHA-256 of the expanded raw payload.
     */
    fun programStream(
        lun: Int,
        startSector: Long,
        numSectors: Long,
        sectorSize: Int,
        payloadSizeToTarget: Int,
        inputStream: InputStream,
        isSparse: Boolean,
        onProgress: (bytesWritten: Long, totalBytes: Long) -> Unit
    ): String {
        val totalExpectedBytes = numSectors * sectorSize.toLong()
        val xml = """<?xml version="1.0" encoding="UTF-8" ?>
            |<data><program SECTOR_SIZE_IN_BYTES="$sectorSize" num_partition_sectors="$numSectors" physical_partition_number="$lun" start_sector="$startSector" /></data>""".trimMargin()
        writeXml(xml)

        val ackStart = awaitResponse(expectRawMode = true, timeoutMs = 5000)
        if (!ackStart.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("program", ackStart.rawXml))
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val chunkSize = payloadSizeToTarget.coerceIn(4096, 1048576)
        var writtenTotal = 0L

        if (isSparse) {
            SparseImageDecoder.decodeToConsumer(inputStream, sectorSize) { chunk, len ->
                var offset = 0
                while (offset < len) {
                    val sliceLen = min(chunkSize, len - offset)
                    val slice = if (offset == 0 && sliceLen == chunk.size) {
                        chunk
                    } else {
                        chunk.copyOfRange(offset, offset + sliceLen)
                    }
                    transport.write(slice, sliceLen, timeoutMs = 10000, sendZlp = true)
                    digest.update(slice, 0, sliceLen)
                    offset += sliceLen
                    writtenTotal += sliceLen
                    onProgress(writtenTotal.coerceAtMost(totalExpectedBytes), totalExpectedBytes)
                }
            }
        } else {
            val buf = ByteArray(chunkSize)
            while (writtenTotal < totalExpectedBytes) {
                val maxRead = min(buf.size.toLong(), totalExpectedBytes - writtenTotal).toInt()
                val n = inputStream.read(buf, 0, maxRead)
                if (n <= 0) break
                // Pad partial sector to sectorSize boundary
                val paddedLen = if (n % sectorSize != 0) {
                    val rem = sectorSize - (n % sectorSize)
                    for (i in n until (n + rem)) buf[i] = 0
                    n + rem
                } else n
                transport.write(buf, paddedLen, timeoutMs = 10000, sendZlp = true)
                digest.update(buf, 0, paddedLen)
                writtenTotal += paddedLen
                onProgress(writtenTotal.coerceAtMost(totalExpectedBytes), totalExpectedBytes)
            }
        }

        // Pad remaining declared sectors with zeroes if file was shorter than partition
        if (writtenTotal < totalExpectedBytes) {
            val zeroChunk = ByteArray(min(chunkSize, sectorSize * 16))
            while (writtenTotal < totalExpectedBytes) {
                val pad = min(zeroChunk.size.toLong(), totalExpectedBytes - writtenTotal).toInt()
                transport.write(zeroChunk, pad, timeoutMs = 10000, sendZlp = true)
                digest.update(zeroChunk, 0, pad)
                writtenTotal += pad
                onProgress(writtenTotal, totalExpectedBytes)
            }
        }

        val ackEnd = awaitResponse(expectRawMode = false, timeoutMs = 15000)
        if (!ackEnd.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("program-end", ackEnd.rawXml))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun getSha256Digest(lun: Int, startSector: Long, numSectors: Long, sectorSize: Int): String? {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?>
            |<data><getsha256digest SECTOR_SIZE_IN_BYTES="$sectorSize" num_partition_sectors="$numSectors" physical_partition_number="$lun" start_sector="$startSector" /></data>""".trimMargin()
        val resp = sendXmlAndAwaitResponse("getsha256digest", xml, timeoutMs = 15000)
        if (!resp.ack) return null
        val combined = (resp.logs + resp.rawXml).joinToString("\n")
        return Regex("""([a-fA-F0-9]{64})""").find(combined)?.groupValues?.get(1)?.lowercase()
    }

    fun eraseSectors(
        lun: Int,
        startSector: Long,
        numSectors: Long,
        sectorSize: Int
    ) {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?>
            |<data><erase SECTOR_SIZE_IN_BYTES="$sectorSize" num_partition_sectors="$numSectors" physical_partition_number="$lun" start_sector="$startSector" /></data>""".trimMargin()
        val resp = sendXmlAndAwaitResponse("erase", xml, timeoutMs = 15000)
        if (!resp.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("erase", resp.rawXml))
        }
        log(LogLevel.SUCCESS, "Firehose", "擦除 LUN$lun start=$startSector sectors=$numSectors 完成")
    }

    fun sendCustomXml(rawCommand: String, timeoutMs: Int = 8000): FirehoseResponse {
        val trimmed = rawCommand.trim()
        val wrapped = when {
            trimmed.startsWith("<?xml", ignoreCase = true) -> trimmed
            trimmed.startsWith("<data", ignoreCase = true) -> """<?xml version="1.0" encoding="UTF-8" ?>$trimmed"""
            trimmed.startsWith("<") -> """<?xml version="1.0" encoding="UTF-8" ?><data>$trimmed</data>"""
            else -> """<?xml version="1.0" encoding="UTF-8" ?><data><$trimmed /></data>"""
        }
        return sendXmlAndAwaitResponse("custom", wrapped, timeoutMs = timeoutMs)
    }

    fun applyPatch(
        lun: Int,
        startSector: String,
        byteOffset: Int,
        sizeInBytes: Int,
        value: String,
        sectorSize: Int
    ) {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?>
            |<data><patch SECTOR_SIZE_IN_BYTES="$sectorSize" byte_offset="$byteOffset" filename="DISK" physical_partition_number="$lun" size_in_bytes="$sizeInBytes" start_sector="$startSector" value="$value" /></data>""".trimMargin()
        val resp = sendXmlAndAwaitResponse("patch", xml, timeoutMs = 5000)
        if (!resp.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("patch", resp.rawXml))
        }
    }

    fun setBootableStorageDrive(lun: Int) {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?><data><setbootablestoragedrive value="$lun" /></data>"""
        val resp = sendXmlAndAwaitResponse("setbootablestoragedrive", xml, timeoutMs = 5000)
        if (!resp.ack) {
            throw QdlProtocolException(QdlError.firehoseNak("setbootablestoragedrive", resp.rawXml))
        }
    }

    fun powerReset(delayInSeconds: Int = 1) {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?><data><power DelayInSeconds="$delayInSeconds" value="reset" /></data>"""
        sendXmlAndAwaitResponse("power", xml, timeoutMs = 3000)
    }

    private fun sendXmlAndAwaitResponse(
        opName: String,
        xml: String,
        timeoutMs: Int
    ): FirehoseResponse {
        writeXml(xml)
        return awaitResponse(expectRawMode = false, timeoutMs = timeoutMs)
    }

    private fun writeXml(xml: String) {
        val compact = xml.replace("\n", "")
        log(LogLevel.TX, "Firehose", compact)
        val bytes = compact.toByteArray(Charsets.UTF_8)
        transport.write(bytes, bytes.size, timeoutMs = 5000, sendZlp = true)
    }

    private fun awaitResponse(expectRawMode: Boolean, timeoutMs: Int): FirehoseResponse {
        val collected = StringBuilder()
        val logs = mutableListOf<String>()
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + timeoutMs

        while (System.currentTimeMillis() < deadline) {
            val n = try {
                transport.read(buf, buf.size, timeoutMs = 2000)
            } catch (_: QdlProtocolException) {
                break
            }
            if (n <= 0) break
            val text = String(buf, 0, n, Charsets.UTF_8)
            collected.append(text)

            val current = collected.toString()
            Regex("""<log\s+value="([^"]*)"\s*/?>""").findAll(current).forEach { m ->
                val msg = m.groupValues[1]
                if (!logs.contains(msg)) {
                    logs.add(msg)
                    log(LogLevel.RX, "Target", msg)
                }
            }

            val respMatch = Regex("""<response\s+([^>]*)/?>""").find(current)
            if (respMatch != null) {
                val attrText = respMatch.groupValues[1]
                val attrs = parseAttributes(attrText)
                val value = attrs["value"] ?: ""
                val ack = value.equals("ACK", ignoreCase = true)
                val rawMode = attrs["rawmode"]?.equals("true", ignoreCase = true) == true
                if (!expectRawMode || rawMode || !ack) {
                    log(
                        if (ack) LogLevel.RX else LogLevel.ERROR,
                        "Firehose",
                        "<response $attrText />"
                    )
                    return FirehoseResponse(ack = ack, rawXml = current, logs = logs, attributes = attrs)
                }
            }
        }

        return FirehoseResponse(
            ack = false,
            rawXml = collected.toString().ifBlank { "Timeout waiting Firehose XML response" },
            logs = logs,
            attributes = emptyMap()
        )
    }

    private fun parseAttributes(attrString: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        Regex("""(\w+)="([^"]*)"""").findAll(attrString).forEach {
            map[it.groupValues[1]] = it.groupValues[2]
        }
        return map
    }
}
