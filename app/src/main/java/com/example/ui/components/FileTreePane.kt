package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowRight
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.DocumentReadingState
import com.example.data.FileCategory
import com.example.data.FileFormatters
import com.example.data.PaneSide
import com.example.data.ReadingProgressRepository
import com.example.data.RootSectionType
import com.example.data.TreeNode
import com.example.data.XplorSettings
import com.example.ui.PaneState
import com.example.ui.i18n.XplorStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.io.File

private const val MAX_VISUAL_TREE_DEPTH = 7

@Immutable
private data class TreeBranchGeometry(
    val effectiveDepth: Int,
    val isLastSibling: Boolean,
    val ancestorContinuationMask: Int,
    val hasVisibleChildren: Boolean,
    val highlightedLevel: Int = 0,
    val highlightDownStem: Boolean = false
)

private fun computeTreeBranchGeometries(
    nodes: List<TreeNode>,
    focusedPath: String
): List<TreeBranchGeometry> {
    if (nodes.isEmpty()) return emptyList()
    val n = nodes.size
    var maxRawDepth = 0
    for (i in 0 until n) {
        if (nodes[i].depth > maxRawDepth) maxRawDepth = nodes[i].depth
    }

    val isLastArr = BooleanArray(n)
    val maskArr = IntArray(n)
    val hasChildrenArr = BooleanArray(n)
    val hasContinuation = BooleanArray(maxRawDepth + 2)

    for (i in n - 1 downTo 0) {
        val rawDepth = nodes[i].depth.coerceAtLeast(0)
        val effDepth = rawDepth.coerceIn(0, MAX_VISUAL_TREE_DEPTH)
        isLastArr[i] = !hasContinuation[rawDepth]
        hasChildrenArr[i] = i < n - 1 && nodes[i + 1].depth > rawDepth

        var mask = 0
        for (level in 1 until effDepth) {
            if (level <= maxRawDepth && hasContinuation[level]) {
                mask = mask or (1 shl (level - 1))
            }
        }
        maskArr[i] = mask

        for (k in (rawDepth + 1)..maxRawDepth) {
            hasContinuation[k] = false
        }
        hasContinuation[rawDepth] = true
    }

    // Highlight the active branch rooted at the focused folder (if expanded with children)
    // or at its immediate parent folder (so sibling items under the active folder stand out).
    val highlightLevelArr = IntArray(n)
    val highlightDownArr = BooleanArray(n)
    val focusedIdx = if (focusedPath.isNotBlank()) {
        nodes.indexOfFirst { it.path == focusedPath || it.id == focusedPath }
    } else -1

    if (focusedIdx >= 0) {
        val focusedNode = nodes[focusedIdx]
        val branchOwnerIdx = if (hasChildrenArr[focusedIdx]) {
            focusedIdx
        } else {
            var owner = -1
            for (j in focusedIdx - 1 downTo 0) {
                if (nodes[j].depth < focusedNode.depth) {
                    owner = j
                    break
                }
            }
            owner
        }
        if (branchOwnerIdx >= 0) {
            val ownerDepth = nodes[branchOwnerIdx].depth.coerceAtLeast(0)
            val targetHighlightLevel = (ownerDepth + 1).coerceIn(1, MAX_VISUAL_TREE_DEPTH)
            highlightDownArr[branchOwnerIdx] = hasChildrenArr[branchOwnerIdx]
            for (j in (branchOwnerIdx + 1) until n) {
                val d = nodes[j].depth
                if (d <= ownerDepth) break
                highlightLevelArr[j] = targetHighlightLevel
            }
        }
    }

    return List(n) { i ->
        TreeBranchGeometry(
            effectiveDepth = nodes[i].depth.coerceIn(0, MAX_VISUAL_TREE_DEPTH),
            isLastSibling = isLastArr[i],
            ancestorContinuationMask = maskArr[i],
            hasVisibleChildren = hasChildrenArr[i],
            highlightedLevel = highlightLevelArr[i],
            highlightDownStem = highlightDownArr[i]
        )
    }
}

private fun computeFocusedBreadcrumbs(
    nodes: List<TreeNode>,
    focusedPath: String
): List<Pair<Int, TreeNode>> {
    if (nodes.isEmpty() || focusedPath.isBlank()) return emptyList()
    val focusedIdx = nodes.indexOfFirst { it.path == focusedPath || it.id == focusedPath }
    if (focusedIdx < 0) return emptyList()
    val chain = ArrayList<Pair<Int, TreeNode>>(6)
    var currentDepth = nodes[focusedIdx].depth
    chain.add(focusedIdx to nodes[focusedIdx])
    for (i in focusedIdx - 1 downTo 0) {
        val candidate = nodes[i]
        if (candidate.depth < currentDepth) {
            chain.add(i to candidate)
            currentDepth = candidate.depth
            if (currentDepth <= 0) break
        }
    }
    chain.reverse()
    return chain
}

private class AdaptiveVelocityFlingBehavior(
    private val delegate: FlingBehavior,
    private val velocityMultiplier: Float
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val boosted = (initialVelocity * velocityMultiplier).coerceIn(-22000f, 22000f)
        return with(delegate) { performFling(boosted) }
    }
}

@Composable
fun FileTreePane(
    side: PaneSide,
    paneState: PaneState,
    isActive: Boolean,
    settings: XplorSettings,
    strings: XplorStrings,
    listState: LazyListState = rememberLazyListState(),
    onScrollPositionChanged: (Int, Int) -> Unit = { _, _ -> },
    onPendingScrollConsumed: () -> Unit = {},
    onActivatePane: () -> Unit,
    onNodeClick: (TreeNode) -> Unit,
    onNodeLongPress: (TreeNode) -> Unit,
    onToggleSelect: (TreeNode) -> Unit,
    onSelectAllInFocusedDir: () -> Unit = {},
    onToggleFilter: () -> Unit,
    onFilterChange: (String) -> Unit,
    onMountSafFolder: () -> Unit,
    onOpenShowToggles: () -> Unit,
    hasAllFilesAccess: Boolean = true,
    onRequestAllFilesAccess: () -> Unit = {},
    referencePaneWidthDp: Float? = null,
    keepFullBrightness: Boolean = false,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { scrolling -> !scrolling }
            .collect {
                onScrollPositionChanged(
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset
                )
            }
    }

    LaunchedEffect(paneState.pendingScrollToPath, paneState.nodes) {
        val targetPath = paneState.pendingScrollToPath ?: return@LaunchedEffect
        val idx = paneState.nodes.indexOfFirst { it.path == targetPath }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
            onScrollPositionChanged(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset
            )
            onPendingScrollConsumed()
        }
    }

    val context = LocalContext.current
    LaunchedEffect(context) {
        ReadingProgressRepository.ensureInitialized(context)
    }
    val readingProgressMap by ReadingProgressRepository.progressFlow.collectAsStateWithLifecycle()

    val animDurationMs = if (settings.enableListAnimations) 160 else 0

    val containerColor by animateColorAsState(
        targetValue = if (isActive || keepFullBrightness) {
            MaterialTheme.colorScheme.surface
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = tween(durationMillis = animDurationMs),
        label = "pane_container_color"
    )

    val headerColor by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(durationMillis = animDurationMs),
        label = "pane_header_color"
    )

    val scope = rememberCoroutineScope()
    val focusedDisplayName = remember(paneState.focusedPath, paneState.nodes, side, strings) {
        paneState.nodes.firstOrNull { it.path == paneState.focusedPath }?.name
            ?: File(paneState.focusedPath).name.ifBlank {
                if (side == PaneSide.LEFT) strings.leftPaneLabel else strings.rightPaneLabel
            }
    }
    val breadcrumbChain = remember(paneState.nodes, paneState.focusedPath) {
        computeFocusedBreadcrumbs(paneState.nodes, paneState.focusedPath)
    }
    val treeGeometries = remember(paneState.nodes, paneState.focusedPath, isActive) {
        computeTreeBranchGeometries(
            nodes = paneState.nodes,
            focusedPath = if (isActive) paneState.focusedPath else ""
        )
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(containerColor)
            .clickable(onClick = onActivatePane)
            .testTag(if (side == PaneSide.LEFT) "left_file_pane" else "right_file_pane")
    ) {
        if (!settings.hidePathBar) {
            Surface(
                color = headerColor,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onActivatePane)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = if (isActive) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = focusedDisplayName,
                                fontSize = 11.5.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (paneState.selectedPaths.isNotEmpty()) {
                        Spacer(Modifier.width(3.dp))
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.tertiary
                        ) {
                            Text(
                                text = paneState.selectedPaths.size.toString(),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onSelectAllInFocusedDir,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag(if (side == PaneSide.LEFT) "left_select_all_btn" else "right_select_all_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SelectAll,
                            contentDescription = strings.selectAll,
                            tint = if (paneState.selectedPaths.isNotEmpty()) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    IconButton(
                        onClick = onToggleFilter,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag(if (side == PaneSide.LEFT) "left_filter_btn" else "right_filter_btn")
                    ) {
                        Icon(
                            imageVector = if (paneState.isFilterVisible) Icons.Filled.Close else Icons.Filled.FilterList,
                            contentDescription = strings.find,
                            tint = if (paneState.filterQuery.isNotBlank()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (breadcrumbChain.size > 1) {
                val crumbScrollState = rememberScrollState()
                LaunchedEffect(breadcrumbChain) {
                    crumbScrollState.scrollTo(crumbScrollState.maxValue)
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(crumbScrollState)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        breadcrumbChain.forEachIndexed { idx, (nodeIndex, crumbNode) ->
                            val isLast = idx == breadcrumbChain.lastIndex
                            Text(
                                text = crumbNode.name,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isLast) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable {
                                        onActivatePane()
                                        scope.launch {
                                            listState.animateScrollToItem(nodeIndex.coerceIn(0, (paneState.nodes.size - 1).coerceAtLeast(0)))
                                        }
                                    }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                            if (!isLast) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.outline,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        AnimatedVisibility(
            visible = paneState.isFilterVisible,
            enter = expandVertically(tween(160)) + fadeIn(tween(140)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(110))
        ) {
            OutlinedTextField(
                value = paneState.filterQuery,
                onValueChange = onFilterChange,
                placeholder = { Text(strings.searchPlaceholder, maxLines = 1) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 3.dp)
                    .testTag(if (side == PaneSide.LEFT) "left_filter_input" else "right_filter_input")
            )
        }

        val paneAlpha by animateFloatAsState(
            targetValue = if (isActive || keepFullBrightness) 1f else 0.80f,
            animationSpec = tween(durationMillis = animDurationMs),
            label = "pane_alpha"
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .alpha(paneAlpha)
        ) {
            val paneWidthDp = referencePaneWidthDp ?: maxWidth.value
            val densityScale = (settings.itemHeightPercent / 100f).coerceIn(0.85f, 1.30f)
            val fontScale = (settings.fontScalePercent / 100f).coerceIn(0.80f, 1.40f)
            val adaptiveFolderSp = remember(paneWidthDp, fontScale) {
                val base = when {
                    paneWidthDp < 185f -> 12.2f
                    paneWidthDp < 240f -> 13.0f
                    paneWidthDp < 320f -> 13.8f
                    else -> 14.5f
                }
                (base * fontScale).coerceIn(10.5f, 20f)
            }
            val adaptiveRootSp = remember(adaptiveFolderSp) {
                (adaptiveFolderSp + 0.6f).coerceIn(11f, 21f)
            }
            val adaptiveMetaSp = remember(adaptiveFolderSp) {
                (adaptiveFolderSp - 2.6f).coerceIn(9f, 14.5f)
            }

            val indentStepDp = when {
                paneWidthDp < 200f -> 12.dp
                paneWidthDp < 260f -> 14.dp
                else -> 16.dp
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(0.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                itemsIndexed(
                    items = paneState.nodes,
                    key = { _, node -> "${side.name}_${node.id}" },
                    contentType = { _, node ->
                        when {
                            node.isRestrictedEmpty && !node.isRootSection -> 0
                            node.isRootSection -> 1
                            node.isDirectory || node.isArchiveRoot -> 2
                            else -> 3
                        }
                    }
                ) { index, node ->
                    val geometry = treeGeometries.getOrNull(index) ?: TreeBranchGeometry(
                        effectiveDepth = node.depth.coerceIn(0, MAX_VISUAL_TREE_DEPTH),
                        isLastSibling = true,
                        ancestorContinuationMask = 0,
                        hasVisibleChildren = false
                    )
                    val itemModifier = if (settings.enableListAnimations) {
                        Modifier.animateItem(
                            fadeInSpec = tween(durationMillis = animDurationMs),
                            fadeOutSpec = tween(durationMillis = 120)
                        )
                    } else {
                        Modifier
                    }

                    if (node.isRestrictedEmpty && !node.isRootSection) {
                        RestrictedFolderHintCard(
                            strings = strings,
                            depth = node.depth,
                            indentStepDp = indentStepDp,
                            geometry = geometry,
                            hasAllFilesAccess = hasAllFilesAccess,
                            onRequestAllFilesAccess = onRequestAllFilesAccess,
                            onMountSafFolder = onMountSafFolder,
                            modifier = itemModifier
                        )
                    } else if (node.isRootSection) {
                        RootVolumeRow(
                            node = node,
                            geometry = geometry,
                            indentStepDp = indentStepDp,
                            isFocused = isActive && paneState.focusedPath == node.path,
                            showFolderDetails = settings.showFolderDetails,
                            strings = strings,
                            titleFontSp = adaptiveRootSp,
                            metaFontSp = adaptiveMetaSp,
                            densityScale = densityScale,
                            animMs = animDurationMs,
                            onClick = { onNodeClick(node) },
                            onLongPress = { onNodeLongPress(node) },
                            modifier = itemModifier
                        )
                    } else {
                        TreeItemRow(
                            node = node,
                            geometry = geometry,
                            indentStepDp = indentStepDp,
                            isFocused = isActive && paneState.focusedPath == node.path,
                            isSelected = node.path in paneState.selectedPaths,
                            settings = settings,
                            folderFontSp = adaptiveFolderSp,
                            metaFontSp = adaptiveMetaSp,
                            densityScale = densityScale,
                            animMs = animDurationMs,
                            readingState = if (!node.isDirectory) readingProgressMap[node.path] else null,
                            onClick = { onNodeClick(node) },
                            onLongPress = { onNodeLongPress(node) },
                            onToggleSelect = { onToggleSelect(node) },
                            modifier = itemModifier
                        )
                    }
                }

                item(key = "${side.name}_footer_actions") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, bottom = 14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onMountSafFolder)
                                .padding(horizontal = 8.dp, vertical = (5.5f * densityScale).dp)
                                .testTag("${side.name.lowercase()}_mount_saf_row")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AddCircleOutline,
                                contentDescription = strings.mountFolder,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = strings.mountFolder,
                                fontSize = adaptiveFolderSp.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenShowToggles)
                                .padding(horizontal = 8.dp, vertical = (5.5f * densityScale).dp)
                                .testTag("${side.name.lowercase()}_show_toggles_row")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = strings.showSections,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = strings.showSections,
                                fontSize = adaptiveFolderSp.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RootVolumeRow(
    node: TreeNode,
    geometry: TreeBranchGeometry,
    indentStepDp: Dp,
    isFocused: Boolean,
    showFolderDetails: Boolean,
    strings: XplorStrings,
    titleFontSp: Float,
    metaFontSp: Float,
    densityScale: Float,
    animMs: Int,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (icon, iconTint) = iconForNode(node)
    val hasStorageBar = node.freeSpaceBytes != null && node.totalSpaceBytes != null && node.totalSpaceBytes > 0L
    val isTailscaleMemory = node.rootType == RootSectionType.TAILSCALE_DRIVE
    val isRealPath = !node.path.startsWith("virtual://") && !node.path.startsWith("saf://") && !node.path.startsWith("tailscale://")
    val guideColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val activeGuideColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
    val bgColor = when {
        isFocused -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.34f)
        node.isExpanded -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        hasStorageBar || isTailscaleMemory -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f)
        else -> Color.Transparent
    }
    val vPad = ((if (hasStorageBar || isTailscaleMemory) 3.5f else 4.5f) * densityScale).dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(bgColor)
            .then(
                if (isFocused) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.tertiary)
                } else {
                    Modifier
                }
            )
            .drawBehind {
                if (geometry.hasVisibleChildren) {
                    val stemX = indentStepDp.toPx() * 0.5f
                    val startY = (size.height * 0.5f + 6.dp.toPx()).coerceAtMost(size.height)
                    drawLine(
                        color = if (geometry.highlightDownStem) activeGuideColor else guideColor,
                        start = Offset(stemX, startY),
                        end = Offset(stemX, size.height),
                        strokeWidth = (if (geometry.highlightDownStem) 1.55.dp else 1.15.dp).toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .testTag("root_node_${node.rootType?.name?.lowercase() ?: "custom"}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 0.dp,
                    end = 4.dp,
                    top = vPad,
                    bottom = vPad
                )
        ) {
            val chevronAngle by animateFloatAsState(
                targetValue = if (node.isExpanded) 90f else 0f,
                animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
                label = "root_chevron_rot"
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(indentStepDp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowRight,
                    contentDescription = null,
                    tint = if (node.isExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(14.dp)
                        .rotate(chevronAngle)
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(iconTint.copy(alpha = if (node.isExpanded) 0.22f else 0.14f))
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = node.name,
                    tint = iconTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    fontSize = titleFontSp.sp,
                    lineHeight = (titleFontSp + 1.5f).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (showFolderDetails && (node.childDirCount > 0 || node.childFileCount > 0)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (node.childDirCount > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(9.5.dp)
                                )
                                Spacer(Modifier.width(2.dp))
                                Text(
                                    text = "${node.childDirCount}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = metaFontSp.sp,
                                    lineHeight = (metaFontSp + 1f).sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (node.childFileCount > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(9.5.dp)
                                )
                                Spacer(Modifier.width(2.dp))
                                Text(
                                    text = "${node.childFileCount}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = metaFontSp.sp,
                                    lineHeight = (metaFontSp + 1f).sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                val subtitleText = when {
                    isRealPath -> node.path
                    !node.tailscaleSubtitle.isNullOrBlank() -> node.tailscaleSubtitle
                    else -> null
                }
                if (subtitleText != null) {
                    Text(
                        text = subtitleText,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = metaFontSp.sp,
                        lineHeight = (metaFontSp + 1f).sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (hasStorageBar) {
                val freeBytes = node.freeSpaceBytes!!
                val totalBytes = node.totalSpaceBytes!!
                val usedFraction = ((totalBytes - freeBytes).toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                Spacer(Modifier.width(4.dp))
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.width(80.dp)
                ) {
                    Text(
                        text = strings.freeLabel,
                        fontSize = 8.5.sp,
                        lineHeight = 9.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    Text(
                        text = FileFormatters.formatCompactStorageTight(freeBytes, totalBytes),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    LinearProgressIndicator(
                        progress = { usedFraction },
                        color = if (usedFraction > 0.88f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Butt,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                    )
                }
            } else if (isTailscaleMemory) {
                Spacer(Modifier.width(4.dp))
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color(0xFF00796B).copy(alpha = 0.14f)
                ) {
                    Text(
                        text = if (node.tailscaleProfileId != null) "Tailscale" else "Hubungkan",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF00796B),
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(start = if (geometry.hasVisibleChildren) indentStepDp else 0.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeItemRow(
    node: TreeNode,
    geometry: TreeBranchGeometry,
    indentStepDp: Dp,
    isFocused: Boolean,
    isSelected: Boolean,
    settings: XplorSettings,
    folderFontSp: Float,
    metaFontSp: Float,
    densityScale: Float,
    animMs: Int,
    readingState: DocumentReadingState? = null,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onToggleSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isWebAppAction = node.path.startsWith("tailscale_webapp://")
    val (icon, tint) = if (isWebAppAction) {
        Icons.Filled.Public to Color(0xFF00796B)
    } else {
        iconForNode(node)
    }
    val effectiveDepth = geometry.effectiveDepth.coerceIn(1, MAX_VISUAL_TREE_DEPTH)
    val isExpandable = node.isDirectory || node.isArchiveRoot
    val isExpandedParent = isExpandable && node.isExpanded
    val basePad = when {
        settings.itemHeightPercent <= 95 -> 2.5f
        settings.itemHeightPercent <= 115 -> 3.5f
        else -> 5.0f
    }
    val verticalPadding = (basePad * densityScale).dp
    val guideColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.44f)
    val activeGuideColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)

    val rowBg = when {
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        isFocused -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.30f)
        isExpandedParent -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f)
        else -> Color.Transparent
    }

    val formattedDate = remember(node.lastModified, settings.showFullDate) {
        if (settings.showFullDate) {
            FileFormatters.formatFullDateWithSeconds(node.lastModified)
        } else {
            FileFormatters.formatShortDate(node.lastModified)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(rowBg)
            .then(
                if (isFocused) {
                    Modifier.border(1.25.dp, MaterialTheme.colorScheme.tertiary)
                } else {
                    Modifier
                }
            )
            .drawBehind {
                val stepPx = indentStepDp.toPx()
                val centerY = size.height * 0.5f
                val normalStrokePx = 1.15.dp.toPx()
                val activeStrokePx = 1.55.dp.toPx()

                // 1. Continuous vertical ancestor trunk lines (only for levels that still have siblings below)
                for (level in 1 until effectiveDepth) {
                    if ((geometry.ancestorContinuationMask and (1 shl (level - 1))) != 0) {
                        val x = (level - 1) * stepPx + stepPx * 0.5f
                        val isHighlighted = geometry.highlightedLevel == level
                        drawLine(
                            color = if (isHighlighted) activeGuideColor else guideColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = if (isHighlighted) activeStrokePx else normalStrokePx
                        )
                    }
                }

                // 2. Current node's branch connector (├─ for middle siblings, rounded └─ for last sibling)
                val ownX = (effectiveDepth - 1) * stepPx + stepPx * 0.5f
                val isOwnHighlighted = geometry.highlightedLevel == effectiveDepth
                val ownColor = if (isOwnHighlighted) activeGuideColor else guideColor
                val ownStroke = if (isOwnHighlighted) activeStrokePx else normalStrokePx
                val armEndX = if (isExpandable) {
                    effectiveDepth * stepPx + 1.dp.toPx()
                } else {
                    effectiveDepth * stepPx + 4.5.dp.toPx()
                }

                if (geometry.isLastSibling) {
                    val cornerRadius = (stepPx * 0.36f).coerceAtMost(centerY * 0.65f)
                    val elbowPath = Path().apply {
                        moveTo(ownX, 0f)
                        lineTo(ownX, (centerY - cornerRadius).coerceAtLeast(0f))
                        quadraticTo(ownX, centerY, (ownX + cornerRadius).coerceAtMost(armEndX), centerY)
                        lineTo(armEndX, centerY)
                    }
                    drawPath(
                        path = elbowPath,
                        color = ownColor,
                        style = Stroke(width = ownStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                } else {
                    drawLine(
                        color = ownColor,
                        start = Offset(ownX, 0f),
                        end = Offset(ownX, size.height),
                        strokeWidth = ownStroke
                    )
                    drawLine(
                        color = ownColor,
                        start = Offset(ownX, centerY),
                        end = Offset(armEndX, centerY),
                        strokeWidth = ownStroke,
                        cap = StrokeCap.Round
                    )
                }

                // Small crisp node dot for leaf items so connection to file icon is unmistakable
                if (!isExpandable) {
                    drawCircle(
                        color = ownColor,
                        radius = (if (isOwnHighlighted) 1.9.dp else 1.5.dp).toPx(),
                        center = Offset(armEndX, centerY)
                    )
                }

                // 3. Downward connector stem from expanded folder's chevron into its visible children
                if (geometry.hasVisibleChildren && effectiveDepth < MAX_VISUAL_TREE_DEPTH) {
                    val stemX = effectiveDepth * stepPx + stepPx * 0.5f
                    val startY = (centerY + 6.dp.toPx()).coerceAtMost(size.height)
                    drawLine(
                        color = if (geometry.highlightDownStem) activeGuideColor else guideColor,
                        start = Offset(stemX, startY),
                        end = Offset(stemX, size.height),
                        strokeWidth = if (geometry.highlightDownStem) activeStrokePx else normalStrokePx,
                        cap = StrokeCap.Round
                    )
                }
            }
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .alpha(if (node.isHidden) 0.65f else 1f)
            .testTag("tree_item_${node.name}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = indentStepDp * effectiveDepth,
                    end = 2.dp,
                    top = verticalPadding,
                    bottom = verticalPadding
                )
        ) {
            if (isExpandable) {
                val chevronAngle by animateFloatAsState(
                    targetValue = if (node.isExpanded) 90f else 0f,
                    animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
                    label = "dir_chevron_rot"
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.width(indentStepDp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowRight,
                        contentDescription = null,
                        tint = if (node.isExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(14.dp)
                            .rotate(chevronAngle)
                    )
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }

            val canLoadDiskThumb = settings.showMediaThumbnails &&
                node.category == FileCategory.IMAGE &&
                !node.path.startsWith("saf://") &&
                !node.path.startsWith("archive://") &&
                !node.path.startsWith("tailscale://") &&
                !node.path.startsWith("tailscale_webapp://")

            val canLoadAppIcon = node.appPackageName != null || (
                settings.showMediaThumbnails &&
                    node.category == FileCategory.APK &&
                    node.name.endsWith(".apk", ignoreCase = true) &&
                    !node.path.startsWith("saf://") &&
                    !node.path.startsWith("archive://") &&
                    !node.path.startsWith("tailscale://")
                )

            if (canLoadDiskThumb) {
                val context = LocalContext.current
                val imageLoader = remember(context) { com.example.data.XplorImageLoaderProvider.get(context) }
                val thumbRequest = remember(node.path, node.lastModified) {
                    ImageRequest.Builder(context)
                        .data(File(node.path))
                        .size(80)
                        .crossfade(100)
                        .build()
                }
                AsyncImage(
                    model = thumbRequest,
                    imageLoader = imageLoader,
                    contentDescription = node.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(tint.copy(alpha = 0.14f))
                )
            } else if (canLoadAppIcon) {
                val context = LocalContext.current
                val pkgName = node.appPackageName
                val cachedInitial = remember(pkgName, node.path) {
                    if (pkgName != null) {
                        com.example.data.AppIconCache.peekInstalledAppIcon(pkgName)
                    } else {
                        com.example.data.AppIconCache.peekApkFileIcon(node.path)
                    }
                }
                val appIcon by produceState<ImageBitmap?>(initialValue = cachedInitial, pkgName, node.path) {
                    if (value == null) {
                        value = if (pkgName != null) {
                            com.example.data.AppIconCache.loadInstalledAppIcon(context, pkgName)
                        } else {
                            com.example.data.AppIconCache.loadApkFileIcon(context, node.path)
                        }
                    }
                }
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon!!,
                        contentDescription = node.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                    )
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(tint.copy(alpha = 0.13f))
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = node.name,
                            tint = tint,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(tint.copy(alpha = if (isExpandedParent) 0.22f else 0.13f))
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = node.name,
                        tint = tint,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Spacer(Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    fontSize = folderFontSp.sp,
                    lineHeight = (folderFontSp + 2f).sp,
                    fontWeight = if (node.isDirectory || (node.isArchiveRoot && node.isExpanded)) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val subtitle = remember(
                    node.id,
                    node.path,
                    node.isDirectory,
                    node.isArchiveRoot,
                    node.sizeBytes,
                    node.childDirCount,
                    node.childFileCount,
                    node.appPackageName,
                    node.appVersionName,
                    formattedDate,
                    settings.showFolderDetails,
                    settings.showDateOnFolders,
                    settings.showPathOnFavorites
                ) {
                    when {
                        isWebAppAction -> node.tailscaleSubtitle.orEmpty().ifBlank { "Buka antarmuka web driver" }
                        node.appPackageName != null -> {
                            val ver = node.appVersionName?.takeIf { it.isNotBlank() }?.let { "v$it" }.orEmpty()
                            listOf(ver, FileFormatters.formatBytes(node.sizeBytes), node.appPackageName)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                        }
                        node.id.startsWith("fav::") && settings.showPathOnFavorites -> node.path
                        node.isArchiveRoot -> {
                            val counts = if (settings.showFolderDetails && (node.childDirCount > 0 || node.childFileCount > 0)) {
                                buildString {
                                    if (node.childDirCount > 0) append("${node.childDirCount} dir")
                                    if (node.childDirCount > 0 && node.childFileCount > 0) append(" · ")
                                    if (node.childFileCount > 0) append("${node.childFileCount} file")
                                }
                            } else ""
                            listOf(counts, FileFormatters.formatBytes(node.sizeBytes), formattedDate)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                        }
                        node.isDirectory -> {
                            val counts = if (settings.showFolderDetails && (node.childDirCount > 0 || node.childFileCount > 0)) {
                                buildString {
                                    if (node.childDirCount > 0) append("${node.childDirCount} dir")
                                    if (node.childDirCount > 0 && node.childFileCount > 0) append(" · ")
                                    if (node.childFileCount > 0) append("${node.childFileCount} file")
                                }
                            } else ""
                            val datePart = if (settings.showDateOnFolders && node.lastModified > 0L && formattedDate.isNotBlank()) formattedDate else ""
                            listOf(counts, datePart).filter { it.isNotBlank() }.joinToString(" · ")
                        }
                        node.path.startsWith("tailscale://") -> {
                            val sizePart = if (node.sizeBytes > 0L) FileFormatters.formatBytes(node.sizeBytes) else "File Tailscale"
                            if (node.lastModified > 0L) "$sizePart · $formattedDate" else sizePart
                        }
                        else -> "${FileFormatters.formatBytes(node.sizeBytes)} · $formattedDate"
                    }
                }

                val readingBadge = readingState?.shortBadgeText
                if (subtitle.isNotBlank() || readingBadge != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (readingBadge != null) {
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = ReadingReadGreen.copy(alpha = 0.16f)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Sudah dibaca",
                                        tint = ReadingReadGreen,
                                        modifier = Modifier.size(10.dp)
                                    )
                                    Spacer(Modifier.width(2.dp))
                                    Text(
                                        text = readingBadge,
                                        fontSize = (metaFontSp - 0.5f).coerceAtLeast(8.5f).sp,
                                        lineHeight = (metaFontSp + 0.5f).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ReadingReadGreen,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = metaFontSp.sp,
                                lineHeight = (metaFontSp + 1.5f).sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (settings.showContextButton && !node.path.startsWith("virtual://")) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onLongPress)
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "Context menu",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            if (isWebAppAction) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color(0xFF00796B).copy(alpha = 0.14f),
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text(
                        text = "Buka Web",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF00796B),
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            } else if (!node.path.startsWith("saf://") && !node.path.startsWith("virtual://")) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleSelect)
                        .testTag("select_box_${node.name}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(17.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else Color.Transparent
                            )
                            .border(
                                width = 1.25.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(4.dp)
                            )
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
        val dividerStartIndent = indentStepDp * if (geometry.hasVisibleChildren && effectiveDepth < MAX_VISUAL_TREE_DEPTH) {
            effectiveDepth + 1
        } else {
            effectiveDepth
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = dividerColor,
            modifier = Modifier.padding(start = dividerStartIndent)
        )
    }
}

@Composable
private fun RestrictedFolderHintCard(
    strings: XplorStrings,
    depth: Int,
    indentStepDp: Dp,
    geometry: TreeBranchGeometry,
    hasAllFilesAccess: Boolean,
    onRequestAllFilesAccess: () -> Unit,
    onMountSafFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveDepth = depth.coerceIn(1, MAX_VISUAL_TREE_DEPTH)
    val guideColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.44f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val stepPx = indentStepDp.toPx()
                val strokePx = 1.15.dp.toPx()
                for (level in 1 until effectiveDepth) {
                    if ((geometry.ancestorContinuationMask and (1 shl (level - 1))) != 0) {
                        val x = (level - 1) * stepPx + stepPx * 0.5f
                        drawLine(
                            color = guideColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = strokePx
                        )
                    }
                }
                val ownX = (effectiveDepth - 1) * stepPx + stepPx * 0.5f
                val midY = size.height * 0.5f
                val endX = effectiveDepth * stepPx + 4.dp.toPx()
                drawLine(
                    color = guideColor,
                    start = Offset(ownX, 0f),
                    end = Offset(ownX, if (geometry.isLastSibling) midY else size.height),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = guideColor,
                    start = Offset(ownX, midY),
                    end = Offset(endX, midY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
            }
    ) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indentStepDp * effectiveDepth + 4.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                text = strings.restrictedFolderHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(Modifier.height(5.dp))
            if (!hasAllFilesAccess) {
                FilledTonalButton(
                    onClick = onRequestAllFilesAccess,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("restricted_all_files_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Izinkan Akses Semua File",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Spacer(Modifier.height(3.dp))
                OutlinedButton(
                    onClick = onMountSafFolder,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("restricted_mount_saf_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderSpecial,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = strings.mountThisDeviceFolder,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onMountSafFolder,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("restricted_mount_saf_btn")
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderSpecial,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = strings.mountThisDeviceFolder,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
    }
}
