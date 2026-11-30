package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.github.krpkbhdn.astrolabe.ui.components.AnchoredPopup
import com.github.krpkbhdn.astrolabe.ui.components.AppButton
import com.github.krpkbhdn.astrolabe.ui.components.IconButton
import com.github.krpkbhdn.astrolabe.ui.components.MenuColumn
import com.github.krpkbhdn.astrolabe.ui.components.MenuEntry
import com.github.krpkbhdn.astrolabe.ui.components.VerticalRule
import com.github.krpkbhdn.astrolabe.ui.components.menuSize
import com.github.krpkbhdn.astrolabe.ui.icons.Icons
import com.github.krpkbhdn.astrolabe.ui.theme.Radius
import com.github.krpkbhdn.astrolabe.ui.theme.Spacing
import com.github.krpkbhdn.astrolabe.ui.theme.colors

private val paletteElevation = 6.dp
private val dividerHeight = 18.dp
private const val SURFACE_ALPHA = 0.94f

/** Mounted by the caller with `Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)`; the screenshot entries come from [screenshotEntries]. */
@Composable
fun WebToolPalette(
    activeTool: WebTool,
    onTool: (WebTool) -> Unit,
    locked: Boolean,
    onToggleLock: () -> Unit,
    screenshotEntries: List<MenuEntry>,
    screenshotBusy: Boolean,
    selectionCount: Int,
    onComment: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(Radius.md)   // a rounded rectangle like the other floating panels; the buttons inside round one step less (concentric with the padding)
    Box(
        modifier.shadow(paletteElevation, shape).background(colors.surfaceRaised.copy(alpha = SURFACE_ALPHA), shape)
            .border(1.dp, colors.borderStrong, shape),
    ) {
        Row(
            Modifier.padding(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            WebToolPaletteModel.toolGroups.forEach { group ->
                group.forEach { tool ->
                    IconButton(
                        tool.icon(), { onTool(tool) }, tooltip = WebToolPaletteModel.tooltip(tool), hint = tool.key.toString(),
                        enabled = WebToolPaletteModel.toolEnabled(tool, enabled, locked), active = tool == activeTool,
                    )
                }
                Divider()
            }
            IconButton(
                if (locked) Icons.Lock else Icons.LockOpen, onToggleLock, hint = WebToolPaletteModel.LOCK_KEY.toString(),
                tooltip = "Lock page - the page ignores the mouse, the inspector still works", active = locked,
            )
            ScreenshotButton(screenshotEntries, enabled && !screenshotBusy, active = screenshotBusy)
            if (selectionCount > 0) {
                Divider()
                AppButton("Comment ($selectionCount)", onComment, icon = Icons.Message, compact = true, shape = RoundedCornerShape(Radius.sm + 1.dp))
            }
        }
    }
}

@Composable
private fun Divider() = VerticalRule(Modifier.padding(horizontal = Spacing.xs).height(dividerHeight))

@Composable
private fun ScreenshotButton(entries: List<MenuEntry>, enabled: Boolean, active: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(Icons.Camera, { open = !open }, tooltip = "Screenshot to Review", enabled = enabled, active = active)
        if (open) AnchoredPopup({ open = false }, modifier = Modifier.menuSize()) {
            MenuColumn(entries, onDismiss = { open = false })
        }
    }
}

private fun WebTool.icon(): ImageVector = when (this) {
    WebTool.POINTER -> Icons.MousePointer
    WebTool.SELECT -> Icons.SquareDashed
    WebTool.PEN -> Icons.PenTool
    WebTool.RECT -> Icons.Square
    WebTool.ELLIPSE -> Icons.Circle
    WebTool.ARROW -> Icons.ArrowUpRight
    WebTool.RING -> Icons.Target
}
