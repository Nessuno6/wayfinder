// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Dynamically enables or disables the optional Wayfinder Notepad plugin intent-filter alias
 * (`NotepadIntentAlias`) so external apps can open `.txt` / `.md` / `.json` files in Wayfinder Notepad
 * only when the user enables the plugin in Settings → Power tools.
 */
object NotepadPluginAlias {
    private const val ALIAS_CLASS = "com.droid.wayfinder.NotepadIntentAlias"

    fun sync(context: Context, enabled: Boolean) {
        val pm = context.packageManager
        val cn = ComponentName(context.packageName, ALIAS_CLASS)
        val desired = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            if (pm.getComponentEnabledSetting(cn) != desired) {
                pm.setComponentEnabledSetting(cn, desired, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
