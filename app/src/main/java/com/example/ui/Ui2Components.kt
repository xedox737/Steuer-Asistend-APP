package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalStatusColors
import com.example.ui.theme.ToneColors

/** Shared presentation tokens. These components do not own application state. */
object Ui2 {
    val cardRadius = 12.dp
    val iconRadius = 12.dp
    val controlRadius = 12.dp
    val padding = 12.dp
    val spacing = 8.dp

    /** Seitenrand der Vorlagen: Handy und Tablet. */
    val screenPadding = 16.dp
    val screenPaddingTablet = 24.dp

    val iconTileSize = 36.dp
    val buttonHeight = 46.dp
    val rowMinHeight = 48.dp

    val shape = RoundedCornerShape(cardRadius)
    val iconShape = RoundedCornerShape(iconRadius)
    val controlShape = RoundedCornerShape(controlRadius)

    // Standard for compact cards with an icon and text on phone-sized screens.
    val compactCardPadding = padding
    val compactCardSpacing = spacing
}

/** Bedeutung einer Farbe in Kacheln, Marken und Zeilen. */
internal enum class Ui2Tone { Info, Success, Warning, Danger, Ai, Neutral }

internal val Ui2Tone.colors: ToneColors
    @Composable get() = with(LocalStatusColors.current) {
        when (this@colors) {
            Ui2Tone.Info -> info
            Ui2Tone.Success -> success
            Ui2Tone.Warning -> warning
            Ui2Tone.Danger -> danger
            Ui2Tone.Ai -> ai
            Ui2Tone.Neutral -> neutral
        }
    }

/** Standardkarte: weiße Fläche mit feiner Linie, ohne Schatten. */
@Composable
internal fun Ui2Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Ui2.shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(Ui2.padding), verticalArrangement = Arrangement.spacedBy(Ui2.spacing), content = content)
    }
}

@Composable
internal fun Ui2Section(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Ui2Card(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
internal fun Ui2IconTile(icon: ImageVector, colors: ToneColors) {
    Surface(Modifier.size(Ui2.iconTileSize), shape = Ui2.iconShape, color = colors.container) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = colors.content, modifier = Modifier.size(20.dp))
        }
    }
}

/** Bestehende Aufrufer geben eine Akzentfarbe statt einer Bedeutung an. */
@Composable
private fun accentTile(color: Color): ToneColors = when (color) {
    AccentBlue -> Ui2Tone.Info.colors
    EmeraldGreen -> Ui2Tone.Success.colors
    WarmOrange -> Ui2Tone.Warning.colors
    CrimsonRed -> Ui2Tone.Danger.colors
    SlateGray -> Ui2Tone.Neutral.colors
    else -> ToneColors(color.copy(alpha = 0.12f), color)
}

/**
 * Listenzeile innerhalb einer [Ui2Card]. Mehrere Zeilen mit [Ui2RowDivider] trennen.
 * Mit [onClick] ist die ganze Zeile antippbar und zeigt einen Pfeil, sofern [trailing] fehlt.
 */
@Composable
internal fun Ui2ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    icon: ImageVector? = null,
    tone: Ui2Tone = Ui2Tone.Info,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) = Ui2RowContent(
    title, subtitle, icon, tone.colors,
    modifier.then(if (onClick != null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick) else Modifier)
        .then(if (enabled) Modifier else Modifier.alpha(.5f)),
    trailing ?: if (onClick != null) ({ Ui2Chevron() }) else null
)

@Composable
internal fun Ui2RowDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
internal fun Ui2Chevron() = Icon(
    Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)
)

@Composable
private fun Ui2RowContent(
    title: String,
    subtitle: String,
    icon: ImageVector?,
    iconColors: ToneColors,
    modifier: Modifier,
    trailing: (@Composable () -> Unit)?
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = Ui2.rowMinHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (icon != null) Ui2IconTile(icon, iconColors)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

/** Angabe mit Bezeichnung links und Wert rechts. Passt der Wert bei großer Schrift nicht daneben, rutscht er als Ganzes in die nächste Zeile. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Ui2FactRow(label: String, value: String) {
    FlowRow(Modifier.fillMaxWidth().heightIn(min = 30.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center) {
        Text(label, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Kleine Statusmarke, z. B. „Bezahlt“. */
@Composable
internal fun Ui2Badge(text: String, tone: Ui2Tone, modifier: Modifier = Modifier) {
    val colors = tone.colors
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = colors.container) {
        Text(text, Modifier.padding(horizontal = 9.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium,
            color = colors.content)
    }
}

/** Hauptaktion einer Seite. */
@Composable
internal fun Ui2PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    Button(onClick, modifier.heightIn(min = Ui2.buttonHeight), enabled, shape = Ui2.controlShape,
        contentPadding = Ui2ButtonPadding) { Ui2ButtonContent(text, icon) }
}

/** Nebenaktion: weiße Fläche mit Linie und dunkler Schrift. */
@Composable
internal fun Ui2SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    OutlinedButton(onClick, modifier.heightIn(min = Ui2.buttonHeight), enabled, shape = Ui2.controlShape,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        contentPadding = Ui2ButtonPadding) { Ui2ButtonContent(text, icon) }
}

private val Ui2ButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

@Composable
private fun Ui2ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
    }
    Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
}

/** Umschalter zwischen wenigen gleichrangigen Ansichten, z. B. „Aktiv“ und „Archiv“. */
@Composable
internal fun Ui2SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Anteile der Breite, wenn eine Beschriftung deutlich länger ist als die anderen. */
    weights: List<Float>? = null
) {
    Surface(modifier, shape = Ui2.controlShape, color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Row(Modifier.padding(3.dp).height(IntrinsicSize.Min).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEachIndexed { index, label ->
                val active = index == selected
                val tone = Ui2Tone.Info.colors
                Box(
                    Modifier.weight(weights?.get(index) ?: 1f).fillMaxHeight().heightIn(min = 48.dp).clip(Ui2.controlShape)
                        .background(if (active) tone.container else Color.Transparent)
                        .selectable(active, role = Role.Tab) { onSelect(index) }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                        color = if (active) tone.content else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Gleichrangige Auswahl; die aktive ist in den Vorlagen grün. */
@Composable
internal fun Ui2Choice(
    text: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 4.dp,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        modifier.clip(Ui2.controlShape).selectable(active, enabled, role = Role.RadioButton, onClick = onClick),
        shape = Ui2.controlShape,
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = horizontalPadding), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}

/** Keep readable text width while preserving the existing two-column layout at normal font size. */
internal fun ui2GridColumns(widthDp: Float, fontScale: Float): Int =
    if (widthDp >= 320f * fontScale.coerceAtLeast(1f)) 2 else 1

@Composable
internal fun <T> Ui2Grid(
    items: List<T>,
    modifier: Modifier = Modifier,
    content: @Composable (T, Modifier) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = ui2GridColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(verticalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Ui2.spacing)) {
                    row.forEach { item -> content(item, Modifier.weight(1f)) }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

internal data class Ui2Action(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val color: Color = AccentBlue,
    val onClick: () -> Unit
)

@Composable
internal fun Ui2ActionGrid(
    actions: List<Ui2Action>,
    contentPadding: Dp = Ui2.compactCardPadding,
    iconTextSpacing: Dp = Ui2.compactCardSpacing
) {
    Ui2Grid(actions) { action, modifier ->
        Ui2ActionCard(action, modifier, contentPadding, iconTextSpacing)
    }
}

@Composable
internal fun Ui2ActionCard(
    action: Ui2Action,
    modifier: Modifier = Modifier,
    contentPadding: Dp = Ui2.compactCardPadding,
    iconTextSpacing: Dp = Ui2.compactCardSpacing
) {
    Surface(
        onClick = action.onClick,
        modifier = modifier.heightIn(min = 66.dp),
        shape = Ui2.shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(iconTextSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Ui2IconTile(action.icon, accentTile(action.color))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(action.title, style = MaterialTheme.typography.titleSmall)
                if (action.subtitle.isNotBlank()) {
                    Text(action.subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun Ui2Metric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    color: Color = AccentBlue,
    showIcon: Boolean = true
) {
    Surface(modifier, shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(
            Modifier.padding(Ui2.padding),
            horizontalArrangement = Arrangement.spacedBy(Ui2.spacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showIcon) {
                val icon = when (label) {
                    "Offene Buchungen" -> Icons.Default.AccountBalance
                    "Offene Belege", "Belege gesamt" -> Icons.Default.Description
                    "Regeln aktiv" -> Icons.Default.Rule
                    else -> Icons.Default.ReceiptLong
                }
                Ui2IconTile(icon, accentTile(color))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(value, style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(label, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (value.length > 6 || LocalDensity.current.fontScale >= 1.3f) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(value, style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(label, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text(
                    value,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.widthIn(min = 42.dp)
                )
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun Ui2Destination(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color = AccentBlue,
    onClick: () -> Unit
) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(),
        shape = Ui2.shape, color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Ui2RowContent(title, subtitle, icon, accentTile(color),
            Modifier.padding(horizontal = Ui2.padding, vertical = Ui2.spacing)) { Ui2Chevron() }
    }
}

/** Hinweis, wenn eine Liste leer ist, mit der naheliegenden nächsten Aktion. */
@Composable
internal fun Ui2EmptyState(icon: ImageVector, title: String, text: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    VerbesserungenAnschluss.modul?.OhneTreffer(title)
    Column(modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val tone = Ui2Tone.Success.colors
        Surface(Modifier.size(64.dp), shape = Ui2.shape, color = tone.container, contentColor = tone.content) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(28.dp)) }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onBackground)
        Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Ui2PrimaryButton(action, onAction, Modifier.fillMaxWidth())
    }
}

/** Einzeiliger Hinweis in Bedeutungsfarbe; mit [onClick] antippbar. */
@Composable
internal fun Ui2Notice(text: String, tone: Ui2Tone, icon: ImageVector, tag: String, onClick: (() -> Unit)? = null) {
    val colors = tone.colors
    Surface(Modifier.fillMaxWidth().testTag(tag).then(if (onClick != null) Modifier.clip(Ui2.shape).clickable(onClick = onClick) else Modifier),
        shape = Ui2.shape, color = colors.container, contentColor = colors.content) {
        Row(Modifier.heightIn(min = if (onClick != null) 48.dp else 40.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
        }
    }
}

/** Knopf nur mit Symbol, z. B. im Seitenkopf. */
@Composable
internal fun Ui2IconButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, modifier.size(48.dp), shape = Ui2.controlShape, color = if (active) Ui2Tone.Info.colors.container else colors.surface,
        contentColor = if (active) Ui2Tone.Info.colors.content else colors.onSurfaceVariant,
        border = BorderStroke(1.dp, if (active) colors.primary else colors.outlineVariant)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(22.dp)) }
    }
}
