package dev.aether.chatapp.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import dev.aether.chatapp.core.data.ChatSearchHit
import dev.aether.chatapp.core.data.Snippet
import dev.aether.chatapp.core.data.plainText
import dev.aether.chatapp.core.data.snippet
import dev.aether.chatapp.core.data.ConversationSummary
import java.util.Calendar

/** The drawer's actions; [DrawerContent] holds no logic of its own. */
data class DrawerActions(
    val onNewChat: () -> Unit = {},
    val onOpenChat: (Long) -> Unit = {},
    val onModels: () -> Unit = {},
    val onTalk: () -> Unit = {},
    val onAbout: () -> Unit = {},
    val onRename: (Long, String) -> Unit = { _, _ -> },
    val onDelete: (Long) -> Unit = {},
    val onQuery: (String) -> Unit = {},
)

/**
 * Conversations by recency, New chat at the top, Models and About below.
 * Empty conversations are left out except the open one.
 */
@Composable
fun DrawerContent(
    summaries: List<ConversationSummary>,
    currentId: Long?,
    modelCount: Int,
    actions: DrawerActions,
    now: Long = System.currentTimeMillis(),
    query: String = "",
    hits: List<ChatSearchHit>? = null,
) {
    var menuTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var renameTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationSummary?>(null) }

    val visible = summaries.filter { it.lastMessage != null || it.id == currentId }
    val groups = visible.groupBy { ageGroup(it.updatedAt, now) }.toSortedMap(compareBy { it.ordinal })

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AetherMark(26.dp)
            Spacer(Modifier.width(12.dp))
            Text("Aether Chat", style = MaterialTheme.typography.titleLarge)
        }
        DrawerRow(Icons.Outlined.EditNote, "New chat", onClick = actions.onNewChat)
        DrawerRow(
            Icons.Outlined.Memory,
            "Models",
            detail = if (modelCount == 0) "none yet" else "$modelCount on this phone",
            onClick = actions.onModels,
        )
        DrawerRow(Icons.Outlined.RecordVoiceOver, "Talk", detail = "voice, research model", onClick = actions.onTalk)
        HorizontalDivider(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (summaries.any { it.lastMessage != null } || query.isNotEmpty()) {
            SearchField(query, actions.onQuery)
        }

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
            if (query.isNotBlank()) {
                searchResults(query, hits, currentId, actions.onOpenChat)
                return@LazyColumn
            }
            if (visible.isEmpty()) {
                item {
                    Text(
                        "Your chats will appear here.",
                        style = MetaText,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
            }
            groups.forEach { (group, rows) ->
                item(key = "h-$group") {
                    Text(
                        group.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, top = 14.dp, bottom = 6.dp),
                    )
                }
                items(rows, key = { it.id }) { summary ->
                    ConversationRow(
                        summary = summary,
                        selected = summary.id == currentId,
                        onOpen = { actions.onOpenChat(summary.id) },
                        onMenu = { menuTarget = summary },
                    )
                }
            }
        }
        DrawerRow(Icons.Outlined.Info, "About", onClick = actions.onAbout)
        Spacer(Modifier.height(8.dp))
    }

    menuTarget?.let { summary ->
        ConversationMenu(
            summary = summary,
            onRename = {
                menuTarget = null
                renameTarget = summary
            },
            onDelete = {
                menuTarget = null
                deleteTarget = summary
            },
            onDismiss = { menuTarget = null },
        )
    }
    renameTarget?.let { summary ->
        RenameDialog(
            current = summary.title,
            onSave = { title ->
                actions.onRename(summary.id, title)
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }
    deleteTarget?.let { summary ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete this chat?") },
            text = { Text("\"${summary.title}\" and its messages are deleted. The model stays on the phone.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDelete(summary.id)
                    deleteTarget = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text("Search chats") },
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            { IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, "Clear search") } }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** The results in place of the dated list: title, model, and the matching text with the match in bold. */
private fun LazyListScope.searchResults(
    query: String,
    hits: List<ChatSearchHit>?,
    currentId: Long?,
    onOpen: (Long) -> Unit,
) {
    when {
        hits == null -> Unit // the first search is still running
        hits.isEmpty() -> item {
            Text(
                "No chats contain \"${query.trim()}\".",
                style = MetaText,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
        else -> items(hits, key = { "s-${it.id}" }) { hit ->
            SearchHitRow(hit, query, selected = hit.id == currentId, onOpen = { onOpen(hit.id) })
        }
    }
}

@Composable
private fun SearchHitRow(hit: ChatSearchHit, query: String, selected: Boolean, onOpen: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 1.dp)
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            highlighted(snippet(hit.title.ifBlank { "New chat" }, query, width = 60)),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        hit.matchText?.let { text ->
            Text(
                highlighted(snippet(plainText(text), query)),
                style = MetaText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun highlighted(snippet: Snippet): AnnotatedString = buildAnnotatedString {
    append(snippet.text)
    snippet.match?.let { addStyle(SpanStyle(fontWeight = FontWeight.Bold), it.first, it.last + 1) }
}

@Composable
private fun DrawerRow(icon: ImageVector, label: String, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        detail?.let { Text(it, style = MetaText) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(summary: ConversationSummary, selected: Boolean, onOpen: () -> Unit, onMenu: () -> Unit) {
    Text(
        summary.title.ifBlank { "New chat" },
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow)
            .combinedClickable(onClick = onOpen, onLongClick = onMenu)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationMenu(
    summary: ConversationSummary,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(
                summary.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            summary.modelName?.let {
                Text(it, style = MetaText, modifier = Modifier.padding(horizontal = 24.dp))
            }
            Spacer(Modifier.height(8.dp))
            SheetAction(Icons.Outlined.DriveFileRenameOutline, "Rename", onClick = onRename)
            SheetAction(Icons.Outlined.Delete, "Delete", error = true, onClick = onDelete)
        }
    }
}

@Composable
private fun RenameDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename chat") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

enum class AgeGroup(val label: String) { TODAY("Today"), YESTERDAY("Yesterday"), WEEK("Previous 7 days"), MONTH("Previous 30 days"), OLDER("Older") }

/** Which heading a conversation last touched at [time] falls under, by calendar day. */
fun ageGroup(time: Long, now: Long): AgeGroup {
    fun startOfDay(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val days = ((startOfDay(now) - startOfDay(time)) / 86_400_000L).toInt()
    return when {
        days <= 0 -> AgeGroup.TODAY
        days == 1 -> AgeGroup.YESTERDAY
        days < 7 -> AgeGroup.WEEK
        days < 30 -> AgeGroup.MONTH
        else -> AgeGroup.OLDER
    }
}
