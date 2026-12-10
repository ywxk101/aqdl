package com.example.qdl.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.qdl.data.SafFileEntry
import com.example.qdl.data.SafFirmwareLoader
import com.example.qdl.data.SettingsRepository
import com.example.qdl.data.UserSettings
import com.example.qdl.driver.UsbHostController
import com.example.qdl.engine.QdlEngineService
import com.example.qdl.model.*
import com.example.qdl.protocol.RawProgramXmlParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class QdlUiState(
    val devices: List<ConnectedUsbDevice> = emptyList(),
    val selectedDeviceId: Int? = null,
    val sessionState: QdlSessionState = QdlSessionState.DISCONNECTED,
    val hardwareInfo: DeviceHardwareInfo = DeviceHardwareInfo(),
    val firmwareFolderName: String? = null,
    val programmerEntry: SafFileEntry? = null,
    val xmlFiles: List<XmlManifestFile> = emptyList(),
    val flashItems: List<FlashProgramItem> = emptyList(),
    val patchItems: List<PatchItem> = emptyList(),
    val partitions: List<GptPartition> = emptyList(),
    val backupFolderUri: Uri? = null,
    val backupFolderName: String? = null,
    val backupHistory: List<BackupRecord> = emptyList(),
    val fastbootVars: Map<String, String> = emptyMap(),
    val pipelineSteps: List<OneClickStepProgress> = OneClickStage.entries.map {
        OneClickStepProgress(it, OneClickStageStatus.PENDING)
    },
    val showPipeline: Boolean = false,
    val progress: Float = 0f,
    val progressLabel: String = "",
    val transferSpeedMbps: Double = 0.0,
    val maxPayloadToTarget: Int = 1048576,
    val activeError: QdlError? = null,
    val logs: List<LogEntry> = emptyList(),
    val qdlCommandHistory: List<CommandHistoryEntry> = emptyList(),
    val fastbootCommandHistory: List<CommandHistoryEntry> = emptyList(),
    val isCommandExecuting: Boolean = false,
    val settings: UserSettings = UserSettings()
) {
    val xmlFileNames: List<String>
        get() = xmlFiles.map { it.name }

    val selectedXmlFiles: List<XmlManifestFile>
        get() = xmlFiles.filter { it.selected }

    val activeDevice: ConnectedUsbDevice?
        get() = devices.firstOrNull { it.deviceId == selectedDeviceId }
            ?: devices.firstOrNull()
            ?: if (settings.dryRunMode) ConnectedUsbDevice.virtualDryRunDevice(settings.preferredStorage) else null
}

class QdlViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    private val safLoader = SafFirmwareLoader(application)
    private val logIdSeq = AtomicLong(1L)
    private val cmdIdSeq = AtomicLong(1L)

    private val _uiState = MutableStateFlow(QdlUiState())
    val uiState: StateFlow<QdlUiState> = _uiState.asStateFlow()

    private val usbHost = UsbHostController(application) { msg ->
        appendLog(LogLevel.INFO, "USB", msg)
    }

    private val engine = QdlEngineService(
        context = application,
        usbHost = usbHost,
        safLoader = safLoader,
        log = { level, tag, msg -> appendLog(level, tag, msg) }
    )

    private var activeJob: Job? = null

    init {
        usbHost.startMonitoring()
        appendLog(LogLevel.INFO, "QDL", "免 Root Android USB Host QDL 引擎已就绪")

        viewModelScope.launch {
            settingsRepo.settings.collect { userSettings ->
                _uiState.update { state ->
                    val updatedSession = deriveSessionState(
                        devices = state.devices,
                        selectedId = state.selectedDeviceId,
                        currentSession = state.sessionState,
                        dryRun = userSettings.dryRunMode
                    )
                    state.copy(settings = userSettings, sessionState = updatedSession)
                }
            }
        }

        viewModelScope.launch {
            usbHost.devices.collect { list ->
                _uiState.update { state ->
                    val current = list.firstOrNull { it.deviceId == state.selectedDeviceId }
                        ?: list.firstOrNull()
                    val derivedSession = deriveSessionState(
                        devices = list,
                        selectedId = current?.deviceId,
                        currentSession = state.sessionState,
                        dryRun = state.settings.dryRunMode
                    )
                    state.copy(
                        devices = list,
                        selectedDeviceId = current?.deviceId,
                        sessionState = derivedSession
                    )
                }
            }
        }
    }

    private fun deriveSessionState(
        devices: List<ConnectedUsbDevice>,
        selectedId: Int?,
        currentSession: QdlSessionState,
        dryRun: Boolean
    ): QdlSessionState {
        if (currentSession == QdlSessionState.BUSY) return QdlSessionState.BUSY
        val current = devices.firstOrNull { it.deviceId == selectedId } ?: devices.firstOrNull()
        return when {
            current == null && dryRun -> if (currentSession == QdlSessionState.FIREHOSE_READY) {
                QdlSessionState.FIREHOSE_READY
            } else {
                QdlSessionState.SAHARA_HANDSHAKE
            }
            current == null -> QdlSessionState.DISCONNECTED
            !current.hasPermission -> QdlSessionState.PERMISSION_REQUIRED
            current.driverProfile.supportsFastboot -> QdlSessionState.FASTBOOT_READY
            currentSession == QdlSessionState.FIREHOSE_READY -> QdlSessionState.FIREHOSE_READY
            else -> QdlSessionState.SAHARA_HANDSHAKE
        }
    }

    override fun onCleared() {
        super.onCleared()
        usbHost.stopMonitoring()
    }

    fun appendLog(level: LogLevel, tag: String, message: String) {
        val entry = LogEntry(
            id = logIdSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = message
        )
        _uiState.update { state ->
            val trimmed = if (state.logs.size >= 800) state.logs.drop(100) else state.logs
            state.copy(logs = trimmed + entry)
        }
    }

    fun scanUsbDevices() {
        usbHost.refreshDevices()
        val count = _uiState.value.devices.size
        appendLog(LogLevel.INFO, "USB", "USB Host 扫描完成: 发现 $count 台设备")
    }

    fun selectDevice(deviceId: Int) {
        _uiState.update { it.copy(selectedDeviceId = deviceId) }
    }

    fun requestUsbPermission(deviceId: Int) {
        if (deviceId < 0) return
        usbHost.requestPermission(deviceId)
    }

    fun dismissError() {
        _uiState.update { it.copy(activeError = null) }
    }

    fun onFirmwareFolderSelected(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        viewModelScope.launch {
            try {
                val sectorSize = if (_uiState.value.settings.preferredStorage == "emmc") 512 else 4096
                val bundle = safLoader.scanFirmwareTree(uri, defaultSectorSize = sectorSize)
                _uiState.update { state ->
                    val dryRun = state.settings.dryRunMode
                    val selectedXmlNames = bundle.xmlFiles.filter { it.selected }.map { it.name }.toSet()
                    val adjustedPrograms = if (dryRun) {
                        bundle.programs.map { item ->
                            item.copy(selected = item.sourceXmlName in selectedXmlNames)
                        }
                    } else {
                        bundle.programs
                    }
                    state.copy(
                        firmwareFolderName = bundle.folderName,
                        programmerEntry = bundle.programmer ?: state.programmerEntry,
                        xmlFiles = bundle.xmlFiles,
                        flashItems = adjustedPrograms,
                        patchItems = bundle.patches,
                        activeError = null
                    )
                }
                appendLog(
                    LogLevel.SUCCESS,
                    "SAF",
                    "已加载固件目录「${bundle.folderName}」: 发现 ${bundle.xmlFiles.size} 个 XML (${bundle.programs.size} 个镜像, ${bundle.patches.size} 条补丁), 引导=${bundle.programmer?.name ?: "未找到"}"
                )
            } catch (e: QdlProtocolException) {
                reportError(e.qdlError)
            } catch (e: Exception) {
                reportError(QdlError.firmwareParseError(e.message ?: "读取固件目录失败"))
            }
        }
    }

    fun onProgrammerSelected(uri: Uri) {
        viewModelScope.launch {
            try {
                val entry = safLoader.inspectSingleFile(uri)
                _uiState.update { it.copy(programmerEntry = entry, activeError = null) }
                appendLog(
                    LogLevel.SUCCESS,
                    "SAF",
                    "已单独选择引导文件: ${entry.name} (${entry.sizeBytes / 1024} KB)"
                )
            } catch (e: Exception) {
                reportError(QdlError.storageIoError(e.message ?: "无法读取引导文件"))
            }
        }
    }

    fun onRawProgramXmlsSelected(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            try {
                val sectorSize = if (_uiState.value.settings.preferredStorage == "emmc") 512 else 4096
                val allPrograms = mutableListOf<FlashProgramItem>()
                val allPatches = mutableListOf<PatchItem>()
                val xmlEntries = mutableListOf<XmlManifestFile>()

                uris.forEach { uri ->
                    val entry = safLoader.inspectSingleFile(uri)
                    val parsed = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        RawProgramXmlParser.parseXml(it, sectorSize, sourceXmlName = entry.name)
                    } ?: throw QdlProtocolException(QdlError.firmwareParseError("无法打开 XML: ${entry.name}"))

                    val isPatchOnly = (entry.name.lowercase().startsWith("patch") && parsed.programs.isEmpty()) ||
                        (parsed.programs.isEmpty() && parsed.patches.isNotEmpty())
                    xmlEntries.add(
                        XmlManifestFile(
                            id = "${entry.name}_$uri",
                            name = entry.name,
                            uriString = uri.toString(),
                            sizeBytes = entry.sizeBytes,
                            isPatch = isPatchOnly,
                            programCount = parsed.programs.size,
                            patchCount = parsed.patches.size,
                            selected = true
                        )
                    )
                    allPrograms.addAll(parsed.programs)
                    allPatches.addAll(parsed.patches)
                }

                _uiState.update { state ->
                    val dryRun = state.settings.dryRunMode
                    state.copy(
                        firmwareFolderName = null,
                        xmlFiles = xmlEntries,
                        flashItems = allPrograms.map { it.copy(selected = dryRun) },
                        patchItems = allPatches,
                        activeError = null
                    )
                }
                appendLog(
                    LogLevel.SUCCESS,
                    "XML",
                    "已单独解析 ${xmlEntries.joinToString(", ") { it.name }}: ${allPrograms.size} 个分区项, ${allPatches.size} 条补丁"
                )
            } catch (e: QdlProtocolException) {
                reportError(e.qdlError)
            } catch (e: Exception) {
                reportError(QdlError.firmwareParseError(e.message ?: "XML 解析失败"))
            }
        }
    }

    fun loadSampleDryRunManifest(storageOverride: String? = null) {
        val targetStorage = storageOverride ?: _uiState.value.settings.preferredStorage
        val isEmmc = targetStorage.equals("emmc", ignoreCase = true)
        val sectorSize = if (isEmmc) 512 else 4096
        val sampleItems = if (isEmmc) {
            listOf(
                FlashProgramItem("sim_emmc_sbl1", 0, "sbl1", "sbl1.mbn", 34L, 1024L, sectorSize, false, "rawprogram0_emmc_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_emmc_aboot", 0, "aboot", "emmc_appsboot.mbn", 4130L, 2048L, sectorSize, false, "rawprogram0_emmc_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_emmc_boot", 0, "boot", "boot.img", 10786L, 4096L, sectorSize, false, "rawprogram0_emmc_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_emmc_recovery", 0, "recovery", "recovery.img", 14882L, 4096L, sectorSize, false, "rawprogram0_emmc_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_emmc_system", 0, "system", "system.img", 18978L, 8192L, sectorSize, true, "rawprogram0_emmc_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_emmc_vendor", 0, "vendor", "vendor.img", 27170L, 4096L, sectorSize, true, "rawprogram0_emmc_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_emmc_userdata", 0, "userdata", "userdata.img", 31266L, 16384L, sectorSize, true, "rawprogram_wipe_sim.xml", status = FlashItemStatus.READY, selected = false)
            )
        } else {
            listOf(
                FlashProgramItem("sim_ufs_xbl", 1, "xbl_a", "xbl.elf", 34L, 64L, sectorSize, false, "rawprogram1_ufs_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_ufs_abl", 4, "abl_a", "abl.elf", 34L, 32L, sectorSize, false, "rawprogram4_ufs_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_ufs_boot", 4, "boot_a", "boot.img", 66L, 64L, sectorSize, false, "rawprogram4_ufs_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_ufs_init_boot", 4, "init_boot_a", "init_boot.img", 130L, 32L, sectorSize, false, "rawprogram4_ufs_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_ufs_vbmeta", 4, "vbmeta_a", "vbmeta.img", 162L, 16L, sectorSize, false, "rawprogram4_ufs_sim.xml", status = FlashItemStatus.READY, selected = true),
                FlashProgramItem("sim_ufs_modem", 4, "modem_a", "NON-HLOS.bin", 178L, 64L, sectorSize, false, "rawprogram4_ufs_sim.xml", status = FlashItemStatus.READY, selected = false),
                FlashProgramItem("sim_ufs_super", 0, "super", "super.img", 194L, 128L, sectorSize, true, "rawprogram0_ufs_sim.xml", status = FlashItemStatus.READY, selected = true)
            )
        }
        val samplePatches = listOf(
            PatchItem(0, "NUM_DISK_SECTORS-5", 16, 4, "CRC32(NUM_DISK_SECTORS-5,92)", "更新主 GPT CRC 校验", "patch0_sim.xml")
        )
        val sampleXmlFiles = if (isEmmc) {
            listOf(
                XmlManifestFile("sim_xml_emmc_0", "rawprogram0_emmc_sim.xml", isPatch = false, programCount = 6, patchCount = 0, selected = true),
                XmlManifestFile("sim_xml_emmc_wipe", "rawprogram_wipe_sim.xml", isPatch = false, programCount = 1, patchCount = 0, selected = false),
                XmlManifestFile("sim_xml_patch0", "patch0_sim.xml", isPatch = true, programCount = 0, patchCount = 1, selected = true)
            )
        } else {
            listOf(
                XmlManifestFile("sim_xml_ufs_0", "rawprogram0_ufs_sim.xml", isPatch = false, programCount = 1, patchCount = 0, selected = true),
                XmlManifestFile("sim_xml_ufs_1", "rawprogram1_ufs_sim.xml", isPatch = false, programCount = 1, patchCount = 0, selected = true),
                XmlManifestFile("sim_xml_ufs_4", "rawprogram4_ufs_sim.xml", isPatch = false, programCount = 5, patchCount = 0, selected = true),
                XmlManifestFile("sim_xml_patch0", "patch0_sim.xml", isPatch = true, programCount = 0, patchCount = 1, selected = true)
            )
        }
        _uiState.update {
            it.copy(
                firmwareFolderName = "模拟空刷固件清单 (${if (isEmmc) "eMMC" else "UFS"})",
                xmlFiles = sampleXmlFiles,
                flashItems = sampleItems,
                patchItems = samplePatches,
                activeError = null
            )
        }
        appendLog(
            LogLevel.WARN,
            "XML",
            "已生成 ${if (isEmmc) "eMMC (512B)" else "UFS (4096B)"} 模拟烧录清单 (${sampleXmlFiles.size} 个 XML, ${sampleItems.size} 项)"
        )
    }

    fun toggleXmlFile(xmlId: String) {
        _uiState.update { state ->
            val target = state.xmlFiles.firstOrNull { it.id == xmlId } ?: return@update state
            val newSelected = !target.selected
            val updatedXmls = state.xmlFiles.map { xml ->
                if (xml.id == xmlId) xml.copy(selected = newSelected) else xml
            }
            val updatedItems = if (target.isPatch) {
                state.flashItems
            } else {
                val dryRun = state.settings.dryRunMode
                state.flashItems.map { item ->
                    if (item.sourceXmlName == target.name) {
                        val canEnable = newSelected && (dryRun || item.fileUriString != null)
                        item.copy(selected = canEnable)
                    } else item
                }
            }
            state.copy(xmlFiles = updatedXmls, flashItems = updatedItems)
        }
    }

    fun setAllXmlFilesSelected(selected: Boolean) {
        _uiState.update { state ->
            val dryRun = state.settings.dryRunMode
            state.copy(
                xmlFiles = state.xmlFiles.map { it.copy(selected = selected) },
                flashItems = state.flashItems.map { item ->
                    val canEnable = selected && (dryRun || item.fileUriString != null)
                    item.copy(selected = canEnable)
                }
            )
        }
    }

    fun onBindImageToFlashItem(itemId: String, uri: Uri) {
        viewModelScope.launch {
            try {
                val entry = safLoader.inspectSingleFile(uri)
                val isSparse = safLoader.checkIsSparse(uri)
                _uiState.update { state ->
                    state.copy(
                        flashItems = state.flashItems.map { item ->
                            if (item.id == itemId) {
                                item.copy(
                                    fileUriString = uri.toString(),
                                    fileSizeBytes = entry.sizeBytes,
                                    isSparse = item.isSparse || isSparse,
                                    status = FlashItemStatus.READY,
                                    selected = true
                                )
                            } else item
                        }
                    )
                }
                appendLog(
                    LogLevel.INFO,
                    "SAF",
                    "已关联镜像文件 ${entry.name} (${entry.sizeBytes / 1024} KB)"
                )
            } catch (e: Exception) {
                reportError(QdlError.storageIoError(e.message ?: "关联镜像文件失败"))
            }
        }
    }

    fun toggleFlashItem(id: String) {
        _uiState.update { state ->
            val updatedItems = state.flashItems.map { item ->
                if (item.id == id) {
                    item.copy(selected = !item.selected)
                } else item
            }
            val toggled = updatedItems.firstOrNull { it.id == id }
            val updatedXmls = if (toggled != null && toggled.sourceXmlName.isNotBlank()) {
                val anySelectedInXml = updatedItems.any { it.sourceXmlName == toggled.sourceXmlName && it.selected }
                state.xmlFiles.map { xml ->
                    if (!xml.isPatch && xml.name == toggled.sourceXmlName) {
                        xml.copy(selected = anySelectedInXml)
                    } else xml
                }
            } else {
                state.xmlFiles
            }
            state.copy(flashItems = updatedItems, xmlFiles = updatedXmls)
        }
    }

    fun setAllFlashItemsSelected(selected: Boolean) {
        _uiState.update { state ->
            state.copy(
                xmlFiles = state.xmlFiles.map { xml ->
                    if (xml.isPatch) xml else xml.copy(selected = selected)
                },
                flashItems = state.flashItems.map { item -> item.copy(selected = selected) }
            )
        }
    }

    fun selectOnlyBoundFlashItems() {
        _uiState.update { state ->
            val updatedItems = state.flashItems.map { item ->
                item.copy(selected = item.fileUriString != null)
            }
            state.copy(
                xmlFiles = state.xmlFiles.map { xml ->
                    if (xml.isPatch) xml else xml.copy(
                        selected = updatedItems.any { it.sourceXmlName == xml.name && it.selected }
                    )
                },
                flashItems = updatedItems
            )
        }
    }

    fun setBackupFolder(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val label = safLoader.inspectSingleFile(uri).name
        _uiState.update { it.copy(backupFolderUri = uri, backupFolderName = label) }
        appendLog(LogLevel.INFO, "备份", "已设置备份输出目录: $label")
    }

    fun connectHandshakeAndReadGpt() {
        val state = _uiState.value
        val device = state.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val progUri = state.programmerEntry?.uri
        if (progUri == null && !state.settings.dryRunMode) {
            reportError(QdlError.saharaProgrammerRejected(0x01))
            return
        }

        launchBusyTask {
            val result = engine.connectSaharaAndReadPartitions(
                device = device,
                programmerUri = progUri,
                settings = _uiState.value.settings
            ) { progress, label ->
                _uiState.update { it.copy(progress = progress, progressLabel = label) }
            }
            _uiState.update {
                it.copy(
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    hardwareInfo = result.hardwareInfo,
                    partitions = result.partitions,
                    maxPayloadToTarget = result.maxPayloadToTarget,
                    progress = 1f,
                    progressLabel = "Firehose 与 GPT 分区表就绪"
                )
            }
        }
    }

    fun flashSelectedItems() {
        val state = _uiState.value
        val device = state.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val progUri = state.programmerEntry?.uri

        val selectedXmlNames = state.xmlFiles.filter { it.selected }.map { it.name }.toSet()
        val activePatches = state.patchItems.filter {
            it.sourceXmlName.isBlank() || selectedXmlNames.isEmpty() || it.sourceXmlName in selectedXmlNames
        }

        launchBusyTask {
            val updated = engine.flashFirmwareItems(
                device = device,
                programmerUri = progUri,
                items = state.flashItems,
                patches = activePatches,
                settings = state.settings,
                payloadSizeToTarget = state.maxPayloadToTarget,
                onItemUpdate = { item ->
                    _uiState.update { s ->
                        s.copy(flashItems = s.flashItems.map { if (it.id == item.id) item else it })
                    }
                },
                onProgress = { progress, label, speed ->
                    _uiState.update {
                        it.copy(progress = progress, progressLabel = label, transferSpeedMbps = speed)
                    }
                }
            )
            _uiState.update {
                it.copy(
                    flashItems = updated,
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    progress = 1f
                )
            }
        }
    }

    fun runOneClickAutoFlash() {
        val state = _uiState.value
        val device = state.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val progUri = state.programmerEntry?.uri
        if (progUri == null && !state.settings.dryRunMode) {
            reportError(QdlError.saharaProgrammerRejected(0x01))
            return
        }

        val initialSteps = OneClickStage.entries.map {
            OneClickStepProgress(it, OneClickStageStatus.PENDING)
        }
        _uiState.update { it.copy(showPipeline = true, pipelineSteps = initialSteps) }

        fun markStage(stage: OneClickStage, status: OneClickStageStatus, detail: String = "") {
            _uiState.update { s ->
                s.copy(
                    pipelineSteps = s.pipelineSteps.map {
                        if (it.stage == stage) it.copy(status = status, detail = detail) else it
                    }
                )
            }
        }

        launchBusyTask(onFailureStage = { currentErr ->
            _uiState.update { s ->
                s.copy(
                    pipelineSteps = s.pipelineSteps.map {
                        if (it.status == OneClickStageStatus.RUNNING) {
                            it.copy(status = OneClickStageStatus.FAILED, detail = currentErr.code)
                        } else it
                    }
                )
            }
        }) {
            markStage(OneClickStage.USB_HANDSHAKE, OneClickStageStatus.RUNNING)
            val usbTag = if (_uiState.value.settings.dryRunMode) {
                "模拟-${_uiState.value.settings.preferredStorage.uppercase()}"
            } else {
                "${device.vidHex}:${device.pidHex}"
            }
            markStage(OneClickStage.USB_HANDSHAKE, OneClickStageStatus.DONE, usbTag)

            markStage(OneClickStage.SAHARA_UPLOAD, OneClickStageStatus.RUNNING)
            markStage(OneClickStage.FIREHOSE_INIT, OneClickStageStatus.RUNNING)
            val handshake = engine.connectSaharaAndReadPartitions(
                device = device,
                programmerUri = progUri,
                settings = _uiState.value.settings
            ) { progress, label ->
                _uiState.update { it.copy(progress = progress * 0.25f, progressLabel = label) }
            }
            markStage(OneClickStage.SAHARA_UPLOAD, OneClickStageStatus.DONE, handshake.hardwareInfo.msmHwid)
            markStage(OneClickStage.FIREHOSE_INIT, OneClickStageStatus.DONE, "${handshake.partitions.size} GPT")
            _uiState.update {
                it.copy(
                    hardwareInfo = handshake.hardwareInfo,
                    partitions = handshake.partitions,
                    maxPayloadToTarget = handshake.maxPayloadToTarget
                )
            }

            // Critical Backup stage
            val criticalParts = handshake.partitions.filter { it.isCritical }.take(4)
            if (_uiState.value.settings.autoBackupCritical && criticalParts.isNotEmpty()) {
                markStage(OneClickStage.BACKUP_CRITICAL, OneClickStageStatus.RUNNING)
                for (part in criticalParts) {
                    val rec = engine.backupPartition(
                        device = device,
                        partition = part,
                        backupTreeUri = _uiState.value.backupFolderUri,
                        settings = _uiState.value.settings
                    ) { p, label, speed ->
                        _uiState.update { it.copy(progress = 0.25f + p * 0.15f, progressLabel = label, transferSpeedMbps = speed) }
                    }
                    _uiState.update { s -> s.copy(backupHistory = listOf(rec) + s.backupHistory) }
                }
                markStage(OneClickStage.BACKUP_CRITICAL, OneClickStageStatus.DONE, "${criticalParts.size} OK")
            } else {
                markStage(OneClickStage.BACKUP_CRITICAL, OneClickStageStatus.SKIPPED)
            }

            // Flash + Verify
            markStage(OneClickStage.FLASH_FIRMWARE, OneClickStageStatus.RUNNING)
            if (_uiState.value.settings.autoVerifySha256) {
                markStage(OneClickStage.VERIFY_SHA256, OneClickStageStatus.RUNNING)
            }
            val activeXmlNames = _uiState.value.xmlFiles.filter { it.selected }.map { it.name }.toSet()
            val activePatches = _uiState.value.patchItems.filter {
                it.sourceXmlName.isBlank() || activeXmlNames.isEmpty() || it.sourceXmlName in activeXmlNames
            }
            val flashed = engine.flashFirmwareItems(
                device = device,
                programmerUri = null,
                items = _uiState.value.flashItems,
                patches = activePatches,
                settings = _uiState.value.settings,
                payloadSizeToTarget = handshake.maxPayloadToTarget,
                onItemUpdate = { item ->
                    _uiState.update { s ->
                        s.copy(flashItems = s.flashItems.map { if (it.id == item.id) item else it })
                    }
                },
                onProgress = { p, label, speed ->
                    _uiState.update {
                        it.copy(progress = 0.40f + p * 0.55f, progressLabel = label, transferSpeedMbps = speed)
                    }
                }
            )
            markStage(OneClickStage.FLASH_FIRMWARE, OneClickStageStatus.DONE)
            markStage(
                OneClickStage.VERIFY_SHA256,
                if (_uiState.value.settings.autoVerifySha256) OneClickStageStatus.DONE else OneClickStageStatus.SKIPPED
            )

            // Safe reboot
            markStage(OneClickStage.SAFE_REBOOT, OneClickStageStatus.RUNNING)
            engine.switchActiveSlotAndReboot(
                device = device,
                targetLun = 0,
                rebootAfter = true,
                settings = _uiState.value.settings
            )
            markStage(OneClickStage.SAFE_REBOOT, OneClickStageStatus.DONE)

            _uiState.update {
                it.copy(
                    flashItems = flashed,
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    progress = 1f,
                    transferSpeedMbps = 0.0
                )
            }
        }
    }

    fun backupSinglePartition(partition: GptPartition) {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        launchBusyTask {
            val rec = engine.backupPartition(
                device = device,
                partition = partition,
                backupTreeUri = _uiState.value.backupFolderUri,
                settings = _uiState.value.settings
            ) { p, label, speed ->
                _uiState.update { it.copy(progress = p, progressLabel = label, transferSpeedMbps = speed) }
            }
            _uiState.update { s ->
                s.copy(
                    backupHistory = listOf(rec) + s.backupHistory,
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    progress = 1f,
                    transferSpeedMbps = 0.0
                )
            }
        }
    }

    fun flashSinglePartitionEdl(partition: GptPartition, imageUri: Uri?) {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val progUri = _uiState.value.programmerEntry?.uri
        launchBusyTask {
            engine.flashSinglePartitionEdl(
                device = device,
                programmerUri = progUri,
                partition = partition,
                imageUri = imageUri,
                settings = _uiState.value.settings
            ) { p, label, speed ->
                _uiState.update { it.copy(progress = p, progressLabel = label, transferSpeedMbps = speed) }
            }
            _uiState.update {
                it.copy(
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    progress = 1f,
                    progressLabel = "分区 ${partition.name} 刷写完成",
                    transferSpeedMbps = 0.0
                )
            }
        }
    }

    fun eraseSinglePartitionEdl(partition: GptPartition) {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        launchBusyTask {
            engine.eraseSinglePartitionEdl(
                device = device,
                partition = partition,
                settings = _uiState.value.settings
            )
            _uiState.update {
                it.copy(
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    progress = 1f,
                    progressLabel = "分区 ${partition.name} 已擦除"
                )
            }
        }
    }

    fun backupCriticalPartitions() {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val critical = _uiState.value.partitions.filter { it.isCritical }
        if (critical.isEmpty()) return

        launchBusyTask {
            critical.forEachIndexed { idx, part ->
                val rec = engine.backupPartition(
                    device = device,
                    partition = part,
                    backupTreeUri = _uiState.value.backupFolderUri,
                    settings = _uiState.value.settings
                ) { p, label, speed ->
                    val overall = (idx + p) / critical.size.toFloat()
                    _uiState.update { it.copy(progress = overall, progressLabel = label, transferSpeedMbps = speed) }
                }
                _uiState.update { s -> s.copy(backupHistory = listOf(rec) + s.backupHistory) }
            }
            _uiState.update {
                it.copy(sessionState = QdlSessionState.FIREHOSE_READY, progress = 1f, transferSpeedMbps = 0.0)
            }
        }
    }

    fun runFastbootAction(action: String) {
        val state = _uiState.value
        val device = state.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        launchBusyTask {
            val vars = engine.performFastbootAction(
                device = device,
                action = action,
                settings = _uiState.value.settings
            )
            _uiState.update { s ->
                val unlocked = vars["unlocked"]?.equals("yes", ignoreCase = true)
                    ?: s.hardwareInfo.bootloaderUnlocked
                val slot = vars["current-slot"] ?: s.hardwareInfo.activeSlot
                s.copy(
                    fastbootVars = if (vars.isNotEmpty()) vars else s.fastbootVars,
                    hardwareInfo = s.hardwareInfo.copy(bootloaderUnlocked = unlocked, activeSlot = slot),
                    sessionState = QdlSessionState.FASTBOOT_READY,
                    progress = 1f
                )
            }
        }
    }

    fun flashPartitionFastboot(partitionName: String, imageUri: Uri?) {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val cleanName = partitionName.trim()
        if (cleanName.isBlank()) return

        launchBusyTask {
            val sha = engine.flashPartitionFastboot(
                device = device,
                partitionName = cleanName,
                imageUri = imageUri,
                settings = _uiState.value.settings
            ) { p, label, speed ->
                _uiState.update { it.copy(progress = p, progressLabel = label, transferSpeedMbps = speed) }
            }
            appendLog(LogLevel.SUCCESS, "Fastboot", "分区 $cleanName 刷写成功 (SHA-256: ${sha.take(16)}...)")
            _uiState.update {
                it.copy(
                    sessionState = QdlSessionState.FASTBOOT_READY,
                    progress = 1f,
                    progressLabel = "Fastboot 刷写 $cleanName 完成",
                    transferSpeedMbps = 0.0
                )
            }
        }
    }

    fun erasePartitionFastboot(partitionName: String) {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        val cleanName = partitionName.trim()
        if (cleanName.isBlank()) return

        launchBusyTask {
            engine.erasePartitionFastboot(
                device = device,
                partitionName = cleanName,
                settings = _uiState.value.settings
            )
            _uiState.update {
                it.copy(
                    sessionState = QdlSessionState.FASTBOOT_READY,
                    progress = 1f,
                    progressLabel = "Fastboot 已擦除 $cleanName"
                )
            }
        }
    }

    fun switchSlotAndReboot(targetLun: Int) {
        val device = _uiState.value.activeDevice ?: return
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            return
        }
        launchBusyTask {
            engine.switchActiveSlotAndReboot(
                device = device,
                targetLun = targetLun,
                rebootAfter = true,
                settings = _uiState.value.settings
            )
            _uiState.update {
                it.copy(
                    hardwareInfo = it.hardwareInfo.copy(activeSlot = if (targetLun == 4) "a" else "b"),
                    sessionState = QdlSessionState.FIREHOSE_READY,
                    progress = 1f
                )
            }
        }
    }

    fun clearCommandHistory(channel: CommandChannel) {
        _uiState.update { state ->
            if (channel == CommandChannel.FASTBOOT) {
                state.copy(fastbootCommandHistory = emptyList())
            } else {
                state.copy(qdlCommandHistory = emptyList())
            }
        }
    }

    fun executeCustomCommand(rawInput: String, channel: CommandChannel) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        val targetChannel = if (channel == CommandChannel.FASTBOOT) {
            CommandChannel.FASTBOOT
        } else {
            CommandChannel.FIREHOSE
        }

        when (trimmed.lowercase()) {
            "clear", "cls" -> {
                clearCommandHistory(targetChannel)
                return
            }
            "help", "?" -> {
                val helpOut = if (targetChannel == CommandChannel.FASTBOOT) {
                    """
                    |Fastboot 常用自定义指令说明：
                    |· 查询变量: getvar:all · getvar:unlocked · getvar:current-slot
                    |· 解锁与设备信息: oem device-info · flashing get_unlock_ability · oem get_unlock_data
                    |· 槽位与分区: set_active:a · set_active:b · erase:cache
                    |· 重启切换: reboot-edl · reboot-bootloader · reboot-recovery · reboot
                    |· 内置快捷指令: status (查看设备状态) · clear (清空输出) · help (显示帮助)
                    """.trimMargin()
                } else {
                    """
                    |QDL (Firehose XML) 常用自定义指令说明：
                    |· 连通测试: <nop/>
                    |· 存储探测: <getstorageinfo physical_partition_number="0"/>
                    |· 读取摘要: <getsha256digest physical_partition_number="0" start_sector="34" num_partition_sectors="4"/>
                    |· 设置启动 LUN: <setbootablestoragedrive value="4"/>
                    |· 电源控制: <power value="reset"/>
                    |· 内置快捷指令: status (查看设备状态) · clear (清空输出) · help (显示帮助)
                    """.trimMargin()
                }
                recordCommandResult(trimmed, targetChannel, helpOut, true)
                return
            }
            "status" -> {
                val s = _uiState.value
                val dev = s.activeDevice
                val info = if (dev == null) {
                    "当前未连接任何设备，且未开启模拟空刷模式。"
                } else {
                    val channelLabel = if (targetChannel == CommandChannel.FASTBOOT) "Fastboot" else "QDL Firehose"
                    "通道=$channelLabel | 设备=${dev.driverProfile.vendorName} | VID:PID=${dev.vidHex}:${dev.pidHex} | 介质=${s.settings.preferredStorage.uppercase()} | 模拟=${s.settings.dryRunMode}"
                }
                recordCommandResult(trimmed, targetChannel, info, true)
                return
            }
        }

        val state = _uiState.value
        val device = state.activeDevice
        if (device == null) {
            recordCommandResult(trimmed, targetChannel, "错误：未连接目标手机。请接入 OTG 设备或开启“模拟空刷测试开关”。", false)
            return
        }
        if (!device.hasPermission) {
            requestUsbPermission(device.deviceId)
            recordCommandResult(trimmed, targetChannel, "需要 USB 权限：请在系统弹窗中授权访问该设备。", false)
            return
        }

        if (_uiState.value.isCommandExecuting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCommandExecuting = true) }
            try {
                val (ok, output) = engine.executeCustomCommand(
                    device = device,
                    channel = targetChannel,
                    rawCommand = trimmed,
                    settings = state.settings
                )
                recordCommandResult(trimmed, targetChannel, output, ok)
            } catch (e: QdlProtocolException) {
                recordCommandResult(trimmed, targetChannel, "[${e.qdlError.code}] ${e.qdlError.rawDetail}", false)
            } catch (e: Exception) {
                recordCommandResult(trimmed, targetChannel, "执行异常: ${e.message ?: "Unknown error"}", false)
            } finally {
                _uiState.update { it.copy(isCommandExecuting = false) }
            }
        }
    }

    private fun recordCommandResult(
        cmd: String,
        channel: CommandChannel,
        output: String,
        success: Boolean
    ) {
        val entry = CommandHistoryEntry(
            id = cmdIdSeq.getAndIncrement(),
            command = cmd,
            channel = channel,
            output = output,
            success = success,
            timestampMs = System.currentTimeMillis()
        )
        _uiState.update { s ->
            if (channel == CommandChannel.FASTBOOT) {
                val trimmed = if (s.fastbootCommandHistory.size >= 100) s.fastbootCommandHistory.drop(20) else s.fastbootCommandHistory
                s.copy(fastbootCommandHistory = trimmed + entry)
            } else {
                val trimmed = if (s.qdlCommandHistory.size >= 100) s.qdlCommandHistory.drop(20) else s.qdlCommandHistory
                s.copy(qdlCommandHistory = trimmed + entry)
            }
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    fun buildExportLogsText(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return _uiState.value.logs.joinToString("\n") { entry ->
            "[${fmt.format(Date(entry.timestampMs))}] [${entry.level.name}] [${entry.tag}] ${entry.message}"
        }
    }

    fun setAutoVerify(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoVerify(enabled) }
    }

    fun setAutoBackup(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoBackup(enabled) }
    }

    fun setPreferredStorage(storage: String) {
        val normalized = if (storage.equals("emmc", ignoreCase = true)) "emmc" else "ufs"
        viewModelScope.launch {
            settingsRepo.setPreferredStorage(normalized)
            val sector = if (normalized == "emmc") 512 else 4096
            val luns = if (normalized == "emmc") 1 else 6
            _uiState.update { s ->
                s.copy(
                    hardwareInfo = s.hardwareInfo.copy(
                        storageType = normalized,
                        sectorSizeBytes = sector,
                        lunCount = luns
                    )
                )
            }
            if (_uiState.value.firmwareFolderName?.startsWith("模拟空刷固件清单") == true) {
                loadSampleDryRunManifest(normalized)
            }
            appendLog(
                LogLevel.INFO,
                "存储介质",
                "已切换目标存储类型为 ${normalized.uppercase()} (扇区 ${sector}B, $luns 个 LUN)"
            )
        }
    }

    fun setProbeSaharaIds(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setProbeSaharaIds(enabled) }
    }

    fun setMaxPayloadKb(kb: Int) {
        viewModelScope.launch { settingsRepo.setMaxPayloadKb(kb) }
    }

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setDarkTheme(enabled) }
    }

    fun setDryRunMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setDryRunMode(enabled)
            appendLog(
                if (enabled) LogLevel.WARN else LogLevel.INFO,
                "模式切换",
                if (enabled) "已开启模拟空刷测试模式（不写入真实硬件）" else "已切回真实 USB Host 硬件线刷模式"
            )
        }
    }

    private fun launchBusyTask(
        onFailureStage: (QdlError) -> Unit = {},
        block: suspend () -> Unit
    ) {
        if (activeJob?.isActive == true) return
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sessionState = QdlSessionState.BUSY,
                    activeError = null,
                    progress = 0f,
                    transferSpeedMbps = 0.0
                )
            }
            try {
                block()
            } catch (e: QdlProtocolException) {
                onFailureStage(e.qdlError)
                reportError(e.qdlError)
            } catch (e: Exception) {
                val err = QdlError.usbTransferTimeout(e.message ?: "Unexpected failure")
                onFailureStage(err)
                reportError(err)
            }
        }
    }

    private fun reportError(error: QdlError) {
        appendLog(LogLevel.ERROR, error.code, error.rawDetail.ifBlank { error.titleKey })
        _uiState.update {
            it.copy(
                sessionState = QdlSessionState.ERROR,
                activeError = error,
                transferSpeedMbps = 0.0
            )
        }
    }
}
