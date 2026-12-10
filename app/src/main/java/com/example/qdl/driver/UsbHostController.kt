package com.example.qdl.driver

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.qdl.model.ConnectedUsbDevice
import com.example.qdl.model.QdlError
import com.example.qdl.model.QdlProtocolException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class UsbHostController(
    private val context: Context,
    private val onLog: (String) -> Unit
) {
    companion object {
        const val ACTION_USB_PERMISSION = "com.aistudio.qdlflasher.vktmrx.USB_PERMISSION"
    }

    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _devices = MutableStateFlow<List<ConnectedUsbDevice>>(emptyList())
    val devices: StateFlow<List<ConnectedUsbDevice>> = _devices.asStateFlow()

    private var registered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    onLog("检测到 USB OTG 设备接入")
                    refreshDevices()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    onLog("USB OTG 设备已断开")
                    refreshDevices()
                }
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    onLog("USB 访问授权结果: granted=$granted")
                    refreshDevices()
                }
            }
        }
    }

    fun startMonitoring() {
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(ACTION_USB_PERMISSION)
            }
            ContextCompat.registerReceiver(
                context,
                usbReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            registered = true
        }
        refreshDevices()
    }

    fun stopMonitoring() {
        if (registered) {
            runCatching { context.unregisterReceiver(usbReceiver) }
            registered = false
        }
    }

    fun refreshDevices() {
        val manager = usbManager ?: run {
            _devices.value = emptyList()
            return
        }
        val list = manager.deviceList.values.map { raw ->
            val profile = DeviceDriverRegistry.matchDevice(raw)
            val endpoints = DeviceDriverRegistry.selectBulkEndpoints(raw)
            val hasPerm = runCatching { manager.hasPermission(raw) }.getOrDefault(false)
            ConnectedUsbDevice(
                deviceId = raw.deviceId,
                deviceName = raw.deviceName,
                productName = raw.productName ?: profile.vendorName,
                manufacturerName = raw.manufacturerName ?: "USB Target",
                vid = raw.vendorId,
                pid = raw.productId,
                serialNumber = if (hasPerm) runCatching { raw.serialNumber }.getOrNull() else null,
                hasPermission = hasPerm,
                driverProfile = profile,
                interfaceIndex = endpoints?.interfaceIndex ?: -1,
                inEndpointAddress = endpoints?.inEndpoint?.address ?: 0,
                outEndpointAddress = endpoints?.outEndpoint?.address ?: 0,
                maxPacketSize = endpoints?.outEndpoint?.maxPacketSize ?: 512
            )
        }.sortedByDescending { it.driverProfile.supportsSahara || it.driverProfile.supportsFastboot }

        _devices.value = list
    }

    fun requestPermission(deviceId: Int) {
        val manager = usbManager ?: return
        val raw = manager.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: return
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(context, deviceId, intent, flags)
        manager.requestPermission(raw, pi)
        onLog("已请求免 Root USB Host 访问权限: ${raw.deviceName}")
    }

    fun openTransport(deviceId: Int): AndroidUsbQdlTransport {
        val manager = usbManager
            ?: throw QdlProtocolException(QdlError.usbEndpointMissing("0x0000", "0x0000"))

        val raw = manager.deviceList.values.firstOrNull { it.deviceId == deviceId }
            ?: throw QdlProtocolException(QdlError.usbEndpointMissing("N/A", "Disconnected"))

        if (!manager.hasPermission(raw)) {
            throw QdlProtocolException(QdlError.usbPermissionDenied(raw.deviceName))
        }

        val endpoints = DeviceDriverRegistry.selectBulkEndpoints(raw)
            ?: throw QdlProtocolException(
                QdlError.usbEndpointMissing(
                    "0x%04X".format(raw.vendorId),
                    "0x%04X".format(raw.productId)
                )
            )

        val connection = manager.openDevice(raw)
            ?: throw QdlProtocolException(QdlError.usbPermissionDenied(raw.deviceName))

        if (!connection.claimInterface(endpoints.usbInterface, true)) {
            connection.close()
            throw QdlProtocolException(
                QdlError.usbEndpointMissing(
                    "0x%04X".format(raw.vendorId),
                    "0x%04X".format(raw.productId)
                )
            )
        }

        return AndroidUsbQdlTransport(
            connection = connection,
            usbInterface = endpoints.usbInterface,
            inEndpoint = endpoints.inEndpoint,
            outEndpoint = endpoints.outEndpoint
        )
    }
}
