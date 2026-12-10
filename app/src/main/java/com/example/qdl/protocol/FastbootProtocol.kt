package com.example.qdl.protocol

import com.example.qdl.driver.QdlTransport
import com.example.qdl.model.LogLevel
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.min

/**
 * Pure Kotlin Android Fastboot USB Bulk protocol implementation for bootloader queries,
 * unlock flows, partition flashing/erasing, slot switching, and rebooting into EDL 9008 mode.
 */
class FastbootProtocol(
    private val transport: QdlTransport,
    private val log: (LogLevel, String, String) -> Unit
) {
    data class FastbootResult(
        val ok: Boolean,
        val payload: String,
        val infoLines: List<String>
    )

    fun getVar(name: String): String? {
        val res = command("getvar:$name")
        return if (res.ok) res.payload else null
    }

    fun getAllVars(): Map<String, String> {
        val res = command("getvar:all")
        val map = linkedMapOf<String, String>()
        res.infoLines.forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return map
    }

    fun flashingUnlock(critical: Boolean = false): FastbootResult {
        val cmd = if (critical) "flashing unlock_critical" else "flashing unlock"
        val res = command(cmd, timeoutMs = 15000)
        if (!res.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("$cmd -> ${res.payload}"))
        }
        return res
    }

    fun flashingLock(): FastbootResult {
        val res = command("flashing lock", timeoutMs = 15000)
        if (!res.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("flashing lock -> ${res.payload}"))
        }
        return res
    }

    fun getUnlockAbility(): FastbootResult = command("flashing get_unlock_ability", timeoutMs = 5000)

    fun oemUnlock(): FastbootResult {
        val res = command("oem unlock", timeoutMs = 15000)
        if (!res.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("oem unlock -> ${res.payload}"))
        }
        return res
    }

    fun oemDeviceInfo(): FastbootResult = command("oem device-info", timeoutMs = 5000)

    fun oemGetUnlockData(): FastbootResult = command("oem get_unlock_data", timeoutMs = 8000)

    fun setActiveSlot(slot: String): FastbootResult {
        val normalized = slot.trim().lowercase().removePrefix("_")
        val res = command("set_active:$normalized", timeoutMs = 8000)
        if (!res.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("set_active:$normalized -> ${res.payload}"))
        }
        return res
    }

    fun erasePartition(partition: String): FastbootResult {
        val target = partition.trim()
        val res = command("erase:$target", timeoutMs = 15000)
        if (!res.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("erase:$target -> ${res.payload}"))
        }
        return res
    }

    /**
     * Streams an image to target RAM via `download:<hex_len>` and writes it with `flash:<partition>`.
     * Returns SHA-256 hex digest of the uploaded bytes.
     */
    fun flashPartition(
        partition: String,
        inputStream: InputStream,
        byteLength: Long,
        onProgress: (sentBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): String {
        val target = partition.trim()
        if (byteLength <= 0L) {
            throw QdlProtocolException(QdlError.storageIoError("待刷入镜像大小为 0 字节"))
        }
        val dlCmd = "download:%08x".format(byteLength)
        val dlStart = command(dlCmd, timeoutMs = 8000)
        if (!dlStart.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("$dlCmd -> ${dlStart.payload}"))
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        var sent = 0L
        while (sent < byteLength) {
            val toRead = min(buf.size.toLong(), byteLength - sent).toInt()
            val n = inputStream.read(buf, 0, toRead)
            if (n <= 0) break
            transport.write(buf, n, timeoutMs = 15000, sendZlp = false)
            digest.update(buf, 0, n)
            sent += n
            onProgress(sent, byteLength)
        }

        val dlEnd = awaitResponse(timeoutMs = 15000)
        if (!dlEnd.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("download end -> ${dlEnd.payload}"))
        }

        val flashRes = command("flash:$target", timeoutMs = 30000)
        if (!flashRes.ok) {
            throw QdlProtocolException(QdlError.fastbootUnlockFailed("flash:$target -> ${flashRes.payload}"))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun rebootEdl(): FastbootResult = command("reboot-edl", timeoutMs = 5000)

    fun rebootBootloader(): FastbootResult = command("reboot-bootloader", timeoutMs = 5000)

    fun rebootRecovery(): FastbootResult = command("reboot-recovery", timeoutMs = 5000)

    fun rebootFastbootd(): FastbootResult = command("reboot-fastboot", timeoutMs = 5000)

    fun reboot(): FastbootResult = command("reboot", timeoutMs = 5000)

    fun command(cmd: String, timeoutMs: Int = 5000): FastbootResult {
        log(LogLevel.TX, "Fastboot", cmd)
        val bytes = cmd.toByteArray(Charsets.US_ASCII)
        transport.write(bytes, bytes.size, timeoutMs = timeoutMs, sendZlp = false)
        return awaitResponse(timeoutMs = timeoutMs)
    }

    private fun awaitResponse(timeoutMs: Int): FastbootResult {
        val buf = ByteArray(1024)
        val infoLines = mutableListOf<String>()

        while (true) {
            val n = transport.read(buf, buf.size, timeoutMs = timeoutMs)
            if (n < 4) {
                throw QdlProtocolException(QdlError.fastbootUnlockFailed("Short fastboot packet ($n bytes)"))
            }
            val text = String(buf, 0, n, Charsets.UTF_8)
            val prefix = text.take(4)
            val body = text.drop(4)
            when (prefix) {
                "INFO" -> {
                    infoLines.add(body)
                    log(LogLevel.RX, "Fastboot", "INFO $body")
                }
                "OKAY" -> {
                    log(LogLevel.SUCCESS, "Fastboot", "OKAY $body")
                    return FastbootResult(ok = true, payload = body, infoLines = infoLines)
                }
                "FAIL" -> {
                    log(LogLevel.ERROR, "Fastboot", "FAIL $body")
                    return FastbootResult(ok = false, payload = body, infoLines = infoLines)
                }
                "DATA" -> {
                    log(LogLevel.RX, "Fastboot", "DATA $body")
                    return FastbootResult(ok = true, payload = body, infoLines = infoLines)
                }
                else -> {
                    return FastbootResult(ok = false, payload = text, infoLines = infoLines)
                }
            }
        }
    }
}
