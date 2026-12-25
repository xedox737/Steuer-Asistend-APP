package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val RailWidth = 92.dp

/**
 * Tablet-Breite mit genug Höhe. Ein Handy im Querformat ist zwar breit, aber zu
 * niedrig und behält deshalb die untere Leiste.
 */
internal fun usesNavigationRail(widthDp: Int, heightDp: Int): Boolean = widthDp >= 600 && heightDp >= 480

/** Verkleinert die Beschriftung nur so weit, dass „Immobilien“ ungekürzt in seinen Platz passt. */
internal fun navigationLabelSize(slotWidthDp: Float, fontScale: Float): Float =
    12f * (slotWidthDp / 64f / fontScale).coerceAtMost(1f)

private data class NavigationTarget(val icon: ImageVector, val label: String)

private fun navigationTarget(screen: AppScreen) = when (screen) {
    AppScreen.DASHBOARD -> NavigationTarget(Icons.Outlined.Home, "Start")
    AppScreen.RECEIPTS_LIST -> NavigationTarget(Icons.Outlined.Description, "Belege")
    AppScreen.ADD_RECEIPT -> NavigationTarget(Icons.Default.Add, "Scannen")
    AppScreen.PROPERTIES -> NavigationTarget(Icons.Outlined.Apartment, "Immobilien")
    AppScreen.MORE -> NavigationTarget(Icons.Default.MoreHoriz, "Mehr")
    else -> error("Nicht unterstütztes primäres Navigationsziel: $screen")
}

/** Untere Leiste auf dem Handy. */
@Composable
internal fun PrimaryBottomBar(selected: AppScreen, onSelect: (AppScreen) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.testTag("bottom_navigation")) {
        Column(Modifier.windowInsetsPadding(navigationInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Die feste Höhe der Leiste begrenzt die Beschriftung auch bei viel Breite.
                val slot = ((maxWidth - 8.dp) / PRIMARY_NAVIGATION_SCREENS.size).coerceAtMost(76.dp)
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(68.dp).selectableGroup()) {
                    PRIMARY_NAVIGATION_SCREENS.forEach { screen ->
                        NavigationItem(screen, screen == selected, slot.value, { onSelect(screen) },
                            Modifier.weight(1f).fillMaxHeight().padding(bottom = 8.dp))
                    }
                }
            }
        }
    }
}

/** Linke Leiste ab Tablet-Breite. */
@Composable
internal fun PrimaryNavigationRail(selected: AppScreen, onSelect: (AppScreen) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxHeight().testTag("navigation_rail")) {
        Row(Modifier.windowInsetsPadding(navigationInsets.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))) {
            Column(
                Modifier.width(RailWidth).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp, vertical = 12.dp).selectableGroup()
            ) {
                PRIMARY_NAVIGATION_SCREENS.forEach { screen ->
                    NavigationItem(screen, screen == selected, RailWidth.value - 8f, { onSelect(screen) },
                        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(bottom = 4.dp))
                }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private val navigationInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Innenabstände, die die linke Leiste bereits berücksichtigt hat. */
internal val navigationRailConsumedInsets: WindowInsets
    @Composable get() = navigationInsets.only(WindowInsetsSides.Start)

@Composable
private fun NavigationItem(
    screen: AppScreen,
    selected: Boolean,
    slotWidthDp: Float,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val target = navigationTarget(screen)
    val isPrimaryAction = screen == AppScreen.ADD_RECEIPT
    Column(
        Modifier.testTag("nav_item_${screen.name.lowercase()}")
            .selectable(selected = selected, role = Role.Tab, onClick = onClick).then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.Bottom)
    ) {
        Box(
            if (isPrimaryAction) Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
            else Modifier.size(52.dp, 30.dp)
                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, Ui2.iconShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                target.icon, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = when {
                    isPrimaryAction -> MaterialTheme.colorScheme.onPrimary
                    selected -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        Text(
            target.label,
            style = MaterialTheme.typography.labelMedium,
            fontSize = navigationLabelSize(slotWidthDp, LocalDensity.current.fontScale).sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}
