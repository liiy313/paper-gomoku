package com.papergomoku.v3.pages

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papergomoku.v3.components.PaperIcon
import com.papergomoku.v3.components.PaperIconKind
import com.papergomoku.v3.theme.PaperRadii
import com.papergomoku.v3.theme.PaperTheme

@Composable
fun PageHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = PaperTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = PaperTheme.type.display,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            trailing()
        }
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = PaperTheme.type.body,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun MoreIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "更多",
) {
    val colors = PaperTheme.colors
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        PaperIcon(
            kind = PaperIconKind.MORE,
            modifier = Modifier.size(22.dp),
            tint = colors.textSecondary,
        )
    }
}

/** 首页与分析页共用的轻量配置项：相同高度、字号、箭头、状态点与点击语义。 */
@Composable
fun PageConfigChip(
    text: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    description: String? = null,
    accent: Boolean = false,
    dotColor: Color? = null,
    showChevron: Boolean = true,
    enabled: Boolean = true,
) {
    val colors = PaperTheme.colors
    val contentColor = when {
        !enabled -> colors.textTertiary.copy(alpha = 0.58f)
        accent -> colors.accent
        onClick == null -> colors.textSecondary
        else -> colors.textPrimary
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 40.dp, minHeight = 38.dp)
            .clip(PaperRadii.pill)
            .then(
                if (onClick != null && enabled) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else Modifier
            )
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .then(if (accent && enabled) Modifier.background(colors.accentSoft, PaperRadii.pill) else Modifier)
            .padding(horizontal = 4.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dotColor != null) {
                Box(Modifier.size(5.dp).background(dotColor.copy(alpha = if (enabled) 1f else 0.45f), CircleShape))
                Spacer(Modifier.size(4.dp))
            }
            Text(
                text = text,
                style = PaperTheme.type.caption.copy(
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (accent) FontWeight.Bold else FontWeight.Medium,
                ),
                color = contentColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onClick != null && showChevron) {
                Spacer(Modifier.size(3.dp))
                PaperIcon(
                    PaperIconKind.CHEVRON_DOWN,
                    Modifier.size(10.dp),
                    tint = contentColor.copy(alpha = 0.72f),
                )
            }
        }
    }
}