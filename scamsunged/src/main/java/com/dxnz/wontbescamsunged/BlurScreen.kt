package com.dxnz.wontbescamsunged

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

    Scaffold(
        topBar = { TopAppBar(title = { Text("Won't be Scamsunged") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Status", style = MaterialTheme.typography.titleMedium)
                        TextButton(
                            onClick = { scope.launch { refresh(first = false) } },
                            enabled = !busy,
                        ) { Text("Refresh") }
                    }
                    if (loading && status == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    StatusRow("Active algorithm", status?.activeLabel ?: if (loading) "…" else "—")
                    StatusRow("Prop", status?.prop?.ifEmpty { "—" } ?: "—")
                    StatusRow("SurfaceFlinger PID", status?.sfPid?.ifEmpty { "—" } ?: "—")
                    StatusRow(
                        "Persist module",
                        if (status?.persist == true) "installed" else "not installed",
                    )
                    if (status?.rootOk == false) {
                        Text(
                            "Root not granted — allow in KernelSU, then tap Refresh.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    message?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            Text("Algorithm", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ALGOS.forEachIndexed { i, algo ->
                    SegmentedButton(
                        selected = selected == algo.id,
                        onClick = { if (!busy) selected = algo.id },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = ALGOS.size),
                        enabled = !busy,
                    ) {
                        Text(algo.label)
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Persist on boot", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Save the selected algorithm to a KernelSU module, restored at every boot.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = status?.persist == true,
                    onCheckedChange = { confirmPersist = it },
                    enabled = !busy && selected != null,
                )
            }

            Text(
                "v1.0 · requires root (KernelSU) · controls SurfaceFlinger blur only",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
