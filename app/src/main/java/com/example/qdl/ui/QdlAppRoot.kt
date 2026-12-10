package com.example.qdl.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.qdl.ui.screens.*

object QdlRoutes {
    const val ROUTE_FLASH = "flash"
    const val ROUTE_DEVICE = "device"
    const val ROUTE_LOGS = "logs"
    const val ROUTE_SETTINGS = "settings"
}

private data class NavDest(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val Destinations = listOf(
    NavDest(QdlRoutes.ROUTE_FLASH, R.string.nav_flash, Icons.Filled.Bolt, Icons.Outlined.Bolt, "nav_flash"),
    NavDest(QdlRoutes.ROUTE_DEVICE, R.string.nav_device, Icons.Filled.Storage, Icons.Outlined.Storage, "nav_device"),
    NavDest(QdlRoutes.ROUTE_LOGS, R.string.nav_logs, Icons.Filled.Terminal, Icons.Outlined.Terminal, "nav_logs"),
    NavDest(QdlRoutes.ROUTE_SETTINGS, R.string.nav_settings, Icons.Filled.Tune, Icons.Outlined.Tune, "nav_settings")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QdlAppRoot(
    state: QdlUiState,
    viewModel: QdlViewModel,
    modifier: Modifier = Modifier
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: QdlRoutes.ROUTE_FLASH
    var activeConsoleMode by remember { mutableStateOf<CommandConsoleMode?>(null) }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    activeConsoleMode?.let { mode ->
        CommandConsoleDialog(
            mode = mode,
            state = state,
            onDismiss = { activeConsoleMode = null },
            onExecuteCommand = { cmd, ch -> viewModel.executeCustomCommand(cmd, ch) },
            onClearOutput = { ch -> viewModel.clearCommandHistory(ch) }
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = lStr(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.scanUsbDevices() },
                            modifier = Modifier.testTag("topbar_scan_usb")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Usb,
                                contentDescription = lStr(R.string.btn_refresh_usb),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!isExpanded) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = lStr(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpanded) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Spacer(Modifier.height(12.dp))
                        Destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = lStr(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = QdlRoutes.ROUTE_FLASH,
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(max = 880.dp)
                            .fillMaxWidth()
                    ) {
                        composable(QdlRoutes.ROUTE_FLASH) {
                            FlashScreen(
                                state = state,
                                onScanUsb = { viewModel.scanUsbDevices() },
                                onRequestPermission = { viewModel.requestUsbPermission(it) },
                                onHandshakeAndGpt = { viewModel.connectHandshakeAndReadGpt() },
                                onPickFirmwareFolder = { viewModel.onFirmwareFolderSelected(it) },
                                onPickProgrammer = { viewModel.onProgrammerSelected(it) },
                                onPickRawProgramXmls = { viewModel.onRawProgramXmlsSelected(it) },
                                onToggleXmlFile = { viewModel.toggleXmlFile(it) },
                                onSelectAllXmlFiles = { viewModel.setAllXmlFilesSelected(it) },
                                onBindImageToItem = { id, uri -> viewModel.onBindImageToFlashItem(id, uri) },
                                onToggleFlashItem = { viewModel.toggleFlashItem(it) },
                                onSelectAllFlashItems = { viewModel.setAllFlashItemsSelected(it) },
                                onSelectBoundOnlyFlashItems = { viewModel.selectOnlyBoundFlashItems() },
                                onLoadSampleManifest = { viewModel.loadSampleDryRunManifest() },
                                onToggleDryRun = { viewModel.setDryRunMode(it) },
                                onSelectStorage = { viewModel.setPreferredStorage(it) },
                                onOpenQdlCommandConsole = { activeConsoleMode = CommandConsoleMode.QDL },
                                onOneClickFlash = { viewModel.runOneClickAutoFlash() },
                                onFlashSelected = { viewModel.flashSelectedItems() },
                                onDismissError = { viewModel.dismissError() },
                                onNavigateLogs = { navigateTo(QdlRoutes.ROUTE_LOGS) }
                            )
                        }
                        composable(QdlRoutes.ROUTE_DEVICE) {
                            DevicePartitionsScreen(
                                state = state,
                                onSetBackupFolder = { viewModel.setBackupFolder(it) },
                                onBackupPartition = { viewModel.backupSinglePartition(it) },
                                onFlashPartitionEdl = { part, uri -> viewModel.flashSinglePartitionEdl(part, uri) },
                                onErasePartitionEdl = { viewModel.eraseSinglePartitionEdl(it) },
                                onBackupCritical = { viewModel.backupCriticalPartitions() },
                                onFastbootAction = { viewModel.runFastbootAction(it) },
                                onFlashPartitionFastboot = { name, uri -> viewModel.flashPartitionFastboot(name, uri) },
                                onErasePartitionFastboot = { viewModel.erasePartitionFastboot(it) },
                                onSwitchSlotAndReboot = { viewModel.switchSlotAndReboot(it) },
                                onHandshakeAndGpt = { viewModel.connectHandshakeAndReadGpt() },
                                onOpenFastbootCommandConsole = { activeConsoleMode = CommandConsoleMode.FASTBOOT }
                            )
                        }
                        composable(QdlRoutes.ROUTE_LOGS) {
                            LogsScreen(
                                state = state,
                                onClearLogs = { viewModel.clearLogs() },
                                onBuildExportText = { viewModel.buildExportLogsText() }
                            )
                        }
                        composable(QdlRoutes.ROUTE_SETTINGS) {
                            SettingsScreen(
                                state = state,
                                onToggleDryRun = { viewModel.setDryRunMode(it) },
                                onToggleAutoVerify = { viewModel.setAutoVerify(it) },
                                onToggleAutoBackup = { viewModel.setAutoBackup(it) },
                                onToggleProbeIds = { viewModel.setProbeSaharaIds(it) },
                                onSelectStorage = { viewModel.setPreferredStorage(it) },
                                onSelectPayloadKb = { viewModel.setMaxPayloadKb(it) },
                                onToggleDarkTheme = { viewModel.setDarkTheme(it) }
                            )
                        }
                    }
                }
            }
        }
    }
}
