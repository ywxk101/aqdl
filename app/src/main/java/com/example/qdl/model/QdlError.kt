package com.example.qdl.model

import androidx.compose.runtime.Immutable

enum class ErrorCategory {
    USB_TRANSPORT,
    SAHARA_PROTOCOL,
    FIREHOSE_PROTOCOL,
    VERIFICATION,
    FIRMWARE_PARSE,
    FASTBOOT_UNLOCK,
    STORAGE_IO
}

@Immutable
data class QdlError(
    val code: String,
    val category: ErrorCategory,
    val titleKey: String,
    val causeKey: String,
    val recoveryKeys: List<String>,
    val rawDetail: String = ""
) {
    companion object {
        fun usbPermissionDenied(deviceName: String) = QdlError(
            code = "QDL-E101",
            category = ErrorCategory.USB_TRANSPORT,
            titleKey = "err_usb_perm_title",
            causeKey = "err_usb_perm_cause",
            recoveryKeys = listOf("rec_usb_perm_1", "rec_usb_perm_2"),
            rawDetail = deviceName
        )

        fun usbEndpointMissing(vidHex: String, pidHex: String) = QdlError(
            code = "QDL-E102",
            category = ErrorCategory.USB_TRANSPORT,
            titleKey = "err_usb_endpoint_title",
            causeKey = "err_usb_endpoint_cause",
            recoveryKeys = listOf("rec_usb_endpoint_1", "rec_usb_endpoint_2", "rec_usb_endpoint_3"),
            rawDetail = "$vidHex:$pidHex"
        )

        fun usbTransferTimeout(detail: String) = QdlError(
            code = "QDL-E104",
            category = ErrorCategory.USB_TRANSPORT,
            titleKey = "err_usb_timeout_title",
            causeKey = "err_usb_timeout_cause",
            recoveryKeys = listOf("rec_usb_timeout_1", "rec_usb_timeout_2", "rec_usb_timeout_3"),
            rawDetail = detail
        )

        fun saharaHelloTimeout(detail: String = "") = QdlError(
            code = "QDL-E201",
            category = ErrorCategory.SAHARA_PROTOCOL,
            titleKey = "err_sahara_hello_title",
            causeKey = "err_sahara_hello_cause",
            recoveryKeys = listOf("rec_sahara_1", "rec_sahara_2", "rec_sahara_3"),
            rawDetail = detail
        )

        fun saharaProgrammerRejected(statusCode: Int) = QdlError(
            code = "QDL-E205",
            category = ErrorCategory.SAHARA_PROTOCOL,
            titleKey = "err_sahara_prog_title",
            causeKey = "err_sahara_prog_cause",
            recoveryKeys = listOf("rec_sahara_prog_1", "rec_sahara_prog_2"),
            rawDetail = "Sahara status=0x%02X".format(statusCode)
        )

        fun firehoseNak(command: String, detail: String) = QdlError(
            code = "QDL-E302",
            category = ErrorCategory.FIREHOSE_PROTOCOL,
            titleKey = "err_firehose_nak_title",
            causeKey = "err_firehose_nak_cause",
            recoveryKeys = listOf("rec_firehose_1", "rec_firehose_2", "rec_firehose_3"),
            rawDetail = "$command -> $detail"
        )

        fun verificationMismatch(partition: String, expected: String, actual: String) = QdlError(
            code = "QDL-E401",
            category = ErrorCategory.VERIFICATION,
            titleKey = "err_verify_title",
            causeKey = "err_verify_cause",
            recoveryKeys = listOf("rec_verify_1", "rec_verify_2"),
            rawDetail = "$partition expected=${expected.take(16)}.. actual=${actual.take(16)}.."
        )

        fun firmwareParseError(detail: String) = QdlError(
            code = "QDL-E501",
            category = ErrorCategory.FIRMWARE_PARSE,
            titleKey = "err_parse_title",
            causeKey = "err_parse_cause",
            recoveryKeys = listOf("rec_parse_1", "rec_parse_2"),
            rawDetail = detail
        )

        fun fastbootUnlockFailed(detail: String) = QdlError(
            code = "QDL-E601",
            category = ErrorCategory.FASTBOOT_UNLOCK,
            titleKey = "err_unlock_title",
            causeKey = "err_unlock_cause",
            recoveryKeys = listOf("rec_unlock_1", "rec_unlock_2", "rec_unlock_3"),
            rawDetail = detail
        )

        fun storageIoError(detail: String) = QdlError(
            code = "QDL-E701",
            category = ErrorCategory.STORAGE_IO,
            titleKey = "err_storage_title",
            causeKey = "err_storage_cause",
            recoveryKeys = listOf("rec_storage_1", "rec_storage_2"),
            rawDetail = detail
        )
    }
}

class QdlProtocolException(val qdlError: QdlError, cause: Throwable? = null) :
    Exception("${qdlError.code}: ${qdlError.rawDetail}", cause)
