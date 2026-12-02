// Copyright 2026 The Wayfinder Authors
// SPDX-License-Identifier: Apache-2.0

package com.droid.wayfinder.data

import android.view.KeyEvent as AndroidKeyEvent

/**
 * A single customizable keyboard shortcut combination.
 * Stored as `keyCode:ctrl:shift:alt:meta` in [Settings.customShortcuts].
 */
data class KeyCombo(
    val keyCode: Int,
    val ctrl: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
    val meta: Boolean = false,
) {
    fun format(): String {
        val parts = ArrayList<String>(5)
        if (meta) parts += "Cmd"
        if (ctrl) parts += "Ctrl"
        if (alt) parts += "Alt"
        if (shift) parts += "Shift"
        parts += keyLabel(keyCode)
        return parts.joinToString(" + ")
    }

    fun serialize(): String = "$keyCode:${if (ctrl) 1 else 0}:${if (shift) 1 else 0}:${if (alt) 1 else 0}:${if (meta) 1 else 0}"

    fun matches(native: AndroidKeyEvent): Boolean {
        if (native.keyCode != keyCode) return false
        return native.isCtrlPressed == ctrl &&
            native.isShiftPressed == shift &&
            native.isAltPressed == alt &&
            native.isMetaPressed == meta
    }

    companion object {
        fun parse(raw: String): KeyCombo? {
            val f = raw.split(':')
            if (f.size < 5) return null
            val code = f[0].toIntOrNull() ?: return null
            if (code <= 0) return null
            return KeyCombo(
                keyCode = code,
                ctrl = f[1] == "1",
                shift = f[2] == "1",
                alt = f[3] == "1",
                meta = f[4] == "1",
            )
        }

        fun isModifierOnly(keyCode: Int): Boolean = keyCode in setOf(
            AndroidKeyEvent.KEYCODE_CTRL_LEFT,
            AndroidKeyEvent.KEYCODE_CTRL_RIGHT,
            AndroidKeyEvent.KEYCODE_SHIFT_LEFT,
            AndroidKeyEvent.KEYCODE_SHIFT_RIGHT,
            AndroidKeyEvent.KEYCODE_ALT_LEFT,
            AndroidKeyEvent.KEYCODE_ALT_RIGHT,
            AndroidKeyEvent.KEYCODE_META_LEFT,
            AndroidKeyEvent.KEYCODE_META_RIGHT,
            AndroidKeyEvent.KEYCODE_CAPS_LOCK,
            AndroidKeyEvent.KEYCODE_NUM_LOCK,
            AndroidKeyEvent.KEYCODE_FUNCTION,
        )

        fun keyLabel(keyCode: Int): String = when (keyCode) {
            AndroidKeyEvent.KEYCODE_GRAVE -> "`"
            AndroidKeyEvent.KEYCODE_COMMA -> ","
            AndroidKeyEvent.KEYCODE_PERIOD -> "."
            AndroidKeyEvent.KEYCODE_SLASH -> "/"
            AndroidKeyEvent.KEYCODE_BACKSLASH -> "\\"
            AndroidKeyEvent.KEYCODE_SPACE -> "Space"
            AndroidKeyEvent.KEYCODE_ENTER -> "Enter"
            AndroidKeyEvent.KEYCODE_TAB -> "Tab"
            AndroidKeyEvent.KEYCODE_DEL -> "Backspace"
            AndroidKeyEvent.KEYCODE_FORWARD_DEL -> "Del"
            AndroidKeyEvent.KEYCODE_EQUALS -> "="
            AndroidKeyEvent.KEYCODE_MINUS -> "-"
            AndroidKeyEvent.KEYCODE_LEFT_BRACKET -> "["
            AndroidKeyEvent.KEYCODE_RIGHT_BRACKET -> "]"
            AndroidKeyEvent.KEYCODE_SEMICOLON -> ";"
            AndroidKeyEvent.KEYCODE_APOSTROPHE -> "'"
            in AndroidKeyEvent.KEYCODE_A..AndroidKeyEvent.KEYCODE_Z ->
                ('A' + (keyCode - AndroidKeyEvent.KEYCODE_A)).toString()
            in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9 ->
                ('0' + (keyCode - AndroidKeyEvent.KEYCODE_0)).toString()
            in AndroidKeyEvent.KEYCODE_F1..AndroidKeyEvent.KEYCODE_F12 ->
                "F${keyCode - AndroidKeyEvent.KEYCODE_F1 + 1}"
            else -> runCatching { AndroidKeyEvent.keyCodeToString(keyCode) }.getOrNull()
                ?.removePrefix("KEYCODE_")
                ?: "Key$keyCode"
        }
    }
}

enum class ShortcutAction(
    val label: String,
    val category: String,
    val defaultCombo: KeyCombo?,
) {
    ToggleTerminal("Toggle Terminal Drawer", "Power Tools", KeyCombo(AndroidKeyEvent.KEYCODE_GRAVE, ctrl = true)),
    EditFile("Edit in Text Editor", "Power Tools", KeyCombo(AndroidKeyEvent.KEYCODE_E, ctrl = true)),
    StorageAnalyzer("Storage Analyzer", "Power Tools", KeyCombo(AndroidKeyEvent.KEYCODE_U, ctrl = true, shift = true)),
    FreeformQuickLook("Preview in Freeform Window", "Power Tools", KeyCombo(AndroidKeyEvent.KEYCODE_SPACE, alt = true)),
    CommandPalette("Command Palette", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_K, ctrl = true)),
    ConnectServer("Connect to Server (SMB / SFTP)", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_K, ctrl = true, shift = true)),
    OpenSettings("Open Settings", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_COMMA, ctrl = true)),
    NewTab("New Tab", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_T, ctrl = true)),
    CloseTab("Close Tab", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_W, ctrl = true)),
    ReopenClosedTab("Reopen Closed Tab", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_T, ctrl = true, shift = true)),
    NewWindow("New Window", "Navigation & Windows", KeyCombo(AndroidKeyEvent.KEYCODE_N, ctrl = true)),
    QuickLook("Quick Look Preview", "View & Layout", KeyCombo(AndroidKeyEvent.KEYCODE_SPACE)),
    ToggleDualPane("Dual-Pane Commander", "View & Layout", KeyCombo(AndroidKeyEvent.KEYCODE_F3)),
    ToggleSidebar("Toggle Sidebar", "View & Layout", KeyCombo(AndroidKeyEvent.KEYCODE_BACKSLASH, ctrl = true)),
    TogglePreviewPane("Toggle Details Pane", "View & Layout", KeyCombo(AndroidKeyEvent.KEYCODE_P, alt = true)),
    ToggleHidden("Show / Hide Hidden Files", "View & Layout", KeyCombo(AndroidKeyEvent.KEYCODE_H, ctrl = true)),
    Search("Search Folder", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_F, ctrl = true)),
    AddressBar("Focus Address Bar", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_L, ctrl = true)),
    Refresh("Refresh", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_R, ctrl = true)),
    NewFolder("New Folder", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_N, ctrl = true, shift = true)),
    NewFile("New Text File", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_M, ctrl = true, shift = true)),
    BatchRename("Batch Rename", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_R, ctrl = true, shift = true)),
    Duplicate("Duplicate Selection", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_D, ctrl = true)),
    CopyPath("Copy Path", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_C, ctrl = true, shift = true)),
    Properties("Properties", "Files & Editing", KeyCombo(AndroidKeyEvent.KEYCODE_I, ctrl = true)),
}

/**
 * Pure map of user-customized shortcut overrides.
 * Missing keys fall back to [ShortcutAction.defaultCombo]; explicit `null` means "Not set" (disabled).
 */
data class ShortcutBindings(
    val overrides: Map<ShortcutAction, KeyCombo?> = emptyMap(),
) {
    fun comboOf(action: ShortcutAction): KeyCombo? =
        if (action in overrides) overrides[action] else action.defaultCombo

    fun hasCustomOverrides(): Boolean = overrides.isNotEmpty()

    fun withBinding(action: ShortcutAction, combo: KeyCombo?): ShortcutBindings {
        val next = overrides.toMutableMap()
        if (combo == action.defaultCombo) next.remove(action) else next[action] = combo
        return ShortcutBindings(next)
    }

    fun matchCustomOverride(native: AndroidKeyEvent): ShortcutAction? {
        for ((action, combo) in overrides) {
            if (combo != null && combo.matches(native)) return action
        }
        return null
    }

    fun isExplicitlyDisabled(action: ShortcutAction): Boolean =
        action in overrides && overrides[action] == null

    fun serialize(): String = overrides.entries.joinToString("\n") { (a, c) ->
        "${a.name}=${c?.serialize() ?: "NONE"}"
    }

    companion object {
        fun parse(raw: String?): ShortcutBindings {
            if (raw.isNullOrBlank()) return ShortcutBindings()
            val map = LinkedHashMap<ShortcutAction, KeyCombo?>()
            for (line in raw.lineSequence()) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val action = runCatching { ShortcutAction.valueOf(line.substring(0, eq).trim()) }.getOrNull() ?: continue
                val valStr = line.substring(eq + 1).trim()
                if (valStr == "NONE") {
                    map[action] = null
                } else {
                    KeyCombo.parse(valStr)?.let { map[action] = it }
                }
            }
            return ShortcutBindings(map)
        }
    }
}
