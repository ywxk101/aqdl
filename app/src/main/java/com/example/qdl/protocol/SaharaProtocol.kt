package com.example.qdl.protocol

import com.example.qdl.driver.QdlTransport
import com.example.qdl.model.LogLevel
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Pure Kotlin implementation of the open-source Qualcomm Sahara v2 protocol (linux-msm/qdl sahara.c).
 */
class SaharaProtocol(
    private val transport: QdlTransport,
    private val log: (LogLevel, String, String) -> Unit
) {
    companion object {
        const val CMD_HELLO = 0x01
        const val CMD_HELLO_RESP = 0x02
        const val CMD_READ_DATA = 0x03
        const val CMD_END_IMAGE_TX = 0x04
        const val CMD_DONE = 0x05
        const val CMD_DONE_RESP = 0x06
        const val CMD_RESET = 0x07
        const val CMD_RESET_RESP = 0x08
        const val CMD_CMD_READY = 0x0B
        const val CMD_SWITCH_MODE = 0x0C
        const val CMD_EXEC = 0x0D
        const val CMD_EXEC_RESP = 0x0E
        const val CMD_EXEC_DATA = 0x0F
        const val CMD_READ_DATA_64 = 0x12

        const val MODE_IMAGE_TX_PENDING = 0x00
        const val MODE_IMAGE_TX_COMPLETE = 0x01
        const val MODE_COMMAND = 0x03

        const val SAHARA_VERSION = 2
        const val SAHARA_MIN_VERSION = 1
        const val STATUS_SUCCESS = 0x00

        const val EXEC_CMD_SERIAL_NUM = 0x01
        const val EXEC_CMD_MSM_HW_ID = 0x02
        const val EXEC_CMD_OEM_PK_HASH = 0x03
    }

    data class SaharaDeviceIds(
        val version: Int = SAHARA_VERSION,
        val serialHex: String = "--",
        val msmHwid: String = "--",
        val oemPkHash: String = "--"
    )

    fun interface ProgrammerSource {
        fun readAt(offset: Long, length: Int): ByteArray
    }

    class ByteArrayProgrammerSource(private val bytes: ByteArray) : ProgrammerSource {
        override fun readAt(offset: Long, length: Int): ByteArray {
            val start = offset.toInt().coerceIn(0, bytes.size)
            val end = min(bytes.size, start + length)
            return bytes.copyOfRange(start, end)
        }
    }

    class FileChannelProgrammerSource(private val raf: RandomAccessFile) : ProgrammerSource {
        override fun readAt(offset: Long, length: Int): ByteArray {
            raf.seek(offset)
            val buf = ByteArray(length)
            var total = 0
            while (total < length) {
                val n = raf.read(buf, total, length - total)
                if (n <= 0) break
                total += n
            }
            return if (total == length) buf else buf.copyOf(total)
        }
    }

    fun uploadProgrammer(
        programmerSize: Long,
        source: ProgrammerSource,
        probeCommandIds: Boolean = true,
        onProgress: (bytesSent: Long, totalBytes: Long) -> Unit
    ): SaharaDeviceIds {
        val rxBuf = ByteArray(4096)
        val firstLen = try {
            transport.read(rxBuf, rxBuf.size, timeoutMs = 4000)
        } catch (e: QdlProtocolException) {
            throw QdlProtocolException(QdlError.saharaHelloTimeout(e.message ?: ""), e)
        }

        if (firstLen < 8) {
            throw QdlProtocolException(QdlError.saharaHelloTimeout("Short packet len=$firstLen"))
        }

        val hello = ByteBuffer.wrap(rxBuf, 0, firstLen).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = hello.int
        val pktLen = hello.int
        if (cmd != CMD_HELLO || pktLen < 48) {
            throw QdlProtocolException(
                QdlError.saharaHelloTimeout("Unexpected command=0x%02X len=$pktLen".format(cmd))
            )
        }

        val version = hello.int
        val minVersion = hello.int
        val maxCmdLen = hello.int
        val mode = hello.int
        log(
            LogLevel.RX,
            "Sahara",
            "HELLO v$version (min=$minVersion, maxCmd=$maxCmdLen, mode=$mode)"
        )

        var deviceIds = SaharaDeviceIds(version = version)

        // Optional Command Mode probe to fetch SoC HWID / Serial / OEM PK Hash before image upload
        if (probeCommandIds && mode == MODE_IMAGE_TX_PENDING) {
            sendHelloResp(version, minVersion, MODE_COMMAND)
            val ready = readPacket(rxBuf, timeoutMs = 2000)
            if (ready != null && ready.command == CMD_CMD_READY) {
                deviceIds = queryDeviceIds(deviceIds)
                // Switch back to Image TX Pending
                sendSwitchMode(MODE_IMAGE_TX_PENDING)
                val reHello = readPacket(rxBuf, timeoutMs = 3000)
                if (reHello != null && reHello.command == CMD_HELLO) {
                    sendHelloResp(version, minVersion, MODE_IMAGE_TX_PENDING)
                }
            } else {
                // Target didn't enter command mode; retry standard image TX hello response
                sendHelloResp(version, minVersion, MODE_IMAGE_TX_PENDING)
            }
        } else {
            sendHelloResp(version, minVersion, MODE_IMAGE_TX_PENDING)
        }

        var sentTotal = 0L
        while (true) {
            val pkt = readPacket(rxBuf, timeoutMs = 6000)
                ?: throw QdlProtocolException(QdlError.saharaHelloTimeout("Timeout waiting Sahara request"))

            when (pkt.command) {
                CMD_READ_DATA -> {
                    val bb = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN)
                    val imageId = bb.int
                    val offset = bb.int.toLong() and 0xFFFFFFFFL
                    val length = bb.int
                    log(LogLevel.DEBUG, "Sahara", "READ_DATA img=$imageId off=0x${offset.toString(16)} len=$length")
                    val chunk = source.readAt(offset, length)
                    transport.write(chunk, chunk.size, timeoutMs = 5000, sendZlp = false)
                    sentTotal += chunk.size
                    onProgress(sentTotal.coerceAtMost(programmerSize), programmerSize)
                }

                CMD_READ_DATA_64 -> {
                    val bb = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN)
                    val imageId = bb.long
                    val offset = bb.long
                    val length = bb.long.toInt()
                    log(LogLevel.DEBUG, "Sahara", "READ_DATA_64 img=$imageId off=0x${offset.toString(16)} len=$length")
                    val chunk = source.readAt(offset, length)
                    transport.write(chunk, chunk.size, timeoutMs = 5000, sendZlp = false)
                    sentTotal += chunk.size
                    onProgress(sentTotal.coerceAtMost(programmerSize), programmerSize)
                }

                CMD_END_IMAGE_TX -> {
                    val bb = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN)
                    val imageId = bb.int
                    val status = bb.int
                    log(LogLevel.RX, "Sahara", "END_IMAGE_TX img=$imageId status=0x%02X".format(status))
                    if (status != STATUS_SUCCESS) {
                        throw QdlProtocolException(QdlError.saharaProgrammerRejected(status))
                    }
                    sendDone()
                }

                CMD_DONE_RESP -> {
                    val bb = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN)
                    val txStatus = if (pkt.payload.size >= 4) bb.int else 0
                    log(LogLevel.SUCCESS, "Sahara", "DONE_RESP status=$txStatus — Firehose active")
                    onProgress(programmerSize, programmerSize)
                    return deviceIds
                }

                CMD_HELLO -> {
                    val bb = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN)
                    val v = bb.int
                    val mv = bb.int
                    sendHelloResp(v, mv, MODE_IMAGE_TX_PENDING)
                }

                else -> {
                    log(LogLevel.WARN, "Sahara", "Unhandled command 0x%02X".format(pkt.command))
                }
            }
        }
    }

    private fun queryDeviceIds(base: SaharaDeviceIds): SaharaDeviceIds {
        val serial = execCommand(EXEC_CMD_SERIAL_NUM)?.let { bytesToHex(it) } ?: base.serialHex
        val hwid = execCommand(EXEC_CMD_MSM_HW_ID)?.let { bytesToHex(it) } ?: base.msmHwid
        val pkHash = execCommand(EXEC_CMD_OEM_PK_HASH)?.let { bytesToHex(it).take(32) + "..." } ?: base.oemPkHash
        log(LogLevel.INFO, "Sahara", "Target HWID=$hwid Serial=$serial")
        return base.copy(serialHex = serial, msmHwid = hwid, oemPkHash = pkHash)
    }

    private fun execCommand(clientCmd: Int): ByteArray? {
        val pkt = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CMD_EXEC)
            .putInt(12)
            .putInt(clientCmd)
            .array()
        transport.write(pkt, pkt.size, timeoutMs = 2000, sendZlp = false)
        val rx = ByteArray(1024)
        val resp = readPacket(rx, timeoutMs = 2000) ?: return null
        if (resp.command != CMD_EXEC_RESP || resp.payload.size < 8) return null
        val bb = ByteBuffer.wrap(resp.payload).order(ByteOrder.LITTLE_ENDIAN)
        val respCmd = bb.int
        val dataLen = bb.int
        if (dataLen <= 0 || dataLen > 4096) return null
        val ack = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CMD_EXEC_DATA)
            .putInt(12)
            .putInt(respCmd)
            .array()
        transport.write(ack, ack.size, timeoutMs = 2000, sendZlp = false)
        val dataBuf = ByteArray(dataLen)
        val n = transport.read(dataBuf, dataLen, timeoutMs = 2000)
        return dataBuf.copyOf(n)
    }

    private fun sendHelloResp(version: Int, minVersion: Int, mode: Int) {
        val pkt = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CMD_HELLO_RESP)
            .putInt(48)
            .putInt(version)
            .putInt(minVersion)
            .putInt(0) // status = success
            .putInt(mode)
            .putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0)
            .array()
        transport.write(pkt, pkt.size, timeoutMs = 3000, sendZlp = false)
        log(LogLevel.TX, "Sahara", "HELLO_RESP mode=$mode")
    }

    private fun sendSwitchMode(mode: Int) {
        val pkt = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CMD_SWITCH_MODE)
            .putInt(12)
            .putInt(mode)
            .array()
        transport.write(pkt, pkt.size, timeoutMs = 2000, sendZlp = false)
        log(LogLevel.TX, "Sahara", "SWITCH_MODE mode=$mode")
    }

    private fun sendDone() {
        val pkt = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(CMD_DONE)
            .putInt(8)
            .array()
        transport.write(pkt, pkt.size, timeoutMs = 3000, sendZlp = false)
        log(LogLevel.TX, "Sahara", "DONE")
    }

    private data class SaharaPacket(val command: Int, val payload: ByteArray)

    private fun readPacket(buf: ByteArray, timeoutMs: Int): SaharaPacket? {
        val n = try {
            transport.read(buf, buf.size, timeoutMs)
        } catch (_: QdlProtocolException) {
            return null
        }
        if (n < 8) return null
        val bb = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val len = bb.int
        val payloadEnd = min(n, len)
        val payload = if (payloadEnd > 8) buf.copyOfRange(8, payloadEnd) else ByteArray(0)
        return SaharaPacket(cmd, payload)
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it) }
}
