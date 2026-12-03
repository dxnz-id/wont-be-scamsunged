package com.dxnz.wontbescamsunged

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Algo(val id: String, val label: String)

private val ALGOS = listOf(
    Algo("kawase", "Kawase"),
    Algo("kawase2", "Kawase2"),
    Algo("gaussian", "Gaussian"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlurScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var status by remember { mutableStateOf<BlurStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmApply by remember { mutableStateOf(false) }
    var confirmPersist by remember { mutableStateOf<Boolean?>(null) }

    suspend fun refresh(first: Boolean) {
        if (status == null) loading = true
        val s = withContext(Dispatchers.IO) { BlurRepo.load() }
        status = s
        if (first && selected == null) selected = s.active
        loading = false
    }

    LaunchedEffect(Unit) { refresh(first = true) }

    val scrollBehavior =
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val rootOk = status?.rootOk != false

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Won't be Scamsunged") },
                actions = {
                    IconButton(
                        onClick = { scope.launch { refresh(first = false) } },
                        enabled = !busy,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            if (loading && status == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (rootOk) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                shape = MaterialTheme.shapes.large,
            ) {
                ListItem(
                    leadingContent = {
                        Icon(
                            imageVector = if (rootOk) {
                                Icons.Rounded.CheckCircle
                            } else {
                                Icons.Rounded.Warning
                            },
                            contentDescription = null,
                        )
                    },
                    headlineContent = {
                        Text(
                            text = if (rootOk) "Working" else "Root not granted",
                            style = MaterialTheme.typography.titleMedium,
                            // ListItem defaults to onSurface; match the tonal card's icon.
                            color = LocalContentColor.current,
                        )
                    },
                    supportingContent = {
                        Text(
                            text = when {
                                loading && status == null -> "Reading SurfaceFlinger state…"
                                rootOk -> "Active algorithm: ${status?.activeLabel ?: "—"}"
                                else -> "Allow root in KernelSU, then refresh."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalContentColor.current.copy(alpha = 0.7f),
                        )
                    },
                    trailingContent = {
                        if (rootOk && status != null) {
                            StatusTag(if (status?.persist == true) "Saved" else "This boot")
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }

            Card(shape = MaterialTheme.shapes.large) {
                Column {
                    InfoRow("Prop", status?.prop?.ifEmpty { "—" } ?: "—")
                    HorizontalDivider()
                    InfoRow("SurfaceFlinger PID", status?.sfPid?.ifEmpty { "—" } ?: "—")
                    HorizontalDivider()
                    InfoRow(
                        "Persist module",
                        if (status?.persist == true) "installed" else "not installed",
                    )
                }
            }

            Text("Algorithm", style = MaterialTheme.typography.titleMedium)
            Card(shape = MaterialTheme.shapes.large) {
                Column {
                    ALGOS.forEachIndexed { i, algo ->
                        val isSelected = selected == algo.id
                        ListItem(
                            modifier = Modifier.clickable { if (!busy) selected = algo.id },
                            headlineContent = {
                                Text(
                                    text = algo.label,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else null,
                                )
                            },
                            trailingContent = {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                        if (i != ALGOS.lastIndex) HorizontalDivider()
                    }
                }
            }

            Button(
                onClick = { confirmApply = true },
                enabled = !busy && selected != null && selected != status?.active,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (busy) "Working…" else "Apply & restart SurfaceFlinger")
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            message?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Card(shape = MaterialTheme.shapes.large) {
                ListItem(
                    headlineContent = { Text("Persist on boot") },
                    supportingContent = {
                        Text(
                            "Save the selected algorithm to a KernelSU module, " +
                                "restored at every boot.",
                            color = LocalContentColor.current.copy(alpha = 0.7f),
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = status?.persist == true,
                            onCheckedChange = { confirmPersist = it },
                            enabled = !busy && selected != null,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }

            Text(
                text = "v1.0 · requires root (KernelSU) · controls SurfaceFlinger blur only",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
    }

    if (confirmApply) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("Restart SurfaceFlinger?") },
            text = {
                Text(
                    "The screen will go dark for a few seconds while SurfaceFlinger " +
                        "restarts with the selected algorithm."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmApply = false
                        val algo = selected ?: return@TextButton
                        scope.launch {
                            busy = true
                            message = null
                            val ok = withContext(Dispatchers.IO) { BlurRepo.apply(algo) }
                            if (ok) {
                                if (status?.persist == true) {
                                    withContext(Dispatchers.IO) {
                                        BlurRepo.writePersist(context, algo)
                                    }
                                }
                                delay(5000)
                                refresh(first = false)
                                message = "Applied — status refreshed"
                            } else {
                                message = "setprop failed — root denied?"
                            }
                            busy = false
                        }
                    },
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { confirmApply = false }) { Text("Cancel") }
            },
        )
    }

    confirmPersist?.let { want ->
        AlertDialog(
            onDismissRequest = { confirmPersist = null },
            title = { Text(if (want) "Enable persist?" else "Disable persist?") },
            text = {
                Text(
                    if (want) {
                        "Writes a KernelSU module with the selected algorithm so it is " +
                            "restored after every reboot."
                    } else {
                        "Removes the KernelSU persist module. The current algorithm stays " +
                            "until the next full reboot."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmPersist = null
                        val algo = selected ?: return@TextButton
                        scope.launch {
                            busy = true
                            val ok = withContext(Dispatchers.IO) {
                                if (want) {
                                    BlurRepo.writePersist(context, algo)
                                } else {
                                    BlurRepo.clearPersist()
                                }
                            }
                            message = when {
                                !ok -> "Root command failed"
                                want -> "Persist module written — active at next boot"
                                else -> "Persist module removed"
                            }
                            refresh(first = false)
                            busy = false
                        }
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPersist = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun StatusTag(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = {
            Text(value, fontWeight = FontWeight.SemiBold)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
