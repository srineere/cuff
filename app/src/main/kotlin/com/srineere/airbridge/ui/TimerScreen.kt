package com.srineere.airbridge.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlarmOn
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.srineere.airbridge.BandTimer
import com.srineere.airbridge.TimerState
import kotlinx.coroutines.delay

/** The lengths offered as one tap. Anything else is "Set a time". */
private val PRESETS = listOf(1, 5, 10, 25)

/**
 * The timer: set it here, and the band buzzes at zero.
 *
 * Three states, one screen. Idle offers a length; running shows the ring
 * and what can be done to it; at zero it is a single Stop, because that is
 * the only thing anybody wants then.
 */
@Composable
internal fun TimerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by BandTimer.state(context).collectAsState()
    val timer = state ?: TimerState()

    // Each second while it counts, so the figure moves; nothing otherwise.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timer.running) {
        while (timer.running) {
            now = System.currentTimeMillis()
            delay(1_000L - now % 1_000L)
        }
        now = System.currentTimeMillis()
    }
    var asking by remember { mutableStateOf(false) }
    // Re-asked on each return, so coming back from Settings takes effect.
    val exact = remember(resumeTicks()) { BandTimer.exact(context) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(
            "Timer",
            subtitle = when {
                timer.ringing -> "time's up"
                timer.running -> "ends at ${BandTimer.clock(timer.endsAt)}"
                timer.paused -> "paused"
                else -> "the band buzzes at zero"
            },
            onBack = onBack,
        )

        TimerCard {
            when {
                timer.ringing -> {
                    Figure("0:00", "Buzzing your band")
                }
                timer.idle -> {
                    Figure(
                        BandTimer.figure(timer.totalMillis),
                        "ends at ${BandTimer.clock(now + timer.totalMillis)}",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PRESETS.forEach { minutes ->
                            Chip(
                                "$minutes min",
                                selected = timer.totalMillis == minutes * 60_000L,
                                modifier = Modifier.weight(1f),
                            ) { BandTimer.choose(context, minutes * 60_000L) }
                        }
                    }
                    Chip("Set a time…", selected = false, modifier = Modifier.fillMaxWidth()) {
                        asking = true
                    }
                }
                else -> {
                    Progress(timer, now)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Chip(if (timer.paused) "Resume" else "Pause", selected = false, modifier = Modifier.weight(1f)) {
                            if (timer.paused) BandTimer.resume(context) else BandTimer.pause(context)
                        }
                        Chip("+1 min", selected = false, modifier = Modifier.weight(1f)) {
                            BandTimer.addMinute(context)
                        }
                    }
                }
            }
        }

        SectionHeader("When time's up")
        SettingsRow(
            title = "How it buzzes",
            subtitle = if (timer.ringUntilStopped) "Rings until stopped · up to 1 min"
                else "Three pulses",
            icon = Icons.Outlined.Vibration,
            onClick = { BandTimer.setRingUntilStopped(context, !timer.ringUntilStopped) },
            trailing = {
                Text(
                    "Change",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
        SettingsRow(
            title = "Halfway buzz",
            subtitle = "One pulse at the midpoint",
            icon = Icons.Outlined.Timelapse,
            onClick = { BandTimer.setHalfway(context, !timer.halfway) },
            trailing = { RowSwitch(timer.halfway) { BandTimer.setHalfway(context, it) } },
        )

        Text(
            buildString {
                append("Stop it here or from the notification: the band can't be tapped to stop it. ")
                append("While it rings, other alerts wait until it stops.")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
        )

        // Only when it would be late. Doze holds an ordinary alarm back by
        // minutes with the screen off, which for a timer is the whole job.
        if (!exact && Build.VERSION.SDK_INT >= 31) {
            SettingsRow(
                title = "Allow Alarms & reminders",
                subtitle = "A backup, in case the phone closes Cuff while the timer runs",
                icon = Icons.Outlined.AlarmOn,
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            )
        }

        OutlinedButton(
            onClick = {
                when {
                    timer.idle -> BandTimer.start(context)
                    timer.ringing -> BandTimer.stop(context)
                    else -> BandTimer.cancel(context)
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp).height(52.dp),
        ) {
            Icon(
                if (timer.idle) Icons.Outlined.PlayArrow else Icons.Outlined.Close,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                when {
                    timer.idle -> "Start timer"
                    timer.ringing -> "Stop buzzing"
                    else -> "Cancel timer"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
    }

    if (asking) SetTimeDialog(
        onDismiss = { asking = false },
        onSet = { minutes -> asking = false; BandTimer.choose(context, minutes * 60_000L) },
    )
}

@Composable
private fun TimerCard(content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 20.dp),
        ) { content() }
    }
}

/** The big figure in the accent, and a line beside it. */
@Composable
private fun Figure(value: String, line: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            value,
            fontSize = 52.sp,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.displaySmall,
        )
        Spacer(Modifier.width(14.dp))
        Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What is left, as a ring that empties, with the figure in its middle. */
@Composable
private fun Progress(timer: TimerState, now: Long) {
    val left = timer.left(now)
    val fraction = if (timer.totalMillis > 0) (left.toFloat() / timer.totalMillis).coerceIn(0f, 1f) else 0f
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val accent = MaterialTheme.colorScheme.primary
    val spoken = "${BandTimer.figure(left)} left of ${BandTimer.figure(timer.totalMillis)}"
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(200.dp).semantics { contentDescription = spoken },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            val arc = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            drawArc(accent, -90f, 360f * fraction, false, Offset(inset, inset), arc,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(BandTimer.figure(left), fontSize = 48.sp, color = accent,
                style = MaterialTheme.typography.displaySmall)
            Text("of ${BandTimer.figure(timer.totalMillis)}", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A pill: filled with the accent when chosen, an outline otherwise. */
@Composable
private fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.height(42.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SetTimeDialog(onDismiss: () -> Unit, onSet: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val minutes = text.toIntOrNull()?.takeIf { it in 1..600 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set a time") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter(Char::isDigit).take(3) },
                label = { Text("Minutes") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { minutes?.let(onSet) }, enabled = minutes != null) { Text("Set") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
