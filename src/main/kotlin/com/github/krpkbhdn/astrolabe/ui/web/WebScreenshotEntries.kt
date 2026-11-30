package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.components.MenuEntry
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotArea

/** The three screenshot choices; the hint is the plain key that does the same. */
internal fun screenshotEntries(enabled: Boolean, perform: (WebAction) -> Unit): List<MenuEntry> = listOf(
    MenuEntry("Visible part", hint = "S", enabled = enabled) { perform(WebAction.Screenshot(ShotArea.Visible)) },
    MenuEntry("Whole page", hint = "Shift+S", enabled = enabled) { perform(WebAction.Screenshot(ShotArea.WholePage)) },
    MenuEntry("Region...", hint = "R", enabled = enabled) { perform(WebAction.StartRegion) },
)
