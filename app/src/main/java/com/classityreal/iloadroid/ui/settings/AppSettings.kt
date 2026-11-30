package com.classityreal.iloadroid.ui.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

enum class UsbMethod {
    ROOT,
    OTG,
}

enum class AppStyle {
    PICSART_UI,
    ILOADER,
}

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var usbMethod: UsbMethod
        get() = runCatching {
            UsbMethod.valueOf(prefs.getString(KEY_USB_METHOD, UsbMethod.ROOT.name)!!)
        }.getOrDefault(UsbMethod.ROOT)
        set(value) {
            prefs.edit().putString(KEY_USB_METHOD, value.name).apply()
        }

    var appStyle: AppStyle
        get() = runCatching {
            AppStyle.valueOf(prefs.getString(KEY_APP_STYLE, AppStyle.PICSART_UI.name)!!)
        }.getOrDefault(AppStyle.PICSART_UI)
        set(value) {
            prefs.edit().putString(KEY_APP_STYLE, value.name).apply()
        }

    companion object {
        private const val PREFS_NAME = "iloadroid_settings"
        private const val KEY_USB_METHOD = "usb_method"
        private const val KEY_APP_STYLE = "app_style"
    }
}

@Composable
fun rememberAppSettings(): AppSettings {
    val context = LocalContext.current
    return remember { AppSettings(context.applicationContext) }
}
