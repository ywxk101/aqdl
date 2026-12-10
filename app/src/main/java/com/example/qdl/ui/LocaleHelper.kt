package com.example.qdl.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.example.R

val LocalLocalizedResources = staticCompositionLocalOf<Resources> {
    error("LocalLocalizedResources not provided")
}

@Composable
fun ProvideLocalizedStrings(
    content: @Composable () -> Unit
) {
    val resources = LocalContext.current.resources
    CompositionLocalProvider(LocalLocalizedResources provides resources) {
        content()
    }
}

@Composable
fun lStr(id: Int): String = stringResource(id)

@Composable
fun lStr(id: Int, vararg args: Any): String = stringResource(id, *args)

object StringKeyResolver {
    fun resolve(resources: Resources, key: String): String {
        val resId = when (key) {
            "drv_note_qcom_9008" -> R.string.drv_note_qcom_9008
            "drv_note_qcom_900e" -> R.string.drv_note_qcom_900e
            "drv_note_fastboot" -> R.string.drv_note_fastboot
            "drv_note_xiaomi" -> R.string.drv_note_xiaomi
            "drv_note_oneplus" -> R.string.drv_note_oneplus
            "drv_note_oppo" -> R.string.drv_note_oppo
            "drv_note_samsung" -> R.string.drv_note_samsung
            "drv_note_mtk" -> R.string.drv_note_mtk
            "drv_note_unisoc" -> R.string.drv_note_unisoc
            "drv_note_generic" -> R.string.drv_note_generic

            "err_usb_perm_title" -> R.string.err_usb_perm_title
            "err_usb_perm_cause" -> R.string.err_usb_perm_cause
            "rec_usb_perm_1" -> R.string.rec_usb_perm_1
            "rec_usb_perm_2" -> R.string.rec_usb_perm_2

            "err_usb_endpoint_title" -> R.string.err_usb_endpoint_title
            "err_usb_endpoint_cause" -> R.string.err_usb_endpoint_cause
            "rec_usb_endpoint_1" -> R.string.rec_usb_endpoint_1
            "rec_usb_endpoint_2" -> R.string.rec_usb_endpoint_2
            "rec_usb_endpoint_3" -> R.string.rec_usb_endpoint_3

            "err_usb_timeout_title" -> R.string.err_usb_timeout_title
            "err_usb_timeout_cause" -> R.string.err_usb_timeout_cause
            "rec_usb_timeout_1" -> R.string.rec_usb_timeout_1
            "rec_usb_timeout_2" -> R.string.rec_usb_timeout_2
            "rec_usb_timeout_3" -> R.string.rec_usb_timeout_3

            "err_sahara_hello_title" -> R.string.err_sahara_hello_title
            "err_sahara_hello_cause" -> R.string.err_sahara_hello_cause
            "rec_sahara_1" -> R.string.rec_sahara_1
            "rec_sahara_2" -> R.string.rec_sahara_2
            "rec_sahara_3" -> R.string.rec_sahara_3

            "err_sahara_prog_title" -> R.string.err_sahara_prog_title
            "err_sahara_prog_cause" -> R.string.err_sahara_prog_cause
            "rec_sahara_prog_1" -> R.string.rec_sahara_prog_1
            "rec_sahara_prog_2" -> R.string.rec_sahara_prog_2

            "err_firehose_nak_title" -> R.string.err_firehose_nak_title
            "err_firehose_nak_cause" -> R.string.err_firehose_nak_cause
            "rec_firehose_1" -> R.string.rec_firehose_1
            "rec_firehose_2" -> R.string.rec_firehose_2
            "rec_firehose_3" -> R.string.rec_firehose_3

            "err_verify_title" -> R.string.err_verify_title
            "err_verify_cause" -> R.string.err_verify_cause
            "rec_verify_1" -> R.string.rec_verify_1
            "rec_verify_2" -> R.string.rec_verify_2

            "err_parse_title" -> R.string.err_parse_title
            "err_parse_cause" -> R.string.err_parse_cause
            "rec_parse_1" -> R.string.rec_parse_1
            "rec_parse_2" -> R.string.rec_parse_2

            "err_unlock_title" -> R.string.err_unlock_title
            "err_unlock_cause" -> R.string.err_unlock_cause
            "rec_unlock_1" -> R.string.rec_unlock_1
            "rec_unlock_2" -> R.string.rec_unlock_2
            "rec_unlock_3" -> R.string.rec_unlock_3

            "err_storage_title" -> R.string.err_storage_title
            "err_storage_cause" -> R.string.err_storage_cause
            "rec_storage_1" -> R.string.rec_storage_1
            "rec_storage_2" -> R.string.rec_storage_2
            else -> return key
        }
        return resources.getString(resId)
    }
}
