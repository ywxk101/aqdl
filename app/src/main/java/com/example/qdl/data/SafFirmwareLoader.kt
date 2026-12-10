package com.example.qdl.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.qdl.model.FlashItemStatus
import com.example.qdl.model.FlashProgramItem
import com.example.qdl.model.PatchItem
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import com.example.qdl.model.XmlManifestFile
import com.example.qdl.protocol.RawProgramXmlParser
import com.example.qdl.protocol.SparseImageDecoder
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class SafFileEntry(
    val name: String,
    val uri: Uri,
    val sizeBytes: Long,
    val mimeType: String
)

data class FirmwarePackageBundle(
    val folderName: String,
    val folderUri: Uri?,
    val programmer: SafFileEntry?,
    val xmlFiles: List<XmlManifestFile>,
    val programs: List<FlashProgramItem>,
    val patches: List<PatchItem>
)

class SafFirmwareLoader(private val context: Context) {

    fun scanFirmwareTree(treeUri: Uri, defaultSectorSize: Int = 4096): FirmwarePackageBundle {
        val children = listTreeFilesRecursive(treeUri, maxDepth = 2)
        if (children.isEmpty()) {
            throw QdlProtocolException(QdlError.firmwareParseError("所选固件目录为空或无法读取"))
        }

        val byName = children.associateBy { it.name.lowercase() }

        val programmer = children
            .filter {
                val n = it.name.lowercase()
                (n.startsWith("prog_") && (n.endsWith(".elf") || n.endsWith(".mbn"))) ||
                    n.endsWith(".elf") ||
                    n.endsWith(".mbn")
            }
            .sortedWith(
                compareByDescending<SafFileEntry> { it.name.lowercase().contains("firehose") }
                    .thenByDescending { it.name.lowercase().startsWith("prog_") }
                    .thenBy { it.name.lowercase() }
            )
            .firstOrNull()

        val candidateXmls = children
            .filter { it.name.lowercase().endsWith(".xml") }
            .sortedWith(
                compareBy<SafFileEntry> {
                    val n = it.name.lowercase()
                    when {
                        n.startsWith("rawprogram") -> 0
                        n.startsWith("patch") -> 1
                        else -> 2
                    }
                }.thenBy { it.name.lowercase() }
            )

        val xmlManifestFiles = mutableListOf<XmlManifestFile>()
        val allPrograms = mutableListOf<FlashProgramItem>()
        val allPatches = mutableListOf<PatchItem>()

        candidateXmls.forEach { xmlEntry ->
            val lower = xmlEntry.name.lowercase()
            val parsed = runCatching {
                context.contentResolver.openInputStream(xmlEntry.uri)?.use { stream ->
                    RawProgramXmlParser.parseXml(
                        inputStream = stream,
                        defaultSectorSize = defaultSectorSize,
                        sourceXmlName = xmlEntry.name
                    )
                }
            }.getOrNull() ?: return@forEach

            val isKnownManifestName = lower.startsWith("rawprogram") || lower.startsWith("patch")
            if (!isKnownManifestName && parsed.programs.isEmpty() && parsed.patches.isEmpty()) {
                return@forEach
            }

            val isPatchOnly = (lower.startsWith("patch") && parsed.programs.isEmpty()) ||
                (parsed.programs.isEmpty() && parsed.patches.isNotEmpty())
            val defaultSelected = !lower.contains("wipe")

            val manifest = XmlManifestFile(
                id = "${xmlEntry.name}_${xmlEntry.uri}",
                name = xmlEntry.name,
                uriString = xmlEntry.uri.toString(),
                sizeBytes = xmlEntry.sizeBytes,
                isPatch = isPatchOnly,
                programCount = parsed.programs.size,
                patchCount = parsed.patches.size,
                selected = defaultSelected
            )
            xmlManifestFiles.add(manifest)

            parsed.programs.forEach { item ->
                val matched = byName[item.filename.lowercase()]
                if (matched != null) {
                    val detectedSparse = item.isSparse || checkIsSparse(matched.uri)
                    allPrograms.add(
                        item.copy(
                            fileUriString = matched.uri.toString(),
                            fileSizeBytes = matched.sizeBytes,
                            isSparse = detectedSparse,
                            status = FlashItemStatus.READY,
                            selected = defaultSelected
                        )
                    )
                } else {
                    allPrograms.add(
                        item.copy(
                            status = FlashItemStatus.MISSING_FILE,
                            selected = false
                        )
                    )
                }
            }
            allPatches.addAll(parsed.patches)
        }

        return FirmwarePackageBundle(
            folderName = resolveDisplayName(treeUri) ?: "Firmware",
            folderUri = treeUri,
            programmer = programmer,
            xmlFiles = xmlManifestFiles,
            programs = allPrograms,
            patches = allPatches
        )
    }

    fun inspectSingleFile(uri: Uri): SafFileEntry {
        var name = "unknown"
        var size = 0L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return SafFileEntry(name = name, uri = uri, sizeBytes = size, mimeType = mime)
    }

    fun copyUriToTempFile(uri: Uri, prefix: String): File {
        val temp = File.createTempFile(prefix, ".bin", context.cacheDir)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { out ->
                input.copyTo(out, bufferSize = 65536)
            }
        } ?: throw QdlProtocolException(QdlError.storageIoError("Cannot open input stream for $uri"))
        return temp
    }

    fun createBackupDocument(treeUri: Uri, fileName: String): Uri {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return DocumentsContract.createDocument(
            context.contentResolver,
            parentDocUri,
            "application/octet-stream",
            fileName
        ) ?: throw QdlProtocolException(QdlError.storageIoError("Failed to create backup file $fileName"))
    }

    fun computeSha256(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        context.contentResolver.openInputStream(uri)?.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        } ?: throw QdlProtocolException(QdlError.storageIoError("Cannot read $uri for SHA-256"))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun checkIsSparse(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val hdr = ByteArray(4)
                val n = input.read(hdr)
                n == 4 && SparseImageDecoder.isSparseHeader(hdr)
            } ?: false
        }.getOrDefault(false)
    }

    private fun listTreeFilesRecursive(treeUri: Uri, maxDepth: Int = 2): List<SafFileEntry> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val result = mutableListOf<SafFileEntry>()

        fun walk(parentDocId: String, depth: Int) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val subDirs = mutableListOf<String>()

            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                while (cursor.moveToNext()) {
                    val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < maxDepth) {
                            subDirs.add(childId)
                        }
                        continue
                    }
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    result.add(SafFileEntry(name = name, uri = childUri, sizeBytes = size, mimeType = mime))
                }
            }

            subDirs.forEach { subId ->
                walk(subId, depth + 1)
            }
        }

        walk(rootDocId, 0)
        return result
    }

    private fun resolveDisplayName(treeUri: Uri): String? {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
