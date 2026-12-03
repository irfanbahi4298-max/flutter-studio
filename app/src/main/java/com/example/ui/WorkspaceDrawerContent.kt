package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.project.FileNode
import com.example.project.PubPackage
import com.example.ui.theme.AccentAmber
import com.example.ui.theme.DartTeal
import com.example.ui.theme.FlutterCyan
import java.io.File

private enum class FileActionMode {
    NONE,
    NEW_FILE,
    NEW_FOLDER,
    RENAME,
    DELETE_CONFIRM
}

@Composable
fun WorkspaceDrawerContent(
    workspace: WorkspaceUiState,
    onSelectDrawerTab: (LeftDrawerTab) -> Unit,
    onToggleFolder: (String) -> Unit,
    onOpenFile: (File) -> Unit,
    onRefreshTree: () -> Unit,
    onCreateFile: (parentDir: File, name: String) -> Unit,
    onCreateFolder: (parentDir: File, name: String) -> Unit,
    onRenameEntry: (target: File, newName: String) -> Unit,
    onDeleteEntry: (target: File) -> Unit,
    onPubQueryChange: (String) -> Unit,
    onPubSearch: () -> Unit,
    onPubAddPackage: (String) -> Unit,
    onCloseDrawer: () -> Unit = {}
) {
    var actionMode by remember { mutableStateOf(FileActionMode.NONE) }
    var actionTargetFile by remember { mutableStateOf<File?>(null) }
    var inputText by remember { mutableStateOf("") }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxHeight()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabRow(
                    selectedTabIndex = workspace.leftDrawerTab.ordinal,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.weight(1f)
                ) {
                    Tab(
                        selected = workspace.leftDrawerTab == LeftDrawerTab.EXPLORER,
                        onClick = { onSelectDrawerTab(LeftDrawerTab.EXPLORER) },
                        text = { Text(stringResource(R.string.tab_explorer), maxLines = 1) }
                    )
                    Tab(
                        selected = workspace.leftDrawerTab == LeftDrawerTab.PUB_DEV,
                        onClick = { onSelectDrawerTab(LeftDrawerTab.PUB_DEV) },
                        text = { Text(stringResource(R.string.tab_extensions), maxLines = 1) }
                    )
                }
                IconButton(
                    onClick = onCloseDrawer,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_drawer_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close File Explorer Drawer",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            when (workspace.leftDrawerTab) {
                LeftDrawerTab.EXPLORER -> {
                    val projectDir = workspace.projectDir
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = projectDir?.name?.uppercase() ?: "WORKSPACE",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row {
                            IconButton(
                                onClick = {
                                    actionTargetFile = projectDir
                                    inputText = ""
                                    actionMode = FileActionMode.NEW_FILE
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.NoteAdd, contentDescription = "New file", modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    actionTargetFile = projectDir
                                    inputText = ""
                                    actionMode = FileActionMode.NEW_FOLDER
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder", modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = onRefreshTree,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh explorer", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(workspace.fileTree, key = { it.absolutePath }) { node ->
                            FileTreeRow(
                                node = node,
                                isActive = node.absolutePath == workspace.activeTabPath,
                                onClick = {
                                    if (node.isDirectory) {
                                        onToggleFolder(node.absolutePath)
                                    } else {
                                        onOpenFile(File(node.absolutePath))
                                    }
                                },
                                onNewFileInside = {
                                    actionTargetFile = File(node.absolutePath)
                                    inputText = ""
                                    actionMode = FileActionMode.NEW_FILE
                                },
                                onNewFolderInside = {
                                    actionTargetFile = File(node.absolutePath)
                                    inputText = ""
                                    actionMode = FileActionMode.NEW_FOLDER
                                },
                                onRename = {
                                    actionTargetFile = File(node.absolutePath)
                                    inputText = node.name
                                    actionMode = FileActionMode.RENAME
                                },
                                onDelete = {
                                    actionTargetFile = File(node.absolutePath)
                                    actionMode = FileActionMode.DELETE_CONFIRM
                                }
                            )
                        }
                    }
                }

                LeftDrawerTab.PUB_DEV -> {
                    PubDevManagerPane(
                        query = workspace.pubSearchQuery,
                        results = workspace.pubSearchResults,
                        isSearching = workspace.isSearchingPub,
                        statusMessage = workspace.pubStatusMessage,
                        onQueryChange = onPubQueryChange,
                        onSearch = onPubSearch,
                        onAddPackage = onPubAddPackage
                    )
                }
            }
        }
    }

    val target = actionTargetFile
    if (actionMode != FileActionMode.NONE && target != null) {
        when (actionMode) {
            FileActionMode.NEW_FILE, FileActionMode.NEW_FOLDER, FileActionMode.RENAME -> {
                val title = when (actionMode) {
                    FileActionMode.NEW_FILE -> "Create New File"
                    FileActionMode.NEW_FOLDER -> "Create New Folder"
                    FileActionMode.RENAME -> "Rename ${target.name}"
                    else -> ""
                }
                AlertDialog(
                    onDismissRequest = { actionMode = FileActionMode.NONE },
                    title = { Text(title, style = MaterialTheme.typography.titleMedium) },
                    text = {
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            label = { Text("Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val trimmed = inputText.trim()
                                if (trimmed.isNotEmpty()) {
                                    when (actionMode) {
                                        FileActionMode.NEW_FILE -> onCreateFile(target, trimmed)
                                        FileActionMode.NEW_FOLDER -> onCreateFolder(target, trimmed)
                                        FileActionMode.RENAME -> onRenameEntry(target, trimmed)
                                        else -> {}
                                    }
                                }
                                actionMode = FileActionMode.NONE
                            }
                        ) {
                            Text("Confirm")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { actionMode = FileActionMode.NONE }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            FileActionMode.DELETE_CONFIRM -> {
                AlertDialog(
                    onDismissRequest = { actionMode = FileActionMode.NONE },
                    title = { Text("Delete ${target.name}?", style = MaterialTheme.typography.titleMedium) },
                    text = {
                        Text(
                            "This will permanently delete ${target.name} from storage.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                onDeleteEntry(target)
                                actionMode = FileActionMode.NONE
                            }
                        ) {
                            Text("Delete")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { actionMode = FileActionMode.NONE }) {
                            Text("Cancel")
                        }
                    }
                )
            }

            FileActionMode.NONE -> {}
        }
    }
}

@Composable
private fun FileTreeRow(
    node: FileNode,
    isActive: Boolean,
    onClick: () -> Unit,
    onNewFileInside: () -> Unit,
    onNewFolderInside: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val icon = when {
        node.isDirectory && node.isExpanded -> Icons.Default.FolderOpen
        node.isDirectory -> Icons.Default.Folder
        node.extension == "dart" -> Icons.Default.Code
        node.extension == "yaml" || node.extension == "yml" || node.extension == "json" -> Icons.Default.DataObject
        else -> Icons.Default.Description
    }
    val iconTint = when {
        node.isDirectory -> AccentAmber
        node.extension == "dart" -> FlutterCyan
        node.extension == "yaml" || node.extension == "yml" -> DartTeal
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = (8 + node.depth * 14).dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (node.isDirectory) {
                Icon(
                    imageVector = if (node.isExpanded) Icons.Default.ExpandMore else Icons.Default.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Spacer(Modifier.width(16.dp))
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "File actions for ${node.name}",
                        modifier = Modifier.size(16.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (node.isDirectory) {
                        DropdownMenuItem(
                            text = { Text("New File") },
                            leadingIcon = { Icon(Icons.Default.NoteAdd, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onNewFileInside()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Folder") },
                            leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onNewFolderInside()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PubDevManagerPane(
    query: String,
    results: List<PubPackage>,
    isSearching: Boolean,
    statusMessage: String?,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onAddPackage: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search pub.dev...") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pub_search_input")
            )
            IconButton(
                onClick = onSearch,
                enabled = query.isNotBlank() && !isSearching,
                modifier = Modifier.testTag("pub_search_button")
            ) {
                if (isSearching) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Search, contentDescription = "Search pub.dev")
                }
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (results.isEmpty() && !isSearching) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Search pub.dev packages (e.g. provider, riverpod, http, dio) to add to pubspec.yaml.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(results, key = { it.name }) { pkg ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pkg.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "v${pkg.version}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onAddPackage(pkg.name) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add")
                                }
                            }
                            if (pkg.description.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = pkg.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
