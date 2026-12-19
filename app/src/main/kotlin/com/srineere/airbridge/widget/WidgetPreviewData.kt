package com.srineere.airbridge.widget

import kotlin.math.roundToInt
import com.srineere.airbridge.health.Tile
import com.srineere.airbridge.health.FitnessProfile
import com.srineere.airbridge.health.Readiness
import com.srineere.airbridge.health.Sex
import com.srineere.airbridge.health.TileColour
import com.srineere.airbridge.health.readinessOf
import com.srineere.airbridge.ui.asHoursMinutes
import com.srineere.airbridge.ui.sampleGoals
import com.srineere.airbridge.ui.sampleHealthData

/**
 * A band face reduced to the same shape a tile's is.
 *
 * So that the catalogue can draw one preview composable for both. The
 * widgets themselves still draw band faces by hand -- they have states a
 * [Face] has no room for, like a charge that has gone stale -- but a
 * thumbnail needs a kicker, a figure and a line, which is exactly this.
 */
internal fun bandFace(face: BandFace, band: BandFacts, now: Long): Face {
    val charge = band.chargeWord()
    return when (face) {
        BandFace.Everything -> Face(
            kicker = "Last buzz",
            figure = if (band.lastBuzzAt == 0L) "Nothing yet" else band.lastBuzzWho ?: "Buzz",
            sub = stateWordFor(band, now) + " · battery " + charge.lowercase(),
        )
        BandFace.Battery -> Face(
            kicker = "Battery",
            figure = charge,
            sub = band.chargeLine(now),
            meter = band.chargeMeter(),
        )
        BandFace.Relay -> Face(
            kicker = "Relay",
            figure = stateWordFor(band, now),
            sub = if (band.quietEnabled) "quiet from " + clock(band.quietStartMinute) else "no quiet hours",
        )
        BandFace.Buzzes -> Face(
            kicker = "Today",
            figure = "${band.buzzesToday}",
            sub = if (band.buzzesToday == 1) "buzz" else "buzzes",
        )
    }
}

private fun stateWordFor(band: BandFacts, now: Long): String = when (band.state(now)) {
    BandState.Relaying -> "Relaying"
    BandState.Quiet -> "Quiet"
    BandState.Paused -> "Paused"
    BandState.Off -> "Not relaying"
}

/**
 * A made-up person's readings, for the catalogue.
 *
 * The same sample the tile editor draws, and for the same reason: a
 * catalogue is about what a widget *is*, and a column of dashes on a phone
 * that has not synced yet says nothing about that. It also means the screen
 * costs no Health Connect read to open.
 *
 * [tiles] is the one real thing passed in, because the colours are the
 * person's own -- a preview in somebody else's mint would be a preview of
 * somebody else's widget.
 */
internal fun sampleWidgetSnapshot(tiles: List<Tile>): WidgetSnapshot {
    val health = sampleHealthData()
    return WidgetSnapshot(
        health = health,
        band = SAMPLE_BAND,
        goals = sampleGoals,
        tiles = tiles,
        showTrends = true,
        // Worked out here rather than read: the catalogue draws a made-up
        // person, and asking the preferences for this one's readiness
        // would hand it the reader's own figure or, far more often, none.
        readiness = readinessOf(health.snapshot),
        profile = SAMPLE_PROFILE,
        days = Readiness.WINDOW_DAYS,
        readAt = System.currentTimeMillis(),
    )
}

/**
 * The made-up person's own row in the table.
 *
 * Needed because a fitness age without one is a blank card, and a blank
 * card in a catalogue says the widget is broken rather than that it is
 * waiting on an answer the reader has not given yet.
 */
private val SAMPLE_PROFILE = FitnessProfile(
    birthYear = java.time.LocalDate.now().year - 31,
    sex = Sex.Male,
)

private val SAMPLE_BAND = BandFacts(
    battery = 72,
    batteryAt = System.currentTimeMillis() - 2 * 60 * 60 * 1000,
    relaying = true,
    quietEnabled = true,
    quietStartMinute = 22 * 60,
    quietEndMinute = 7 * 60,
    lastBuzzAt = System.currentTimeMillis() - 2 * 60 * 1000,
    lastBuzzWho = "Priya",
    lastBuzzWasCall = true,
    buzzesToday = 14,
    // Made-up rows, like every other figure here, and one of them failed
    // on purpose: the catalogue should show what a failed line looks like
    // before somebody puts the widget on a home screen, not the first
    // time their band is out of range.
    recent = listOf(
        BuzzRow("Priya", System.currentTimeMillis() - 2 * 60 * 1000, arrived = true),
        BuzzRow("Messages", System.currentTimeMillis() - 26 * 60 * 1000, arrived = true),
        BuzzRow("Messages", System.currentTimeMillis() - 27 * 60 * 1000, arrived = false),
        BuzzRow("Step goal", System.currentTimeMillis() - 94 * 60 * 1000, arrived = true),
        BuzzRow("Hourly nudge", System.currentTimeMillis() - 154 * 60 * 1000, arrived = true),
        BuzzRow("Calendar", System.currentTimeMillis() - 221 * 60 * 1000, arrived = true),
    ),
)

/** The colour a design is drawn in, for a preview that has no widget yet. */
internal fun WidgetSnapshot.colourFor(design: WidgetDesign): TileColour = when (design) {
    is WidgetDesign.OfTile -> colourFor(design.kind)
    is WidgetDesign.OfBand -> TileColour.Accent
    is WidgetDesign.OfRings -> when (design.face) {
        RingFace.Arcs -> TileColour.Steps
        RingFace.Summary, RingFace.Trends -> TileColour.Slate
    }
    is WidgetDesign.OfDials -> TileColour.Sleep
    is WidgetDesign.OfType -> design.face.colour
}

/** The reading a design shows, whichever half of the app it comes from. */
internal fun faceOf(design: WidgetDesign, snapshot: WidgetSnapshot, now: Long): Face? = when (design) {
    is WidgetDesign.OfTile -> faceFor(design.kind, snapshot)
    is WidgetDesign.OfBand -> bandFace(design.face, snapshot.band, now)
    is WidgetDesign.OfRings -> ringsFace(design.face, snapshot)
    is WidgetDesign.OfDials -> dialsFace(design.face, snapshot)
    // The reading with its chart taken away, which is the whole style.
    is WidgetDesign.OfType -> typeFaceOf(design.face, snapshot, now)?.let {
        Face(kicker = design.face.word, figure = it.figure, sub = it.sub)
    }
}


/** A dials face as a [Face], for the thumbnail. */
private fun dialsFace(face: DialFace, snapshot: WidgetSnapshot): Face? = when (face) {
    DialFace.Score -> sleepDial(snapshot.health)?.let {
        Face(kicker = "Sleep", figure = "", sub = "", chart = Chart.Dials(listOf(it)))
    }
    DialFace.Three -> dialsOf(snapshot.health, snapshot.goals).takeIf { it.isNotEmpty() }?.let {
        Face(kicker = "Today", figure = "", sub = "", chart = Chart.Dials(it))
    }

    DialFace.Overview -> nightScores(snapshot.health).takeIf { it.isNotEmpty() }?.let {
        Face(
            kicker = "Seven nights",
            figure = "",
            sub = "",
            chart = Chart.Bars(it, ceiling = 100f, highlightLast = false),
        )
    }
}

/**
 * A rings face as a [Face], for the thumbnail.
 *
 * The arcs face has three readings and no single figure, so its figure is
 * empty and the preview gives the whole card to the arcs -- which is what
 * the Square widget does too.
 */
private fun ringsFace(face: RingFace, snapshot: WidgetSnapshot): Face? = when (face) {
    RingFace.Arcs -> ringsOf(snapshot.health, snapshot.goals)
        .takeIf { it.isNotEmpty() }
        ?.let { rings ->
            Face(
                kicker = "Today",
                figure = "",
                sub = rings.joinToString(" · ") { it.label.lowercase() },
                chart = Chart.Arcs(rings.map { it.fraction to it.colour }),
            )
        }
    // The thumbnail keeps the names and the figures and drops the
    // sparklines and rails, which at 78dp would be three grey smudges.
    RingFace.Summary -> summaryRows(snapshot.health, snapshot.goals, snapshot.readiness)
        .takeIf { it.isNotEmpty() }
        ?.let { rows ->
            Face(
                kicker = "Summary",
                figure = "",
                sub = "",
                chart = Chart.Rows(
                    rows.map { Triple(it.label, it.figure, it.colour) },
                ),
            )
        }
    RingFace.Trends -> trendRows(snapshot.health, snapshot.readiness)
        .takeIf { it.isNotEmpty() }
        ?.let { rows ->
            Face(
                kicker = "Trends",
                figure = "",
                sub = "",
                chart = Chart.Rows(
                    rows.take(3).map { Triple(it.label, it.phrase, it.colour) },
                ),
            )
        }
}
