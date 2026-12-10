package com.example.qdl.protocol

import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Streaming Android Sparse Image (0xED26FF3A) decoder for Qualcomm Firehose flashing.
 */
object SparseImageDecoder {
    const val SPARSE_HEADER_MAGIC = 0xED26FF3A.toInt()
    const val CHUNK_TYPE_RAW = 0xCAC1
    const val CHUNK_TYPE_FILL = 0xCAC2
    const val CHUNK_TYPE_DONT_CARE = 0xCAC3
    const val CHUNK_TYPE_CRC32 = 0xCAC4

    data class SparseHeader(
        val majorVersion: Int,
        val minorVersion: Int,
        val fileHeaderSize: Int,
        val chunkHeaderSize: Int,
        val blockSize: Int,
        val totalBlocks: Long,
        val totalChunks: Int,
        val imageChecksum: Int
    ) {
        val expandedBytes: Long get() = totalBlocks * blockSize.toLong()
    }

    fun isSparseHeader(headerBytes: ByteArray): Boolean {
        if (headerBytes.size < 4) return false
        val magic = ByteBuffer.wrap(headerBytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return magic == SPARSE_HEADER_MAGIC
    }

    fun parseHeader(bytes: ByteArray): SparseHeader {
        if (bytes.size < 28) {
            throw QdlProtocolException(QdlError.firmwareParseError("Sparse header truncated (${bytes.size}B)"))
        }
        val bb = ByteBuffer.wrap(bytes, 0, 28).order(ByteOrder.LITTLE_ENDIAN)
        val magic = bb.int
        if (magic != SPARSE_HEADER_MAGIC) {
            throw QdlProtocolException(QdlError.firmwareParseError("Invalid sparse magic 0x%08X".format(magic)))
        }
        return SparseHeader(
            majorVersion = bb.short.toInt() and 0xFFFF,
            minorVersion = bb.short.toInt() and 0xFFFF,
            fileHeaderSize = bb.short.toInt() and 0xFFFF,
            chunkHeaderSize = bb.short.toInt() and 0xFFFF,
            blockSize = bb.int,
            totalBlocks = bb.int.toLong() and 0xFFFFFFFFL,
            totalChunks = bb.int,
            imageChecksum = bb.int
        )
    }

    fun decodeToConsumer(
        input: InputStream,
        sectorSize: Int,
        onData: (ByteArray, Int) -> Unit
    ) {
        val headerBuf = readExact(input, 28)
        val header = parseHeader(headerBuf)
        if (header.fileHeaderSize > 28) {
            skipExact(input, (header.fileHeaderSize - 28).toLong())
        }

        val chunkHdrBuf = ByteArray(maxOf(12, header.chunkHeaderSize))
        val ioBuf = ByteArray(65536)

        for (chunkIdx in 0 until header.totalChunks) {
            readExactInto(input, chunkHdrBuf, header.chunkHeaderSize)
            val cbb = ByteBuffer.wrap(chunkHdrBuf).order(ByteOrder.LITTLE_ENDIAN)
            val chunkType = cbb.short.toInt() and 0xFFFF
            cbb.short // reserved
            val chunkBlocks = cbb.int.toLong() and 0xFFFFFFFFL
            val totalChunkBytes = cbb.int.toLong() and 0xFFFFFFFFL
            val payloadBytes = (totalChunkBytes - header.chunkHeaderSize).coerceAtLeast(0L)
            val outBytes = chunkBlocks * header.blockSize.toLong()

            when (chunkType) {
                CHUNK_TYPE_RAW -> {
                    var rem = payloadBytes
                    while (rem > 0) {
                        val toRead = min(ioBuf.size.toLong(), rem).toInt()
                        readExactInto(input, ioBuf, toRead)
                        onData(ioBuf, toRead)
                        rem -= toRead
                    }
                }
                CHUNK_TYPE_FILL -> {
                    val pattern = readExact(input, 4)
                    if (payloadBytes > 4) skipExact(input, payloadBytes - 4)
                    val fillBlock = ByteArray(min(65536L, outBytes).toInt().coerceAtLeast(sectorSize))
                    for (i in fillBlock.indices) {
                        fillBlock[i] = pattern[i % 4]
                    }
                    var rem = outBytes
                    while (rem > 0) {
                        val len = min(fillBlock.size.toLong(), rem).toInt()
                        onData(fillBlock, len)
                        rem -= len
                    }
                }
                CHUNK_TYPE_DONT_CARE -> {
                    if (payloadBytes > 0) skipExact(input, payloadBytes)
                    val zeroBlock = ByteArray(min(65536L, outBytes).toInt().coerceAtLeast(sectorSize))
                    var rem = outBytes
                    while (rem > 0) {
                        val len = min(zeroBlock.size.toLong(), rem).toInt()
                        onData(zeroBlock, len)
                        rem -= len
                    }
                }
                CHUNK_TYPE_CRC32 -> {
                    if (payloadBytes > 0) skipExact(input, payloadBytes)
                }
                else -> {
                    throw QdlProtocolException(
                        QdlError.firmwareParseError("Unknown sparse chunk type 0x%04X at #$chunkIdx".format(chunkType))
                    )
                }
            }
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        readExactInto(input, buf, count)
        return buf
    }

    private fun readExactInto(input: InputStream, buf: ByteArray, count: Int) {
        var total = 0
        while (total < count) {
            val n = input.read(buf, total, count - total)
            if (n <= 0) {
                throw QdlProtocolException(
                    QdlError.firmwareParseError("Unexpected EOF decoding sparse image ($total/$count)")
                )
            }
            total += n
        }
    }

    private fun skipExact(input: InputStream, count: Long) {
        var rem = count
        val sink = ByteArray(4096)
        while (rem > 0) {
            val skipped = input.skip(rem)
            if (skipped > 0) {
                rem -= skipped
            } else {
                val n = input.read(sink, 0, min(sink.size.toLong(), rem).toInt())
                if (n <= 0) break
                rem -= n
            }
        }
    }
}
