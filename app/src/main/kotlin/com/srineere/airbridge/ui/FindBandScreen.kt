package com.srineere.airbridge.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import com.srineere.airbridge.Band
import com.srineere.airbridge.BandTimer
import com.srineere.airbridge.band.bandResult
import com.srineere.airbridge.widget.BandStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** How long one search buzzes for, at most. */
private const val SEARCH_MILLIS = 3 * 60_000L
/** One burst: a few pulses, then a signal read, then again. */
private const val BURST_PULSES = 3
private const val BURST_MILLIS = 6_000L
/** Bars on the little chart: roughly the last half minute. */
private const val SAMPLES = 12
/** Codes that mean "not now" rather than "not here". */
private val TRANSIENT = setOf("BUSY", "CLOSED")

private enum class Phase { Looking, Buzzing, Away, Done }

/**
 * Find my band: make it buzz, then follow the signal to it.
 *
 * The buzz and the reading take turns. A held ring keeps the band's one
 * session busy for as long as it rings, so a signal read asked for during it
 * waits until it ends; short bursts with a read between them give a reading
 * every few seconds and a band that is buzzing most of the time.
 *
 * The signal is Bluetooth strength at this phone. It says warmer or colder,
 * not where: a wall or a body between the two weakens it as much as a few
 * metres do.
 */
@Composable
internal fun FindBandScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var phase by remember { mutableStateOf(Phase.Looking) }
    val samples = remember { mutableStateListOf<Int>() }
    var run by remember { mutableIntStateOf(0) }
    var endsAt by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(run) {
        phase = Phase.Looking
        samples.clear()
        endsAt = System.currentTimeMillis() + SEARCH_MILLIS
        var misses = 0
        while (System.currentTimeMillis() < endsAt) {
            val failed = ringOnce(context)
            if (failed != null) {
                // Busy with a notification, or the link turned over: wait a
                // beat and go again. Anything else is the band not there.
                if (failed in TRANSIENT && misses++ < 5) { delay(1_500L); continue }
                phase = if (samples.isEmpty()) Phase.Away else Phase.Done
                return@LaunchedEffect
            }
            misses = 0
            phase = Phase.Buzzing
            readRssi(context)?.let { rssi ->
                samples.add(rssi)
                if (samples.size > SAMPLES) samples.removeAt(0)
            }
        }
        phase = Phase.Done
    }
    // Once a second, for the "left" figure.
    LaunchedEffect(phase) {
        while (phase == Phase.Buzzing || phase == Phase.Looking) {
            now = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    // Leaving the screen ends the search; a buzz nobody is watching for is noise.
    DisposableEffect(Unit) { onDispose { Band.stopRing() } }

    fun stop() {
        Band.stopRing()
        endsAt = 0L
        phase = Phase.Done
    }

    val rssi = samples.lastOrNull()
    val seenAt = remember(phase) { BandStore.seenAt(context) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(
            "Find my band",
            subtitle = when (phase) {
                Phase.Looking -> "reaching the band…"
                Phase.Buzzing -> "buzzing · ${BandTimer.figure((endsAt - now).coerceAtLeast(0L))} left"
                Phase.Away -> "not near this phone"
                Phase.Done -> "stopped"
            },
            onBack = onBack,
        )

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 20.dp),
            ) {
                if (phase == Phase.Away) {
                    BigLine(
                        if (seenAt > 0) ago(seenAt, System.currentTimeMillis()).let { if (it == "now") "Just now" else it }
                        else "Never",
                        "Last seen",
                        if (seenAt > 0) "at ${BandTimer.clock(seenAt)}" else "No answer from it on this phone yet",
                    )
                    Text(
                        "Cuff couldn't reach the band. Bluetooth reaches about 10 m indoors, " +
                            "so it can only buzz once you're closer: walk to where it was last seen and look again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    BigLine(
                        rssi?.let(::nearness) ?: "…",
                        trend(samples),
                        rssi?.let { r ->
                            val first = samples.firstOrNull()
                            if (first != null && samples.size > 1) "$r dBm · from $first" else "$r dBm"
                        } ?: "Reading the signal",
                    )
                    SignalBar(rssi)
                    Text(
                        "Bluetooth signal, read between buzzes. Walls and your body weaken it, " +
                            "so follow the trend, not the number.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (phase != Phase.Away && samples.size > 1) {
            SectionHeader("The last half minute")
            History(samples)
        }

        OutlinedButton(
            onClick = { if (phase == Phase.Buzzing || phase == Phase.Looking) stop() else run++ },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp).height(52.dp),
        ) {
            val searching = phase == Phase.Buzzing || phase == Phase.Looking
            Icon(
                if (searching) Icons.Outlined.Check else Icons.Outlined.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                when (phase) {
                    Phase.Looking, Phase.Buzzing -> "Found it · stop buzzing"
                    Phase.Away -> "Look again"
                    Phase.Done -> "Buzz again"
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun BigLine(value: String, label: String, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(value, fontSize = 44.sp, color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The Readiness bar's shape: a track, a filled run, and a dot at its end. */
@Composable
private fun SignalBar(rssi: Int?) {
    val fraction = rssi?.let(::closeness) ?: 0f
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = MaterialTheme.colorScheme.primaryContainer
    val dot = MaterialTheme.colorScheme.primary
    Column(Modifier.semantics { contentDescription = "Signal ${(fraction * 100).toInt()} percent of the way to here" }) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.CenterStart) {
            val width = maxWidth
            Box(Modifier.fillMaxWidth().height(14.dp).background(track, CircleShape))
            Box(Modifier.width(width * fraction).height(14.dp).background(fill, CircleShape))
            if (rssi != null) {
                Box(Modifier.offset(x = (width * fraction - 10.dp).coerceAtLeast(0.dp)).size(20.dp).background(dot, CircleShape))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("far", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text("here", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One bar per reading, the newest in the accent. */
@Composable
private fun History(samples: List<Int>) {
    val bar = MaterialTheme.colorScheme.surfaceContainerHighest
    val accent = MaterialTheme.colorScheme.primary
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 20.dp)
            .semantics { contentDescription = "Signal over the last readings: ${trend(samples).lowercase()}" },
    ) {
        val shown = samples.takeLast(SAMPLES)
        repeat(SAMPLES - shown.size) { Spacer(Modifier.weight(1f)) }
        shown.forEachIndexed { i, rssi ->
            Box(
                Modifier.weight(1f)
                    .fillMaxHeight(closeness(rssi).coerceAtLeast(0.08f))
                    .background(if (i == shown.lastIndex) accent else bar, RoundedCornerShape(4.dp)),
            )
        }
    }
}

/** -95 dBm is as far as a reading gets; -45 is on the table beside the phone. */
internal fun closeness(rssi: Int): Float = ((rssi + 95) / 50f).coerceIn(0f, 1f)

/** A proximity word, the same breakpoints the Device tab's signal uses. */
internal fun nearness(rssi: Int): String = when {
    rssi >= -60 -> "Close"
    rssi >= -80 -> "Near"
    else -> "Far"
}

/**
 * Warmer or colder, from the last readings against the ones before. Two
 * apiece, because one reading on its own jumps by several dBm standing still.
 */
internal fun trend(samples: List<Int>): String {
    if (samples.size < 4) return "Getting a reading"
    val recent = samples.takeLast(2).average()
    val before = samples.dropLast(2).takeLast(2).average()
    return when {
        recent - before >= 3 -> "Getting warmer"
        before - recent >= 3 -> "Getting colder"
        else -> "Holding steady"
    }
}

/** One burst. Null when it rang; the error code when it did not. */
private suspend fun ringOnce(context: Context): String? = suspendCancellableCoroutine { done ->
    Band.ring(context, BURST_MILLIS, BURST_PULSES, bandResult(
        onSuccess = { if (done.isActive) done.resume(null) },
        onError = { code, _ -> if (done.isActive) done.resume(code) },
    ))
    done.invokeOnCancellation { Band.stopRing() }
}

private suspend fun readRssi(context: Context): Int? = suspendCancellableCoroutine { done ->
    Band.readSignal(context, bandResult(
        onSuccess = { reading -> if (done.isActive) done.resume((reading as? Map<*, *>)?.get("rssi") as? Int) },
        onError = { _, _ -> if (done.isActive) done.resume(null) },
    ))
}
