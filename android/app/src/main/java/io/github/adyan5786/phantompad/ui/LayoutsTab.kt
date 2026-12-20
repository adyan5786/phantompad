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
import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument

@Composable
fun LayoutsTab(
    selectedLayoutId: String,
    onLayoutSelected: (String) -> Unit,
    enabled: Boolean,
    presets: List<LayoutDocument> = BuiltinLayouts.ALL,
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
            text = "Built-in presets are read-only. Copy to edit in a future update.",
            style = MaterialTheme.typography.bodyMedium,
            color = DesignColors.TextSecondary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        for (preset in presets) {
            LayoutOptionCard(
                title = preset.name,
                description = preset.description,
                readOnly = BuiltinLayouts.isPreset(preset.id),
                selected = selectedLayoutId == preset.id,
                enabled = enabled,
                onClick = { onLayoutSelected(preset.id) },
            )
        }
    }
}

@Composable
private fun LayoutOptionCard(
    title: String,
    description: String,
    readOnly: Boolean,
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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = DesignColors.TextPrimary,
                    )
                    if (readOnly) {
                        Surface(
                            color = DesignColors.SurfaceRaised,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, DesignColors.Outline),
                        ) {
                            Text(
                                text = "Read-only",
                                style = MaterialTheme.typography.labelSmall,
                                color = DesignColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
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
