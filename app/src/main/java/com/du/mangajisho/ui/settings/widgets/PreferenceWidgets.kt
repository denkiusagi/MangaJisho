package com.du.mangajisho.ui.settings.widgets

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Visual tokens ported from Komikku's preference widgets
 * (`eu.kanade.presentation.more.settings.widget.BasePreferenceWidget` +
 * `PreferenceGroupHeader`). The settings overhaul keeps MangaJisho's logic
 * untouched and only mirrors this look: flat rows on the background, 56dp
 * minimum height, 16dp horizontal / 16dp vertical padding, 16sp titles, and
 * muted `bodySmall` subtitles.
 */
object PreferenceTokens {
    val HorizontalPadding = 16.dp
    val VerticalPadding = 16.dp
    val MinHeight = 56.dp
    val TitleFontSize = 16.sp

    /** Komikku's `SECONDARY_ALPHA` — applied to supporting text. */
    const val SecondaryAlpha = 0.78f

    /** Komikku's `DISABLED_ALPHA`. */
    const val DisabledAlpha = 0.38f
}

/** Mutes supporting content the way Komikku's `secondaryItemAlpha()` does. */
fun Modifier.secondaryItemAlpha(): Modifier = alpha(PreferenceTokens.SecondaryAlpha)

/**
 * Section label above a group of rows. Komikku colours it `secondary` and uses
 * `bodyMedium` — not uppercase, not bold.
 */
@Composable
fun PreferenceGroupHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = PreferenceTokens.HorizontalPadding,
                end = PreferenceTokens.HorizontalPadding,
                top = 14.dp,
                bottom = if (subtitle == null) 8.dp else 2.dp,
            ),
    ) {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.secondary,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 2.dp).secondaryItemAlpha(),
            )
        }
    }
}

/**
 * Base row for every preference widget: optional leading icon, title +
 * optional subtitle, optional trailing widget, and optional custom content
 * stacked under the title. The whole row is clickable when [onClick] is set and
 * long-pressable when [onLongClick] is set.
 *
 * [onLongClick] is a separate gesture (not a longer `onClick`) so rows can offer
 * a destructive action without making the tap target feel sticky.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BasePreferenceRow(
    title: String? = null,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(minHeight = PreferenceTokens.MinHeight)
            .combinedClickable(
                enabled = enabled && (onClick != null || onLongClick != null),
                onClick = { onClick?.invoke() },
                onLongClick = onLongClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier.padding(
                    start = PreferenceTokens.HorizontalPadding,
                    end = 8.dp,
                ),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) iconTint else iconTint.copy(alpha = PreferenceTokens.DisabledAlpha),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = PreferenceTokens.VerticalPadding),
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontSize = PreferenceTokens.TitleFontSize,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = PreferenceTokens.DisabledAlpha)
                    },
                    modifier = Modifier.padding(
                        start = if (icon == null) PreferenceTokens.HorizontalPadding else 0.dp,
                        end = PreferenceTokens.HorizontalPadding,
                    ),
                )
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(
                            start = if (icon == null) PreferenceTokens.HorizontalPadding else 0.dp,
                            end = PreferenceTokens.HorizontalPadding,
                            top = if (title.isNullOrBlank()) 0.dp else 2.dp,
                        )
                        .secondaryItemAlpha(),
                )
            }
            content?.invoke(this)
        }
        if (trailing != null) {
            Box(modifier = Modifier.padding(end = PreferenceTokens.HorizontalPadding)) {
                trailing()
            }
        }
    }
}

/** Main-menu style row: leading primary-tinted icon + title + subtitle. */
@Composable
fun NavigationPreferenceRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BasePreferenceRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        onClick = onClick,
        modifier = modifier,
    )
}

/** Navigation row without a leading icon (Komikku sub-menu rows). */
@Composable
fun NavigationPreferenceRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    BasePreferenceRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        modifier = modifier,
        onClick = onClick,
    )
}

/**
 * Switch row. Like Komikku's `SwitchPreferenceWidget`, the switch itself is
 * non-interactive and the whole row toggles.
 */
@Composable
fun SwitchPreferenceRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    BasePreferenceRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        modifier = modifier,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
    )
}

/** Radio row for inline single-choice lists. */
@Composable
fun RadioPreferenceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    BasePreferenceRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        modifier = modifier,
        onClick = onClick,
        onLongClick = onLongClick,
        trailing = {
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
            )
        },
    )
}

/**
 * Small pill label used to annotate a preference (e.g. "Recommended"). Built from
 * Material's `AssistChip` so it inherits the app's shape, typography and
 * colour scheme in both light and dark, rather than hardcoding a tint.
 *
 * Not clickable: [onClick] is optional so it can be used as a passive tag.
 */
@Composable
fun RecommendationTag(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(
                start = PreferenceTokens.HorizontalPadding,
                end = PreferenceTokens.HorizontalPadding,
                bottom = 8.dp,
            )
    ) {
        AssistChip(
            onClick = {},
            enabled = false,
            label = {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    modifier = Modifier.size(AssistChipDefaults.IconSize),
                )
            },
            shape = RoundedCornerShape(8.dp),
            colors = AssistChipDefaults.assistChipColors(
                disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                disabledLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                disabledLeadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            border = null,
        )
    }
}

/**
 * Prose block (Komikku's `InfoWidget`): outlined info icon + muted
 * `bodySmall` text, 16dp padding.
 */
@Composable
fun InfoPreferenceRow(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = PreferenceTokens.HorizontalPadding,
                vertical = PreferenceTokens.VerticalPadding,
            ),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            modifier = Modifier.size(24.dp).secondaryItemAlpha(),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).secondaryItemAlpha(),
        )
    }
}

/**
 * A title followed by arbitrary custom content, laid out like a Komikku
 * preference row (16dp horizontal padding, 16sp title). Used for the blocks
 * that don't map to a single switch/list (segmented pickers, sliders, inputs).
 */
@Composable
fun PreferenceContentRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = PreferenceTokens.HorizontalPadding,
                vertical = PreferenceTokens.VerticalPadding,
            ),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontSize = PreferenceTokens.TitleFontSize,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.secondaryItemAlpha(),
            )
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

/** Small spacer used between settings groups. */
@Composable
fun PreferenceGroupSpacer(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(12.dp))
}

/** Horizontal inset for action buttons inside the flat list. */
@Composable
fun PreferenceActionRow(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = PreferenceTokens.HorizontalPadding,
                vertical = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        content = content,
    )
}
