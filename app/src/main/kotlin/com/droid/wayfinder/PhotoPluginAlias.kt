// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Dynamically enables or disables the optional Wayfinder Photos plugin intent-filter alias
 * (`PhotoViewerIntentAlias`) for PNG, JPG, HEIC, HEIF, AVIF, WebP, TIFF, DNG, and Camera RAW files.
 */
object PhotoPluginAlias {
    private const val ALIAS_CLASS = "com.droid.wayfinder.PhotoViewerIntentAlias"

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
