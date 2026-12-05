// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Enables or disables the manifest activity-alias [VideoPlayerIntentAlias] that registers
 * Wayfinder Video Player as an external Android video viewer (ACTION_VIEW for video MIME types).
 */
object VideoPluginAlias {
    private const val ALIAS_CLASS = "com.droid.wayfinder.VideoPlayerIntentAlias"

    fun sync(context: Context, enabled: Boolean) {
        runCatching {
            val pm = context.applicationContext.packageManager
            val cn = ComponentName(context.packageName, ALIAS_CLASS)
            val desired = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            if (pm.getComponentEnabledSetting(cn) != desired) {
                pm.setComponentEnabledSetting(cn, desired, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
