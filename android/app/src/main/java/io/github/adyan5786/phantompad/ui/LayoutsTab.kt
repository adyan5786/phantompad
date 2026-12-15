package io.github.adyan5786.phantompad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.adyan5786.phantompad.core.pad.LayoutId

@Composable
fun LayoutsTab(
    selectedLayout: LayoutId,
    onLayoutSelected: (LayoutId) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Layouts",
            style = MaterialTheme.typography.headlineMedium,
            color = DesignColors.TextPrimary,
        )
        Text(
            text = "Choose how controls are arranged on the controller screen.",
            style = MaterialTheme.typography.bodyMedium,
            color = DesignColors.TextSecondary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        LayoutOptionCard(
            title = "Wide",
            description = "Spaced thumbsticks, triggers, and face buttons for two-thumb play.",
            selected = selectedLayout == LayoutId.WIDE,
            enabled = enabled,
            onClick = { onLayoutSelected(LayoutId.WIDE) },
        )
        LayoutOptionCard(
            title = "Xbox",
            description = "Classic Xbox 360 layout with offset left stick and D-pad.",
            selected = selectedLayout == LayoutId.XBOX,
            enabled = enabled,
            onClick = { onLayoutSelected(LayoutId.XBOX) },
        )
    }
}

@Composable
private fun LayoutOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) DesignColors.SurfaceRaised else DesignColors.Surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) DesignColors.Accent else DesignColors.Outline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = DesignColors.TextPrimary,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DesignColors.TextSecondary,
                )
            }
            if (selected) {
                Surface(
                    color = DesignColors.Accent,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.padding(start = 12.dp),
                ) {
                    Text(
                        text = "Active",
                        style = MaterialTheme.typography.labelMedium,
                        color = DesignColors.OnAccent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
