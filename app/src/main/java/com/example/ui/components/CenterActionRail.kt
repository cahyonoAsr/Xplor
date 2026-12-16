package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PaneSide
import com.example.data.ToolbarActionId
import com.example.ui.i18n.XplorStrings

@Composable
fun CenterActionRail(
    activePane: PaneSide,
    oppositeFolderName: String,
    enabledActions: List<ToolbarActionId>,
    buttonColumns: Int,
    hasActionTargets: Boolean,
    showHiddenActive: Boolean,
    clipboardCount: Int,
    strings: XplorStrings,
    onDirectionHeaderClick: () -> Unit,
    onActionClick: (ToolbarActionId) -> Unit,
    isFlushEdgeMode: Boolean = false,
    slideProgressProvider: () -> Float = { if (activePane == PaneSide.LEFT) 0f else 1f },
    modifier: Modifier = Modifier
) {
    val cols = buttonColumns.coerceIn(1, 2)
    val railWidth = if (cols == 2) 98.dp else 54.dp
    val rows = enabledActions.chunked(cols)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxHeight()
            .width(railWidth)
            .testTag("center_action_rail")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxHeight()
        ) {
            if (isFlushEdgeMode && cols == 1) {
                FlushPaneSwitchHeader(
                    activePane = activePane,
                    oppositeFolderName = oppositeFolderName,
                    swapDescription = strings.swapPanes,
                    slideProgressProvider = slideProgressProvider,
                    onClick = onDirectionHeaderClick
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .clickable(onClick = onDirectionHeaderClick)
                        .padding(vertical = 5.dp, horizontal = 3.dp)
                        .testTag("pane_direction_indicator")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = strings.swapPanes,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier
                                    .size(15.dp)
                                    .graphicsLayer {
                                        rotationZ = 180f * slideProgressProvider().coerceIn(0f, 1f)
                                    }
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = oppositeFolderName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 8.5.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 9.5.sp
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(vertical = 2.dp, horizontal = 2.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                items(rows, key = { row -> row.joinToString("_") { it.name } }) { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        rowItems.forEach { actionId ->
                            RailActionTile(
                                actionId = actionId,
                                hasActionTargets = hasActionTargets,
                                showHiddenActive = showHiddenActive,
                                clipboardCount = clipboardCount,
                                strings = strings,
                                compact = cols == 2,
                                onClick = { onActionClick(actionId) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size < cols) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FlushPaneSwitchHeader(
    activePane: PaneSide,
    oppositeFolderName: String,
    swapDescription: String,
    slideProgressProvider: () -> Float,
    onClick: () -> Unit
) {
    val arrowStrip: @Composable () -> Unit = {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(24.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = swapDescription,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(17.dp)
                    .graphicsLayer {
                        rotationZ = 180f * slideProgressProvider().coerceIn(0f, 1f)
                    }
            )
        }
    }

    val verticalOppositeTab: @Composable (Modifier) -> Unit = { tabMod ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = tabMod
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
                .padding(vertical = 4.dp, horizontal = 2.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Smartphone,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(13.dp)
            )
            Spacer(Modifier.height(3.dp))
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Text(
                    text = oppositeFolderName,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .verticalRotateLayout(clockwise = activePane == PaneSide.LEFT)
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .clickable(onClick = onClick)
            .testTag("pane_direction_indicator")
    ) {
        if (activePane == PaneSide.LEFT) {
            arrowStrip()
            verticalOppositeTab(Modifier.weight(1f))
        } else {
            verticalOppositeTab(Modifier.weight(1f))
            arrowStrip()
        }
    }
}

private fun Modifier.verticalRotateLayout(clockwise: Boolean): Modifier = this
    .layout { measurable, constraints ->
        val swappedConstraints = constraints.copy(
            minWidth = constraints.minHeight,
            maxWidth = constraints.maxHeight,
            minHeight = constraints.minWidth,
            maxHeight = constraints.maxWidth
        )
        val placeable = measurable.measure(swappedConstraints)
        layout(placeable.height, placeable.width) {
            placeable.place(
                x = -(placeable.width / 2 - placeable.height / 2),
                y = -(placeable.height / 2 - placeable.width / 2)
            )
        }
    }
    .rotate(if (clockwise) 90f else -90f)

@Composable
private fun RailActionTile(
    actionId: ToolbarActionId,
    hasActionTargets: Boolean,
    showHiddenActive: Boolean,
    clipboardCount: Int,
    strings: XplorStrings,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (icon, label, accentColor) = toolbarActionMeta(
        id = actionId,
        strings = strings,
        showHiddenActive = showHiddenActive
    )
    val requiresTarget = actionId in setOf(
        ToolbarActionId.COPY,
        ToolbarActionId.MOVE,
        ToolbarActionId.MAKE_ZIP,
        ToolbarActionId.DELETE
    )
    val dimmed = requiresTarget && !hasActionTargets
    val isHighlighted = (actionId == ToolbarActionId.TOGGLE_HIDDEN && showHiddenActive) ||
        (actionId == ToolbarActionId.CLIPBOARD && clipboardCount > 0)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (isHighlighted) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                } else {
                    Color.Transparent
                }
            )
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 1.dp)
            .alpha(if (dimmed) 0.42f else 1f)
            .testTag("rail_action_${actionId.name.lowercase()}")
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isHighlighted) MaterialTheme.colorScheme.primary else accentColor,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
            )
            if (actionId == ToolbarActionId.CLIPBOARD && clipboardCount > 0) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(13.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = clipboardCount.coerceAtMost(9).toString(),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiary
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(1.5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = if (compact) 7.5.sp else 8.5.sp,
            lineHeight = if (compact) 8.5.sp else 9.5.sp,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
