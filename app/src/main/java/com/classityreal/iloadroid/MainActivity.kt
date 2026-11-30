package com.classityreal.iloadroid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.classityreal.iloadroid.ui.HomeScreen
import com.classityreal.iloadroid.ui.settings.AppSettings
import com.classityreal.iloadroid.ui.theme.IloadroidTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings = remember { AppSettings(applicationContext) }
            var appStyle by remember { mutableStateOf(settings.appStyle) }
            var usbMethod by remember { mutableStateOf(settings.usbMethod) }

            IloadroidTheme(appStyle = appStyle) {
                HomeScreen(
                    appStyle = appStyle,
                    onAppStyleChange = {
                        settings.appStyle = it
                        appStyle = it
                    },
                    usbMethod = usbMethod,
                    onUsbMethodChange = {
                        settings.usbMethod = it
                        usbMethod = it
                    },
                )
            }
        }
    }
}
