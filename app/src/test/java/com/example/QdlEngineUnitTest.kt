package com.example

import com.example.qdl.driver.QdlTransport
import com.example.qdl.protocol.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32

class QdlEngineUnitTest {

    private class ScriptedQdlTransport(
        private val responses: ArrayDeque<ByteArray>
    ) : QdlTransport {
        val written = mutableListOf<ByteArray>()
        override val maxPacketSize: Int = 512

        override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            val next = responses.removeFirstOrNull() ?: return 0
            val count = minOf(length, next.size)
            System.arraycopy(next, 0, buffer, 0, count)
            return count
        }

        override fun write(data: ByteArray, length: Int, timeoutMs: Int, sendZlp: Boolean): Int {
            written.add(data.copyOf(length))
            return length
        }

        override fun close() {}
    }

    @Test
    fun saharaProtocol_uploadsProgrammerAndFinishes() {
        val helloPkt = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(SaharaProtocol.CMD_HELLO)
            .putInt(48)
            .putInt(2)
            .putInt(1)
            .putInt(1024)
            .putInt(SaharaProtocol.MODE_IMAGE_TX_PENDING)
            .putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0)
            .array()

        val readReq = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(SaharaProtocol.CMD_READ_DATA)
            .putInt(20)
            .putInt(13)
            .putInt(0)
            .putInt(16)
            .array()

        val endTx = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(SaharaProtocol.CMD_END_IMAGE_TX)
            .putInt(16)
            .putInt(13)
            .putInt(0)
            .array()

        val doneResp = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(SaharaProtocol.CMD_DONE_RESP)
            .putInt(12)
            .putInt(0)
            .array()

        val transport = ScriptedQdlTransport(ArrayDeque(listOf(helloPkt, readReq, endTx, doneResp)))
        val programmerBytes = ByteArray(64) { (it + 1).toByte() }
        val sahara = SaharaProtocol(transport) { _, _, _ -> }

        val ids = sahara.uploadProgrammer(
            programmerSize = programmerBytes.size.toLong(),
            source = SaharaProtocol.ByteArrayProgrammerSource(programmerBytes),
            probeCommandIds = false
        ) { _, _ -> }

        assertEquals(2, ids.version)
        assertEquals(3, transport.written.size)
        assertArrayEquals(programmerBytes.copyOfRange(0, 16), transport.written[1])
    }

    @Test
    fun sparseDecoder_expandsFillAndRawChunks() {
        val out = ByteArrayOutputStream()
        val blockSize = 4096
        val rawBlock = ByteArray(blockSize) { 0x41 }
        val header = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(SparseImageDecoder.SPARSE_HEADER_MAGIC)
            .putShort(1)
            .putShort(0)
            .putShort(28)
            .putShort(12)
            .putInt(blockSize)
            .putInt(2)
            .putInt(2)
            .putInt(0)
            .array()
        val chunk1Hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(SparseImageDecoder.CHUNK_TYPE_RAW.toShort())
            .putShort(0)
            .putInt(1)
            .putInt(12 + blockSize)
            .array()
        val chunk2Hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(SparseImageDecoder.CHUNK_TYPE_FILL.toShort())
            .putShort(0)
            .putInt(1)
            .putInt(12 + 4)
            .array()
        val fillPattern = byteArrayOf(0x5A, 0x5A, 0x5A, 0x5A)

        out.write(header)
        out.write(chunk1Hdr)
        out.write(rawBlock)
        out.write(chunk2Hdr)
        out.write(fillPattern)

        val expanded = ByteArrayOutputStream()
        SparseImageDecoder.decodeToConsumer(ByteArrayInputStream(out.toByteArray()), 4096) { chunk, len ->
            expanded.write(chunk, 0, len)
        }

        val result = expanded.toByteArray()
        assertEquals(8192, result.size)
        assertEquals(0x41.toByte(), result[0])
        assertEquals(0x5A.toByte(), result[4096])
    }

    @Test
    fun gptParser_parsesValidUfsPartitionTable() {
        val sectorSize = 4096
        val disk = ByteArray(sectorSize * 4)

        val entryOffset = sectorSize * 2
        val ebb = ByteBuffer.wrap(disk, entryOffset, 128).order(ByteOrder.LITTLE_ENDIAN)
        ebb.put(ByteArray(16) { 0x11 })
        ebb.put(ByteArray(16) { 0x22 })
        ebb.putLong(34L)
        ebb.putLong(133L)
        ebb.putLong(0L)
        "persist".forEach { ch ->
            ebb.put(ch.code.toByte())
            ebb.put(0)
        }

        val hdrOffset = sectorSize
        val hbb = ByteBuffer.wrap(disk, hdrOffset, 92).order(ByteOrder.LITTLE_ENDIAN)
        hbb.put("EFI PART".toByteArray(Charsets.US_ASCII))
        hbb.putInt(0x00010000)
        hbb.putInt(92)
        hbb.putInt(0)
        hbb.putInt(0)
        hbb.putLong(1L)
        hbb.putLong(999L)
        hbb.putLong(34L)
        hbb.putLong(990L)
        hbb.put(ByteArray(16) { 0x33 })
        hbb.putLong(2L)
        hbb.putInt(1)
        hbb.putInt(128)
        hbb.putInt(0)

        val crc = CRC32().apply { update(disk, hdrOffset, 92) }.value.toInt()
        ByteBuffer.wrap(disk, hdrOffset + 16, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)

        val parsed = GptParser.parseGpt(0, sectorSize, disk)
        assertEquals(1, parsed.size)
        assertEquals("persist", parsed[0].name)
        assertEquals(100L, parsed[0].numSectors)
        assertTrue(parsed[0].isCritical)
    }

    @Test
    fun firehoseProtocol_programsAndVerifiesSha256() {
        val ackRaw = "<response value=\"ACK\" rawmode=\"true\" />".toByteArray()
        val ackDone = "<response value=\"ACK\" />".toByteArray()
        val payload = ByteArray(4096) { 0x3C }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        val shaResp = "<log value=\"SHA256: $expectedSha\" /><response value=\"ACK\" />".toByteArray()

        val transport = ScriptedQdlTransport(ArrayDeque(listOf(ackRaw, ackDone, shaResp)))
        val firehose = FirehoseProtocol(transport) { _, _, _ -> }

        val actualSha = firehose.programStream(
            lun = 0,
            startSector = 10,
            numSectors = 1,
            sectorSize = 4096,
            payloadSizeToTarget = 4096,
            inputStream = ByteArrayInputStream(payload),
            isSparse = false
        ) { _, _ -> }

        assertEquals(expectedSha, actualSha)
        val remoteSha = firehose.getSha256Digest(0, 10, 1, 4096)
        assertEquals(expectedSha, remoteSha)
    }

    @Test
    fun fastbootProtocol_parsesInfoAndOkay() {
        val transport = ScriptedQdlTransport(
            ArrayDeque(
                listOf(
                    "INFOunlocked: yes".toByteArray(),
                    "OKAY".toByteArray()
                )
            )
        )
        val fb = FastbootProtocol(transport) { _, _, _ -> }
        val vars = fb.getAllVars()
        assertEquals("yes", vars["unlocked"])
    }

    @Test
    fun virtualDryRunTransport_runsFullSaharaFirehoseGptAndSha256Flow() {
        val virtualTransport = com.example.qdl.driver.VirtualQdlTargetTransport()
        val programmer = ByteArray(8192) { 0x51 }
        virtualTransport.setExpectedProgrammerSize(programmer.size)

        val sahara = SaharaProtocol(virtualTransport) { _, _, _ -> }
        val ids = sahara.uploadProgrammer(
            programmerSize = programmer.size.toLong(),
            source = SaharaProtocol.ByteArrayProgrammerSource(programmer),
            probeCommandIds = true
        ) { _, _ -> }
        assertEquals("0014E0E100000000", ids.msmHwid)

        val firehose = FirehoseProtocol(virtualTransport) { _, _, _ -> }
        val cfg = firehose.configure("ufs", 1048576)
        assertEquals(4096, cfg.sectorSizeBytes)

        val gptRaw = firehose.readSectorsToBytes(lun = 0, startSector = 0, numSectors = 6, sectorSize = 4096)
        val parts = GptParser.parseGpt(0, 4096, gptRaw)
        assertTrue(parts.any { it.name == "persist" })

        val sampleImage = ByteArray(8192) { 0x2B }
        val writtenSha = firehose.programStream(
            lun = 4,
            startSector = 34L,
            numSectors = 2L,
            sectorSize = 4096,
            payloadSizeToTarget = 1048576,
            inputStream = ByteArrayInputStream(sampleImage),
            isSparse = false
        ) { _, _ -> }
        val verifiedSha = firehose.getSha256Digest(4, 34L, 2L, 4096)
        assertEquals(writtenSha, verifiedSha)
    }

    @Test
    fun virtualDryRunTransport_emmcStorageUses512BSectorsAndSingleLunGpt() {
        val virtualTransport = com.example.qdl.driver.VirtualQdlTargetTransport(initialStorageType = "emmc")
        virtualTransport.skipSaharaForCommandSession()

        val firehose = FirehoseProtocol(virtualTransport) { _, _, _ -> }
        val cfg = firehose.configure("emmc", 131072)
        assertEquals("emmc", cfg.memoryName)
        assertEquals(512, cfg.sectorSizeBytes)

        val gptRaw = firehose.readSectorsToBytes(lun = 0, startSector = 0, numSectors = 6, sectorSize = 512)
        val parts = GptParser.parseGpt(0, 512, gptRaw)
        assertTrue(parts.any { it.name == "aboot" })
        assertTrue(parts.any { it.name == "boot" })
        assertTrue(parts.any { it.name == "system" })
    }

    @Test
    fun firehoseProtocol_eraseAndCustomXmlWorksOnVirtualTarget() {
        val virtualTransport = com.example.qdl.driver.VirtualQdlTargetTransport(initialStorageType = "ufs")
        virtualTransport.skipSaharaForCommandSession()

        val firehose = FirehoseProtocol(virtualTransport) { _, _, _ -> }
        firehose.configure("ufs", 1048576)
        firehose.eraseSectors(lun = 4, startSector = 34L, numSectors = 16L, sectorSize = 4096)
        val customResp = firehose.sendCustomXml("<nop/>")
        assertTrue(customResp.ack)
    }

    @Test
    fun fastbootProtocol_flashesErasesAndSwitchesSlotOnVirtualTarget() {
        val fbTransport = com.example.qdl.driver.VirtualFastbootTransport(storageType = "ufs")
        val fb = FastbootProtocol(fbTransport) { _, _, _ -> }

        val varsBefore = fb.getAllVars()
        assertEquals("ufs", varsBefore["storage-type"])
        assertEquals("a", varsBefore["current-slot"])

        fb.setActiveSlot("b")
        val varsAfterSlot = fb.getAllVars()
        assertEquals("b", varsAfterSlot["current-slot"])

        val sampleBoot = ByteArray(4096) { 0x7A }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(sampleBoot)
            .joinToString("") { "%02x".format(it) }
        val flashedSha = fb.flashPartition("boot_b", ByteArrayInputStream(sampleBoot), sampleBoot.size.toLong())
        assertEquals(expectedSha, flashedSha)

        val eraseRes = fb.erasePartition("userdata")
        assertTrue(eraseRes.ok)
    }

    @Test
    fun rawProgramXmlParser_tagsSourceXmlAndParsesPatches() {
        val xml = """
            <?xml version="1.0" ?>
            <data>
              <program SECTOR_SIZE_IN_BYTES="4096" filename="boot.img" label="boot_a" num_partition_sectors="64" physical_partition_number="4" sparse="false" start_sector="66" />
              <program SECTOR_SIZE_IN_BYTES="4096" filename="super.img" label="super" size_in_KB="512.0" physical_partition_number="0" sparse="true" start_sector="194" />
              <patch SECTOR_SIZE_IN_BYTES="4096" byte_offset="16" physical_partition_number="0" size_in_bytes="4" start_sector="NUM_DISK_SECTORS-5" value="CRC32(NUM_DISK_SECTORS-5,92)" what="Update primary GPT CRC" />
            </data>
        """.trimIndent()

        val parsed = RawProgramXmlParser.parseXml(
            inputStream = ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)),
            defaultSectorSize = 4096,
            sourceXmlName = "rawprogram4.xml"
        )

        assertEquals(2, parsed.programs.size)
        assertEquals("rawprogram4.xml", parsed.programs[0].sourceXmlName)
        assertEquals("boot_a", parsed.programs[0].label)
        assertEquals(4, parsed.programs[0].lun)
        assertEquals("super", parsed.programs[1].label)
        assertEquals(128L, parsed.programs[1].numSectors)
        assertTrue(parsed.programs[1].isSparse)

        assertEquals(1, parsed.patches.size)
        assertEquals("rawprogram4.xml", parsed.patches[0].sourceXmlName)
        assertEquals("Update primary GPT CRC", parsed.patches[0].what)
    }
}
