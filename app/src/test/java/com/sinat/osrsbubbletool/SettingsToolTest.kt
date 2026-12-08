package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// The line under Settings → Tool text size while running tools hold a new size back
class SettingsToolTest {

    @Test fun nothing_running_says_nothing() {
        assertEquals("", SettingsTool.textSizeWaitNote(emptyList()))
    }

    @Test fun one_running_tool_is_named() {
        assertEquals("Better GE is running: the new size shows once it's stopped.",
            SettingsTool.textSizeWaitNote(listOf("Better GE")))
    }

    @Test fun several_running_tools_are_listed() {
        assertEquals("Better GE and Idle Notifier are running: the new size shows once they've stopped.",
            SettingsTool.textSizeWaitNote(listOf("Better GE", "Idle Notifier")))
        assertEquals("Better GE, Idle Notifier and Mastering Mixology are running: the new size shows once they've stopped.",
            SettingsTool.textSizeWaitNote(listOf("Better GE", "Idle Notifier", "Mastering Mixology")))
    }
}
