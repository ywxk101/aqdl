package com.example.qdl.driver

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import java.io.Closeable
import kotlin.math.min

interface QdlTransport : Closeable {
    val maxPacketSize: Int
    fun read(buffer: ByteArray, length: Int = buffer.size, timeoutMs: Int = 5000): Int
    fun write(data: ByteArray, length: Int = data.size, timeoutMs: Int = 5000, sendZlp: Boolean = true): Int
}

/**
 * Rootless Android USB Host bulk transport mirroring linux-msm/qdl usb.c behavior.
 * Chunks bulk transfers to <= 16KB for reliable Android kernel usbdevfs URB submission
 * and emits Zero-Length Packets (ZLP) when exact multiples of maxPacketSize are sent.
 */
class AndroidUsbQdlTransport(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inEndpoint: UsbEndpoint,
    private val outEndpoint: UsbEndpoint
) : QdlTransport {

    companion object {
        private const val MAX_URB_CHUNK_BYTES = 16384
    }

    override val maxPacketSize: Int = outEndpoint.maxPacketSize.coerceAtLeast(512)

    override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
        val targetLength = min(length, buffer.size)
        if (targetLength <= MAX_URB_CHUNK_BYTES) {
            val read = connection.bulkTransfer(inEndpoint, buffer, targetLength, timeoutMs)
            if (read < 0) {
                throw QdlProtocolException(
                    QdlError.usbTransferTimeout("USB bulk IN read returned $read (timeout=${timeoutMs}ms)")
                )
            }
            return read
        }

        // Chunked read for large Firehose payloads
        var totalRead = 0
        val temp = ByteArray(MAX_URB_CHUNK_BYTES)
        while (totalRead < targetLength) {
            val chunkReq = min(MAX_URB_CHUNK_BYTES, targetLength - totalRead)
            val n = connection.bulkTransfer(inEndpoint, temp, chunkReq, timeoutMs)
            if (n < 0) {
                if (totalRead > 0) break
                throw QdlProtocolException(
                    QdlError.usbTransferTimeout("USB bulk IN chunked read returned $n")
                )
            }
            if (n == 0) break
            System.arraycopy(temp, 0, buffer, totalRead, n)
            totalRead += n
            if (n < chunkReq) break
        }
        return totalRead
    }

    override fun write(data: ByteArray, length: Int, timeoutMs: Int, sendZlp: Boolean): Int {
        val total = min(length, data.size)
        var offset = 0
        while (offset < total) {
            val chunkSize = min(MAX_URB_CHUNK_BYTES, total - offset)
            val slice = if (offset == 0 && chunkSize == data.size) {
                data
            } else {
                data.copyOfRange(offset, offset + chunkSize)
            }
            val written = connection.bulkTransfer(outEndpoint, slice, chunkSize, timeoutMs)
            if (written < 0) {
                throw QdlProtocolException(
                    QdlError.usbTransferTimeout("USB bulk OUT write failed at offset=$offset ($written)")
                )
            }
            offset += written
            if (written == 0) break
        }

        // Emit ZLP when payload is non-empty and exact multiple of maxPacketSize
        if (sendZlp && total > 0 && total % maxPacketSize == 0) {
            connection.bulkTransfer(outEndpoint, ByteArray(0), 0, timeoutMs)
        }
        return offset
    }

    override fun close() {
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }
}
