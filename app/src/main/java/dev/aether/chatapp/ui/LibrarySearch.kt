package dev.aether.chatapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.gguf.GgufReader
import dev.aether.chatapp.core.models.hf.paramsLabel
import dev.aether.chatapp.core.models.hf.repoSupport
import dev.aether.chatapp.core.models.hf.HfModel
import java.io.File
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import dev.aether.chatapp.core.models.hf.HfSort
import java.time.Duration
import java.time.Instant

@Composable
internal fun CatalogContent(state: LibraryUiState, onOpen: (CatalogModel) -> Unit) {
    val downloaded = state.models.map { File(it.path).name }.toSet()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                "Each model here is pinned to a file the app has checked: it downloads with a verified hash and chats in its own template.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (state.catalog.isEmpty()) {
            item { Text("The catalog could not be loaded.", color = MaterialTheme.colorScheme.error) }
        }
        items(state.catalog, key = { it.id }) { model ->
            LibraryCard(onClick = { onOpen(model) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text("${model.quantization ?: model.file} · ${bytesLabel(model.size)}", style = MetaText)
                        model.notes?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        }
                        Spacer(Modifier.height(6.dp))
                        BackendPills(model.backendSet)
                    }
                    if (model.file in downloaded) {
                        Text("On phone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchContent(state: LibraryUiState, actions: LibraryActions) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    val listState = rememberLazyListState()
    // Ask for the next page when the last few rows come into view.
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
        }
    }
    LaunchedEffect(nearEnd, state.searchNext) {
        if (nearEnd && state.searchNext != null) actions.onSearchMore()
    }
    // A new query or order starts at the top.
    LaunchedEffect(state.searchQuery, state.searchSort) { listState.scrollToItem(0) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (query.isEmpty()) {
                    Text("Search GGUF models", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        actions.onSearch(it)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.onSearchSubmit(query) }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = {
                    query = ""
                    actions.onSearchSubmit("")
                }) { Icon(Icons.Rounded.Close, "Clear", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HfSort.entries.forEach { sort ->
                FilterChip(
                    selected = state.searchSort == sort,
                    onClick = { actions.onSearchSort(sort) },
                    label = { Text(sort.label) },
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp).padding(horizontal = 16.dp)) {
            if (state.searchLoading && state.searchResults.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "caption") {
                val caption = when {
                    state.searchResults.isEmpty() && state.searchLoading -> "Searching Hugging Face…"
                    state.searchResults.isEmpty() && state.searchDone ->
                        if (state.searchHidden > 0) "No models the app can run yet. $ENGINE_RUNS" else "No GGUF chat models found."
                    state.searchQuery.isEmpty() && state.searchSort == HfSort.RELEVANCE -> "Trending chat models the app can run"
                    else -> null
                }
                caption?.let { Text(it, style = MetaText, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) }
            }
            items(state.searchResults, key = { it.id }) { model ->
                SearchRow(model, onClick = { actions.onOpenSearchResult(model) })
            }
            if (state.searchResults.isNotEmpty()) {
                item(key = "footer") {
                    val footer = when {
                        state.searchLoading -> "Loading more…"
                        state.searchNext != null -> null
                        state.searchHidden > 0 ->
                            "${state.searchHidden} more ${if (state.searchHidden == 1) "result was" else "results were"} left out: models the app cannot run yet. $ENGINE_RUNS"
                        else -> "End of results."
                    }
                    footer?.let { Text(it, style = MetaText, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(model: HfModel, onClick: () -> Unit) {
    val support = repoSupport(model.gguf, model.id)
    LibraryCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (model.author.isNotEmpty()) {
                    Text(model.author, style = MetaText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(model.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val facts = listOfNotNull(
                    model.gguf?.architecture?.let(GgufReader::familyLabel),
                    paramsLabel(model.gguf?.total),
                    "↓ ${compact(model.downloads)}",
                    "♥ ${compact(model.likes)}",
                    timeAgo(model.lastModified),
                )
                Text(facts.joinToString(" · "), style = MetaText)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SupportChip(support.support)
                    if (model.isGated) {
                        Spacer(Modifier.width(6.dp))
                        Chip("Needs a token", MaterialTheme.colorScheme.error)
                    }
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "3d ago" for an ISO-8601 instant; null when it does not parse. */
internal fun timeAgo(iso: String?, now: Instant = Instant.now()): String? {
    val then = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
    val minutes = Duration.between(then, now).toMinutes().coerceAtLeast(0)
    return when {
        minutes < 60 -> "${minutes}m ago"
        minutes < 60 * 24 -> "${minutes / 60}h ago"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)}d ago"
        minutes < 60 * 24 * 365 -> "${minutes / (60 * 24 * 30)}mo ago"
        else -> "${minutes / (60 * 24 * 365)}y ago"
    }
}
