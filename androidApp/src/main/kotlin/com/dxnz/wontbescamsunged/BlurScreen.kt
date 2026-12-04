package com.dxnz.wontbescamsunged

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Algo(val id: String, val label: String, val tip: String)

private val ALGOS = listOf(
    Algo("kawase", "Kawase", "The original single-pass Kawase blur."),
    Algo("kawase2", "Kawase2", "Dual-filtered Kawase — the kawase2 path in SurfaceFlinger."),
    Algo("gaussian", "Gaussian", "True gaussian blur. Smoothest of the three, and the costliest."),
)

// encore's md3-list: 16dp on the group's outer corners, 4dp where items meet.
private fun groupShape(index: Int, count: Int): RoundedCornerShape = when {
    count == 1 -> RoundedCornerShape(16.dp)
    index == 0 -> RoundedCornerShape(
        topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 4.dp,
    )
    index == count - 1 -> RoundedCornerShape(
        topStart = 4.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp,
    )
    else -> RoundedCornerShape(4.dp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlurScreen() {
    val scope = rememberCoroutineScope()

    var status by remember { mutableStateOf<BlurStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmApply by remember { mutableStateOf(false) }

    suspend fun refresh(first: Boolean) {
        if (status == null) loading = true
        val s = withContext(Dispatchers.IO) { BlurRepo.load() }
        status = s
        // Prefer what SurfaceFlinger actually loaded; fall back to what the
        // module has pinned, which is all we know before the first soft reboot.
        if (first && selected == null) {
            selected = s.active ?: s.boot.takeIf { it.isNotEmpty() }
        }
        loading = false
    }

    LaunchedEffect(Unit) { refresh(first = true) }

    val rootOk = status?.rootOk != false
    val s = status
    val applyEnabled = !busy && selected != null &&
        (selected != s?.active || s?.blurOn == false)
    // `active` is what SurfaceFlinger actually loaded, `boot` is what
    // system.prop has pinned. They differ while a change awaits a reboot.
    val syncTag = when {
        s == null || s.active == null -> "Unknown"
        s.active == s.boot -> "In sync"
        else -> "Pending reboot"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Won't be Scamsunged",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Tip("Reload status from SurfaceFlinger") {
                IconButton(
                    onClick = { scope.launch { refresh(first = false) } },
                    enabled = !busy,
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (loading && status == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            // ── Status ───────────────────────────────────────────────
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (rootOk) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                shape = RoundedCornerShape(12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BlurGlyph(diameter = 72.dp, color = LocalContentColor.current)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = when {
                                    loading && status == null -> "Reading state…"
                                    rootOk -> "Working"
                                    else -> "Root not granted"
                                },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            if (rootOk && status != null) {
                                Spacer(Modifier.width(8.dp))
                                Tip(
                                    "In sync: SurfaceFlinger already runs what is pinned " +
                                        "for the next boot. Pending reboot: still running " +
                                        "the previous value until the next reboot."
                                ) { StatusTag(syncTag) }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                loading && status == null -> "Reading SurfaceFlinger state…"
                                rootOk -> "Active algorithm: ${status?.activeLabel ?: "—"}"
                                else -> "Allow root in KernelSU, then refresh."
                            },
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            // ── Device info ──────────────────────────────────────────
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    InfoRow(
                        Icons.Rounded.Info,
                        "Prop",
                        status?.prop?.ifEmpty { "—" } ?: "—",
                        tip = "The property SurfaceFlinger reads when it starts.",
                    )
                    InfoRow(
                        Icons.Rounded.Build,
                        "SurfaceFlinger PID",
                        status?.sfPid?.ifEmpty { "—" } ?: "—",
                        tip = "The running SurfaceFlinger process. Changes whenever it restarts.",
                    )
                    InfoRow(
                        Icons.Rounded.Settings,
                        "On next boot",
                        status?.boot?.ifEmpty { "stock (no system.prop)" } ?: "—",
                        tip = "Pinned in this module's system.prop, so it is restored after every reboot.",
                    )
                    InfoRow(
                        Icons.Rounded.Info,
                        "Blur switch",
                        when (s?.blurOn) {
                            true -> "on"
                            false -> "off"
                            null -> "—"
                        },
                        tip = "Whether SurfaceFlinger renders blur at all " +
                            "(ro.surface_flinger.supports_background_blur).",
                    )
                }
            }

            // ── Algorithm ────────────────────────────────────────────
            Text(
                text = "Algorithm",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column {
                ALGOS.forEachIndexed { i, algo ->
                    val isSelected = selected == algo.id
                    Tip(algo.tip) {
                        Surface(
                            onClick = { if (!busy) selected = algo.id },
                            enabled = !busy,
                            shape = groupShape(i, ALGOS.size),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = algo.label,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { if (!busy) selected = algo.id },
                                    enabled = !busy,
                                )
                            }
                        }
                    }
                }
            }

            // ── Apply ────────────────────────────────────────────────
            Tip(
                "Writes the chosen algorithm to system.prop so it survives " +
                    "reboots, then restarts SurfaceFlinger to apply it now."
            ) {
                Surface(
                    onClick = { confirmApply = true },
                    enabled = applyEnabled,
                    shape = RoundedCornerShape(12.dp),
                    color = if (applyEnabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    contentColor = if (applyEnabled) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 18.dp),
                    ) {
                        Text(
                            text = if (busy) "Working…" else "Apply & restart SurfaceFlinger",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                busy -> "Restarting SurfaceFlinger…"
                                applyEnabled ->
                                    "The UI reloads like a soft reboot — screen black, " +
                                        "back to the lock screen." +
                                        if (s?.blurOn == false) " Also turns the blur switch on." else ""
                                else -> "Already active — pick a different algorithm."
                            },
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            message?.let {
                Text(
                    text = it,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // ── Restart SystemUI + launcher ──────────────────────────────
            Tip(
                "Kills SystemUI and the launcher (One UI Home) so the LSPosed " +
                    "hook applies without a reboot. The status bar, quick " +
                    "settings and home screen blink and come back."
            ) {
                Surface(
                    onClick = {
                        scope.launch {
                            busy = true
                            message = null
                            val ok = withContext(Dispatchers.IO) {
                                BlurRepo.restartHookedProcesses()
                            }
                            message = if (ok) {
                                "Restarting SystemUI + launcher — screens blink"
                            } else {
                                "Restart failed — root denied?"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy && rootOk,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 18.dp),
                    ) {
                        Text(
                            text = if (busy) "Working…" else "Restart SystemUI + launcher",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                busy -> "Killing SystemUI + launcher…"
                                !rootOk -> "Allow root in KernelSU first."
                                else -> "Applies the LSPosed hook — no reboot needed."
                            },
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            Text(
                text = "Requires root (KernelSU) · Controls SurfaceFlinger blur only",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
    }

    if (confirmApply) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("Restart SurfaceFlinger?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "The blur algorithm is applied by restarting SurfaceFlinger. " +
                            "Your UI will reload like a soft reboot — the screen goes " +
                            "black and comes back to the lock screen. Apps stay open, " +
                            "nothing is lost."
                    )
                    ConfirmRow("Active now", s?.activeLabel ?: "—")
                    ConfirmRow(
                        "Will become",
                        ALGOS.firstOrNull { it.id == selected }?.label ?: "—",
                    )
                    ConfirmRow(
                        "Blur switch",
                        when (s?.blurOn) {
                            true -> "on"
                            false -> "off → on"
                            null -> "—"
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmApply = false
                        val algo = selected ?: return@TextButton
                        scope.launch {
                            busy = true
                            message = null
                            val switchOk = withContext(Dispatchers.IO) { BlurRepo.ensureBlurSwitch() }
                            val ok = withContext(Dispatchers.IO) { BlurRepo.apply(algo) }
                            if (ok) {
                                val pinned = withContext(Dispatchers.IO) {
                                    BlurRepo.writePersist(algo)
                                }
                                delay(5000)
                                refresh(first = false)
                                message = (
                                    if (pinned) "Applied — status refreshed"
                                    else "Applied live, but pinning for next boot failed"
                                ) + if (switchOk) {
                                    ""
                                } else {
                                    " · resetprop unavailable — blur switch unchanged until next boot"
                                }
                            } else {
                                message = "setprop failed — root denied?"
                            }
                            busy = false
                        }
                    },
                ) { Text("Restart") }
            },
            dismissButton = {
                TextButton(onClick = { confirmApply = false }) { Text("Cancel") }
            },
        )
    }
}

/**
 * Reveals [text] on long-press or hover.
 *
 * material3 1.2.1 ships no `PlainTooltip` wrapper you call directly —
 * `TooltipBox`'s `tooltip` slot is a `CaretScope.() -> Unit`, and the styled
 * plain tooltip is an extension declared on that receiver, so it is invoked
 * bare inside the lambda.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tip(text: String, content: @Composable () -> Unit) {
    val state = rememberTooltipState()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(text) } },
        state = state,
    ) { content() }
}

@Composable
private fun ConfirmRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** The launcher mark: a soft disc fading into a solid core, read as "blurred". */
@Composable
private fun BlurGlyph(diameter: Dp, color: Color) {
    Canvas(Modifier.size(diameter)) {
        val r = this.size.minDimension / 2f
        drawCircle(color = color.copy(alpha = 0.35f), radius = r)
        drawCircle(color = color, radius = r * 0.5f)
    }
}

@Composable
private fun StatusTag(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = CircleShape,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun InfoRow(icon: ImageVector, title: String, value: String, tip: String) {
    Tip(tip) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp).size(20.dp),
            )
            Column {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = value,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
