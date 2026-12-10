package com.example.qdl.protocol

import com.example.qdl.model.GptPartition
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Pure Kotlin EFI GPT parser supporting 4096B (UFS) and 512B (eMMC) sector geometries.
 */
object GptParser {

    private val CRITICAL_NAMES = setOf(
        "persist", "modemst1", "modemst2", "fsg", "fsc", "efs",
        "devinfo", "frp", "boot_a", "boot_b", "init_boot_a", "init_boot_b",
        "vbmeta_a", "vbmeta_b", "abl_a", "abl_b"
    )

    fun parseGpt(
        lun: Int,
        sectorSize: Int,
        rawSectors: ByteArray
    ): List<GptPartition> {
        if (rawSectors.size < sectorSize * 3) return emptyList()

        // LBA 1 holds the Primary GPT Header
        val hdrOffset = sectorSize
        val hdr = ByteBuffer.wrap(rawSectors, hdrOffset, 92).order(ByteOrder.LITTLE_ENDIAN)
        val signature = ByteArray(8)
        hdr.get(signature)
        if (String(signature, Charsets.US_ASCII) != "EFI PART") return emptyList()

        val revision = hdr.int
        val headerSize = hdr.int
        val headerCrc32 = hdr.int
        hdr.int // reserved
        val currentLba = hdr.long
        val backupLba = hdr.long
        val firstUsableLba = hdr.long
        val lastUsableLba = hdr.long
        val diskGuid = ByteArray(16).also { hdr.get(it) }
        val entriesStartLba = hdr.long
        val numEntries = hdr.int
        val entrySize = hdr.int
        val entriesCrc32 = hdr.int

        if (headerSize < 92 || headerSize > sectorSize || entrySize < 128 || numEntries <= 0) {
            return emptyList()
        }

        // Verify GPT header CRC32 (with CRC field zeroed)
        val hdrCopy = rawSectors.copyOfRange(hdrOffset, hdrOffset + headerSize)
        for (i in 16..19) hdrCopy[i] = 0
        val crc = CRC32().apply { update(hdrCopy) }.value.toInt()
        if (crc != headerCrc32) return emptyList()

        val entriesOffset = (entriesStartLba * sectorSize.toLong()).toInt()
        val maxEntries = minOf(numEntries, (rawSectors.size - entriesOffset) / entrySize)
        if (entriesOffset < 0 || maxEntries <= 0) return emptyList()

        val list = mutableListOf<GptPartition>()
        for (i in 0 until maxEntries) {
            val pos = entriesOffset + i * entrySize
            val ebb = ByteBuffer.wrap(rawSectors, pos, entrySize).order(ByteOrder.LITTLE_ENDIAN)
            val typeGuidBytes = ByteArray(16).also { ebb.get(it) }
            val uniqueGuidBytes = ByteArray(16).also { ebb.get(it) }
            if (typeGuidBytes.all { it == 0.toByte() }) continue

            val firstLba = ebb.long
            val lastLba = ebb.long
            val attrs = ebb.long
            val nameBytes = ByteArray(72).also { ebb.get(it) }
            val name = decodeUtf16LeName(nameBytes)
            if (name.isBlank() || lastLba < firstLba) continue

            val count = (lastLba - firstLba) + 1L
            list.add(
                GptPartition(
                    lun = lun,
                    index = i,
                    name = name,
                    typeGuid = formatGuid(typeGuidBytes),
                    uniqueGuid = formatGuid(uniqueGuidBytes),
                    startSector = firstLba,
                    numSectors = count,
                    sectorSize = sectorSize,
                    attributes = attrs,
                    isCritical = CRITICAL_NAMES.contains(name.lowercase())
                )
            )
        }
        return list
    }

    private fun decodeUtf16LeName(bytes: ByteArray): String {
        val chars = CharArray(bytes.size / 2)
        var len = 0
        for (i in 0 until bytes.size step 2) {
            val code = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            if (code == 0) break
            chars[len++] = code.toChar()
        }
        return String(chars, 0, len).trim()
    }

    private fun formatGuid(b: ByteArray): String {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val p1 = bb.int
        val p2 = bb.short.toInt() and 0xFFFF
        val p3 = bb.short.toInt() and 0xFFFF
        val p4 = ((b[8].toInt() and 0xFF) shl 8) or (b[9].toInt() and 0xFF)
        val p5 = b.sliceArray(10..15).joinToString("") { "%02x".format(it) }
        return "%08x-%04x-%04x-%04x-%s".format(p1, p2, p3, p4, p5)
    }
}
