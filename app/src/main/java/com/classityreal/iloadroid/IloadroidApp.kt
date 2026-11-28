package com.classityreal.iloadroid

import android.app.Application

/**
 * Application entry point. Root/session setup (libsu, device detection) hooks
 * in here once that layer is built — kept empty for now so this change stays
 * scoped to the UI shell.
 */
class IloadroidApp : Application()
