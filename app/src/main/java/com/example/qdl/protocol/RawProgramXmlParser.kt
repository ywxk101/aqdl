package com.example.qdl.protocol

import com.example.qdl.model.FlashItemStatus
import com.example.qdl.model.FlashProgramItem
import com.example.qdl.model.PatchItem
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import org.w3c.dom.Element
import java.io.InputStream
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Parses Qualcomm rawprogram*.xml and patch*.xml manifests using standard JAXP DocumentBuilder.
 */
object RawProgramXmlParser {

    data class ParsedXmlBundle(
        val programs: List<FlashProgramItem>,
        val patches: List<PatchItem>
    )

    fun parseXml(
        inputStream: InputStream,
        defaultSectorSize: Int = 4096,
        sourceXmlName: String = ""
    ): ParsedXmlBundle {
        val programs = mutableListOf<FlashProgramItem>()
        val patches = mutableListOf<PatchItem>()

        try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val doc = factory.newDocumentBuilder().parse(inputStream)

            val programNodes = doc.getElementsByTagName("program")
            for (i in 0 until programNodes.length) {
                val el = programNodes.item(i) as? Element ?: continue
                val filename = el.getAttribute("filename").trim()
                if (filename.isEmpty()) continue

                val lun = el.getAttribute("physical_partition_number").toIntOrNull() ?: 0
                val label = el.getAttribute("label").takeIf { it.isNotBlank() }
                    ?: filename.substringBeforeLast('.')
                val startSector = parseSectorValue(el.getAttribute("start_sector"))
                val sectorSize = el.getAttribute("SECTOR_SIZE_IN_BYTES").toIntOrNull()
                    ?: defaultSectorSize
                val rawNumSectors = el.getAttribute("num_partition_sectors").toLongOrNull() ?: 0L
                val sizeKb = el.getAttribute("size_in_KB").toDoubleOrNull() ?: 0.0
                val numSectors = if (rawNumSectors > 0L) {
                    rawNumSectors
                } else if (sizeKb > 0.0) {
                    ((sizeKb * 1024.0) / sectorSize.coerceAtLeast(512)).toLong().coerceAtLeast(1L)
                } else 0L
                val sparse = el.getAttribute("sparse").equals("true", ignoreCase = true)
                val sha256 = el.getAttribute("sha256").takeIf { it.length == 64 }

                programs.add(
                    FlashProgramItem(
                        id = UUID.randomUUID().toString(),
                        lun = lun,
                        label = label,
                        filename = filename,
                        startSector = startSector,
                        numSectors = numSectors,
                        sectorSize = sectorSize,
                        isSparse = sparse,
                        sourceXmlName = sourceXmlName,
                        status = FlashItemStatus.MISSING_FILE,
                        sha256Expected = sha256
                    )
                )
            }

            val patchNodes = doc.getElementsByTagName("patch")
            for (i in 0 until patchNodes.length) {
                val el = patchNodes.item(i) as? Element ?: continue
                val lun = el.getAttribute("physical_partition_number").toIntOrNull() ?: 0
                val startSector = el.getAttribute("start_sector").ifBlank { "0" }
                val byteOffset = el.getAttribute("byte_offset").toIntOrNull() ?: 0
                val sizeInBytes = el.getAttribute("size_in_bytes").toIntOrNull() ?: 4
                val value = el.getAttribute("value").ifBlank { "0" }
                val what = el.getAttribute("what").ifBlank { "GPT/Metadata Patch" }

                patches.add(
                    PatchItem(
                        lun = lun,
                        startSector = startSector,
                        byteOffset = byteOffset,
                        sizeInBytes = sizeInBytes,
                        value = value,
                        what = what,
                        sourceXmlName = sourceXmlName
                    )
                )
            }
        } catch (e: Exception) {
            throw QdlProtocolException(QdlError.firmwareParseError(e.message ?: "XML parse failure"), e)
        }

        return ParsedXmlBundle(programs = programs, patches = patches)
    }

    private fun parseSectorValue(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        return raw.trim().toLongOrNull() ?: 0L
    }
}
