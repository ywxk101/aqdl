package com.example.qdl.driver

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import com.example.qdl.model.DeviceMode
import com.example.qdl.model.DriverProfile

data class UsbEndpointSelection(
    val usbInterface: UsbInterface,
    val interfaceIndex: Int,
    val inEndpoint: UsbEndpoint,
    val outEndpoint: UsbEndpoint
)

object DeviceDriverRegistry {

    private const val VID_QUALCOMM = 0x05C6
    private const val VID_GOOGLE = 0x18D1
    private const val VID_XIAOMI = 0x2717
    private const val VID_ONEPLUS = 0x2A70
    private const val VID_OPPO_REALME = 0x22D9
    private const val VID_SAMSUNG = 0x04E8
    private const val VID_MEDIATEK = 0x0E8D
    private const val VID_MOTOROLA = 0x22B8
    private const val VID_SONY = 0x0FCE
    private const val VID_ASUS = 0x0B05
    private const val VID_ZTE = 0x19D2
    private const val VID_LENOVO = 0x17EF
    private const val VID_NOTHING = 0x2B0E
    private const val VID_UNISOC = 0x1782

    val supportedProfiles: List<DriverProfile> = listOf(
        DriverProfile(
            id = "qcom_edl_9008",
            vendorName = "Qualcomm HS-USB QDLoader 9008",
            protocolName = "Sahara v2 + Firehose XML",
            vid = VID_QUALCOMM,
            pid = 0x9008,
            mode = DeviceMode.EDL_9008,
            supportsSahara = true,
            supportsFirehose = true,
            supportsFastboot = false,
            driverNotesKey = "drv_note_qcom_9008"
        ),
        DriverProfile(
            id = "qcom_sahara_900e",
            vendorName = "Qualcomm HS-USB Diagnostics 900E",
            protocolName = "Sahara / Ramdump Mode",
            vid = VID_QUALCOMM,
            pid = 0x900E,
            mode = DeviceMode.SAHARA,
            supportsSahara = true,
            supportsFirehose = false,
            supportsFastboot = false,
            driverNotesKey = "drv_note_qcom_900e"
        ),
        DriverProfile(
            id = "qcom_diag_9091",
            vendorName = "Qualcomm HS-USB Diag / 9091",
            protocolName = "Sahara / Diag Bridge",
            vid = VID_QUALCOMM,
            pid = 0x9091,
            mode = DeviceMode.EDL_9008,
            supportsSahara = true,
            supportsFirehose = true,
            supportsFastboot = false,
            driverNotesKey = "drv_note_qcom_9008"
        ),
        DriverProfile(
            id = "google_fastboot",
            vendorName = "Android Bootloader Interface (Google)",
            protocolName = "Fastboot USB Bulk",
            vid = VID_GOOGLE,
            pid = 0xD00D,
            mode = DeviceMode.FASTBOOT,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = true,
            driverNotesKey = "drv_note_fastboot"
        ),
        DriverProfile(
            id = "google_fastboot_4ee0",
            vendorName = "Google Pixel / AOSP Fastboot",
            protocolName = "Fastboot USB Bulk",
            vid = VID_GOOGLE,
            pid = 0x4EE0,
            mode = DeviceMode.FASTBOOT,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = true,
            driverNotesKey = "drv_note_fastboot"
        ),
        DriverProfile(
            id = "xiaomi_fastboot",
            vendorName = "Xiaomi / Redmi / POCO USB",
            protocolName = "Fastboot / Mi EDL Bridge",
            vid = VID_XIAOMI,
            pid = 0x0000,
            mode = DeviceMode.FASTBOOT,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = true,
            driverNotesKey = "drv_note_xiaomi"
        ),
        DriverProfile(
            id = "oneplus_fastboot",
            vendorName = "OnePlus Bootloader / USB",
            protocolName = "Fastboot / MSM EDL",
            vid = VID_ONEPLUS,
            pid = 0x0000,
            mode = DeviceMode.FASTBOOT,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = true,
            driverNotesKey = "drv_note_oneplus"
        ),
        DriverProfile(
            id = "oppo_realme_usb",
            vendorName = "OPPO / Realme USB Interface",
            protocolName = "Fastboot / Qualcomm EDL",
            vid = VID_OPPO_REALME,
            pid = 0x0000,
            mode = DeviceMode.FASTBOOT,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = true,
            driverNotesKey = "drv_note_oppo"
        ),
        DriverProfile(
            id = "samsung_odin",
            vendorName = "Samsung Mobile Download Mode",
            protocolName = "Odin / Loke USB Bulk",
            vid = VID_SAMSUNG,
            pid = 0x685D,
            mode = DeviceMode.SAMSUNG_ODIN,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = false,
            driverNotesKey = "drv_note_samsung"
        ),
        DriverProfile(
            id = "mtk_brom",
            vendorName = "MediaTek Preloader / BROM",
            protocolName = "MTK BROM / DA Handshake",
            vid = VID_MEDIATEK,
            pid = 0x0003,
            mode = DeviceMode.MTK_BROM,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = false,
            driverNotesKey = "drv_note_mtk"
        ),
        DriverProfile(
            id = "unisoc_fdl",
            vendorName = "UNISOC / Spreadtrum U2S",
            protocolName = "HDLC FDL Download",
            vid = VID_UNISOC,
            pid = 0x4D00,
            mode = DeviceMode.UNISOC_FDL,
            supportsSahara = false,
            supportsFirehose = false,
            supportsFastboot = false,
            driverNotesKey = "drv_note_unisoc"
        )
    )

    fun matchDevice(device: UsbDevice): DriverProfile {
        val exact = supportedProfiles.firstOrNull {
            it.vid == device.vendorId && it.pid == device.productId
        }
        if (exact != null) return exact

        // Check interface signatures for Qualcomm QDL 9008 / Fastboot on OEM VIDs
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                intf.interfaceSubclass == 0xFF &&
                (intf.interfaceProtocol == 0xFF || intf.interfaceProtocol == 0x10 || intf.interfaceProtocol == 0x11)
            ) {
                if (device.vendorId == VID_QUALCOMM) {
                    return DriverProfile(
                        id = "qcom_edl_generic",
                        vendorName = "Qualcomm QDL (${device.productName ?: "9008"})",
                        protocolName = "Sahara v2 + Firehose XML",
                        vid = device.vendorId,
                        pid = device.productId,
                        mode = DeviceMode.EDL_9008,
                        supportsSahara = true,
                        supportsFirehose = true,
                        supportsFastboot = false,
                        driverNotesKey = "drv_note_qcom_9008"
                    )
                }
            }
            if (intf.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                intf.interfaceSubclass == 0x42 &&
                intf.interfaceProtocol == 0x03
            ) {
                return DriverProfile(
                    id = "oem_fastboot",
                    vendorName = "${vendorLabel(device.vendorId)} Fastboot",
                    protocolName = "Fastboot USB Bulk",
                    vid = device.vendorId,
                    pid = device.productId,
                    mode = DeviceMode.FASTBOOT,
                    supportsSahara = false,
                    supportsFirehose = false,
                    supportsFastboot = true,
                    driverNotesKey = "drv_note_fastboot"
                )
            }
        }

        val vendorFallback = supportedProfiles.firstOrNull { it.vid == device.vendorId && it.pid == 0x0000 }
        if (vendorFallback != null) {
            return vendorFallback.copy(pid = device.productId)
        }

        val inferredVendor = vendorLabel(device.vendorId)
        return DriverProfile(
            id = "generic_usb_${device.vendorId}_${device.productId}",
            vendorName = device.manufacturerName ?: inferredVendor,
            protocolName = "Generic Vendor Bulk",
            vid = device.vendorId,
            pid = device.productId,
            mode = if (device.vendorId == VID_QUALCOMM) DeviceMode.EDL_9008 else DeviceMode.UNKNOWN,
            supportsSahara = device.vendorId == VID_QUALCOMM,
            supportsFirehose = device.vendorId == VID_QUALCOMM,
            supportsFastboot = false,
            driverNotesKey = "drv_note_generic"
        )
    }

    fun selectBulkEndpoints(device: UsbDevice): UsbEndpointSelection? {
        var fallbackSelection: UsbEndpointSelection? = null

        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            var bulkIn: UsbEndpoint? = null
            var bulkOut: UsbEndpoint? = null

            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN && bulkIn == null) {
                        bulkIn = ep
                    } else if (ep.direction == UsbConstants.USB_DIR_OUT && bulkOut == null) {
                        bulkOut = ep
                    }
                }
            }

            if (bulkIn != null && bulkOut != null) {
                val selection = UsbEndpointSelection(intf, i, bulkIn, bulkOut)
                // Prefer Qualcomm EDL vendor-specific interface (0xFF / 0xFF) or Fastboot (0xFF / 0x42 / 0x03)
                if (intf.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                    (intf.interfaceSubclass == 0xFF || intf.interfaceSubclass == 0x42)
                ) {
                    return selection
                }
                if (fallbackSelection == null) {
                    fallbackSelection = selection
                }
            }
        }
        return fallbackSelection
    }

    private fun vendorLabel(vid: Int): String = when (vid) {
        VID_QUALCOMM -> "Qualcomm"
        VID_GOOGLE -> "Google / AOSP"
        VID_XIAOMI -> "Xiaomi"
        VID_ONEPLUS -> "OnePlus"
        VID_OPPO_REALME -> "OPPO / Realme"
        VID_SAMSUNG -> "Samsung"
        VID_MEDIATEK -> "MediaTek"
        VID_MOTOROLA -> "Motorola"
        VID_SONY -> "Sony"
        VID_ASUS -> "ASUS"
        VID_ZTE -> "ZTE"
        VID_LENOVO -> "Lenovo"
        VID_NOTHING -> "Nothing"
        VID_UNISOC -> "UNISOC"
        else -> "USB Device (0x%04X)".format(vid)
    }
}
