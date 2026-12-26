package com.fileflow.studio.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fileflow.studio.data.model.ToolCatalog
import com.fileflow.studio.data.model.ToolCategory
import com.fileflow.studio.data.model.ToolId
import com.fileflow.studio.data.prefs.UserSettings
import com.fileflow.studio.ui.components.EmptyStateView
import com.fileflow.studio.ui.components.ToolCard

@Composable
fun ToolsScreen(
    settings: UserSettings,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onOpenTool: (ToolId) -> Unit,
    onToggleFavorite: (ToolId) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(ToolCategory.ALL) }

    val filtered = remember(selectedCategory, searchQuery) {
        ToolCatalog.all.filter { tool ->
            val catMatch = selectedCategory == ToolCategory.ALL || tool.category == selectedCategory
            val q = searchQuery.trim()
            val textMatch = q.isEmpty() ||
                tool.title.contains(q, ignoreCase = true) ||
                tool.subtitle.contains(q, ignoreCase = true) ||
                tool.category.label.contains(q, ignoreCase = true)
            catMatch && textMatch
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "TOOLS", style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth().testTag("tools_search_input"),
                placeholder = { Text("Search PDF, image, OCR, scan…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Outlined.Clear, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(ToolCategory.entries) { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.label.uppercase(), style = MaterialTheme.typography.labelSmall) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.testTag("cat_chip_${cat.name.lowercase()}"),
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        if (filtered.isEmpty()) {
            EmptyStateView(
                icon = Icons.Outlined.SearchOff,
                title = "No Matches",
                subtitle = "Try another keyword or reset the category filter.",
                actionLabel = "Reset Filters",
                onAction = {
                    selectedCategory = ToolCategory.ALL
                    onSearchChange("")
                },
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Text(
                        text = "// ${filtered.size.toString().padStart(2, '0')} TOOLS",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(filtered, key = { it.id.name }) { tool ->
                    ToolCard(
                        tool = tool,
                        isFavorite = settings.favoriteToolIds.contains(tool.id.name),
                        onClick = { onOpenTool(tool.id) },
                        onToggleFavorite = { onToggleFavorite(tool.id) },
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}
