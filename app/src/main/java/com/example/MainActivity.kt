package com.example

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.qdl.ui.ProvideLocalizedStrings
import com.example.qdl.ui.QdlAppRoot
import com.example.qdl.ui.QdlViewModel
import com.example.ui.theme.QdlFlasherTheme

class MainActivity : ComponentActivity() {

    private val viewModel: QdlViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleUsbIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            ProvideLocalizedStrings {
                QdlFlasherTheme(darkTheme = state.settings.darkTheme) {
                    QdlAppRoot(state = state, viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleUsbIntent(intent)
    }

    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            viewModel.scanUsbDevices()
        }
    }
}
