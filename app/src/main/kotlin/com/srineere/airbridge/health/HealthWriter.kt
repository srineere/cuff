package com.srineere.airbridge.health

import android.content.Context
import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Which meal an entry belongs to, in Health Connect's own terms. */
/**
 * A day's entries, in the order a day is eaten, and then everything else.
 *
 * The last group is the whole point. Health Connect's meal type is optional
 * and plenty of writers leave it unset; grouped by the four meals alone,
 * those entries matched nothing and vanished from the screen while the
 * day's total went on counting them -- a day whose rows did not add up to
 * its own figure. This app always sets a meal, so it took a foreign writer
 * to show it.
 *
 * Empty groups are kept here and dropped by the caller, so this function
 * has one job and the invariant worth testing is plain: every entry comes
 * out exactly once.
 */
fun mealGroups(entries: List<FoodEntry>): List<Pair<String, List<FoodEntry>>> =
    Meal.entries.map { meal -> meal.label to entries.filter { it.mealType == meal.type } } +
        ("Other" to entries.filterNot { entry -> Meal.entries.any { it.type == entry.mealType } })

enum class Meal(val label: String, val type: Int) {
    Breakfast("Breakfast", MealType.MEAL_TYPE_BREAKFAST),
    Lunch("Lunch", MealType.MEAL_TYPE_LUNCH),
    Dinner("Dinner", MealType.MEAL_TYPE_DINNER),
    Snack("Snack", MealType.MEAL_TYPE_SNACK),
    ;

    companion object {
        /**
         * The meal this hour usually is, so the common case needs no tap.
         * A guess the person can override, not a rule.
         */
        fun at(hour: Int): Meal = when (hour) {
            in 4..10 -> Breakfast
            in 11..15 -> Lunch
            in 16..21 -> Dinner
            else -> Snack
        }
    }
}

/** What a food entry failed on, in words a screen can show. */
sealed interface LogResult {
    data object Saved : LogResult
    data class Refused(val why: String) : LogResult
}

/**
 * The only thing CUFF writes.
 *
 * Everything else on the Health tab is read, and that asymmetry is the point:
 * a relay that quietly wrote to your health record would be a different kind
 * of app. So the write is one record type, one call, and it goes in exactly
 * as typed — no estimating a calorie figure from macros, no filling a blank
 * field with an average.
 */
object HealthWriter {

    suspend fun logFood(
        context: Context,
        name: String,
        kcal: Double?,
        protein: Double?,
        carbs: Double?,
        fat: Double?,
        meal: Meal,
        at: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): LogResult {
        if (kcal == null && protein == null && carbs == null && fat == null) {
            return LogResult.Refused("Nothing to save: an entry needs at least a figure.")
        }
        val client = HealthConnect.clientOrNull(context)
            ?: return LogResult.Refused("Health Connect is not available on this phone.")
        val granted = HealthConnect.granted(client)
        if (HealthPermission.getWritePermission(NutritionRecord::class) !in granted) {
            return LogResult.Refused(
                "CUFF is not allowed to write food yet. Allow it in Health Connect.",
            )
        }
        // Built inside the catch. A record constructor that rejects its own
        // arguments is a refusal like any other, and letting one reach the
        // top of the main thread took the whole app down the first time
        // anybody pressed Save.
        val record = runCatching {
            record(name, kcal, protein, carbs, fat, meal.type, at, zone, Metadata.manualEntry())
        }.getOrElse { error ->
            Log.w("AirBridge", "Could not build food entry", error)
            return LogResult.Refused(
                "Health Connect would not take the entry: ${error.message ?: "no reason given"}.",
            )
        }
        return runCatching { client.insertRecords(listOf(record)) }
            .fold(
                onSuccess = { LogResult.Saved },
                onFailure = { error ->
                    Log.w("AirBridge", "Could not write food entry", error)
                    LogResult.Refused(
                        "Health Connect refused the entry: ${error.message ?: "no reason given"}.",
                    )
                },
            )
    }

    /**
     * Moves one of this app's entries to another time, in place.
     *
     * An update rather than a delete and a save: the record keeps its id, so
     * anything that has already read it -- Google Health, an export -- sees
     * the same meal at a new time rather than one meal vanishing and another
     * appearing. Health Connect allows an update only to the app that wrote
     * the record, which is why the food log offers this on Cuff's own rows
     * and nowhere else.
     *
     * The record is read back first and rebuilt from what it holds, not from
     * the row on screen. Cuff writes exactly the fields [record] takes, so
     * the rebuild loses nothing; the meal is kept as it was, because the
     * meal is something the person said and the clock is not a correction
     * of it.
     */
    suspend fun moveFood(
        context: Context,
        id: String,
        at: Instant,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now(),
    ): LogResult {
        if (at.isAfter(now)) return LogResult.Refused(NOT_YET)
        val client = HealthConnect.clientOrNull(context)
            ?: return LogResult.Refused("Health Connect is not available on this phone.")
        val granted = HealthConnect.granted(client)
        if (HealthPermission.getWritePermission(NutritionRecord::class) !in granted) {
            return LogResult.Refused(
                "CUFF is not allowed to change food entries. Allow it in Health Connect.",
            )
        }
        return runCatching {
            val old = client.readRecord(NutritionRecord::class, id).record
            if (old.metadata.dataOrigin.packageName != context.packageName) {
                return LogResult.Refused(
                    "Only the app that wrote an entry can change it, so this one " +
                        "has to be moved from that app.",
                )
            }
            val moved = record(
                name = old.name ?: "",
                kcal = old.energy?.inKilocalories,
                protein = old.protein?.inGrams,
                carbs = old.totalCarbohydrate?.inGrams,
                fat = old.totalFat?.inGrams,
                mealType = old.mealType,
                at = at,
                zone = zone,
                metadata = Metadata.manualEntryWithId(old.metadata.id),
            )
            client.updateRecords(listOf(moved))
        }.fold(
            onSuccess = { LogResult.Saved },
            onFailure = { error ->
                Log.w("AirBridge", "Could not move food entry", error)
                LogResult.Refused(
                    "Health Connect would not move it: ${error.message ?: "no reason given"}.",
                )
            },
        )
    }

    /**
     * The one shape a food record is built in, for a save and a move alike,
     * so the two cannot drift into writing different things.
     */
    private fun record(
        name: String,
        kcal: Double?,
        protein: Double?,
        carbs: Double?,
        fat: Double?,
        mealType: Int,
        at: Instant,
        zone: ZoneId,
        metadata: Metadata,
    ): NutritionRecord {
        val (start, end) = span(at, zone)
        val offset = zone.rules.getOffset(start)
        return NutritionRecord(
            startTime = start,
            startZoneOffset = offset,
            endTime = end,
            endZoneOffset = offset,
            energy = kcal?.let { Energy.kilocalories(it) },
            protein = protein?.let { Mass.grams(it) },
            totalCarbohydrate = carbs?.let { Mass.grams(it) },
            totalFat = fat?.let { Mass.grams(it) },
            mealType = mealType,
            name = name.trim().takeIf { it.isNotEmpty() },
            // Typed here, by hand, and the record says so: a reader can tell
            // this apart from something a scale or a band measured.
            metadata = metadata,
        )
    }

    /**
     * The moment a picked day and clock name, or null when that moment has
     * not happened yet.
     *
     * A food log is a record of what was eaten, and an entry at eight
     * tonight written at noon is a plan, not a record -- it would sit in
     * today's total all afternoon. The minute itself is allowed: picking the
     * clock as it reads now is the ordinary case, and the picker has no
     * seconds to be ahead by.
     *
     * A clock that does not exist that day -- the hour skipped when the
     * clocks go forward -- lands on the far side of the gap, which is what
     * `atZone` does and what a person setting 02:30 that night meant.
     */
    fun eatenAt(
        day: LocalDate,
        clock: LocalTime,
        zone: ZoneId = ZoneId.systemDefault(),
        now: Instant = Instant.now(),
    ): Instant? {
        val at = day.atTime(clock).atZone(zone).toInstant()
        val thisMinute = now.atZone(zone).withSecond(0).withNano(0).toInstant()
        return at.takeUnless { it.isAfter(thisMinute) }
    }

    /** What a time in the future is told. */
    const val NOT_YET = "That time has not happened yet. A food log records what was eaten."

    /**
     * Takes an entry back out.
     *
     * Counted as writing by Health Connect, so it needs no permission the
     * save did not already need. It deletes whatever wrote the record, not
     * only our own: the log shows the day as Health Connect holds it, and a
     * list you can see but not correct is worse than no list.
     */
    suspend fun deleteFood(context: Context, id: String): LogResult {
        val client = HealthConnect.clientOrNull(context)
            ?: return LogResult.Refused("Health Connect is not available on this phone.")
        val granted = HealthConnect.granted(client)
        if (HealthPermission.getWritePermission(NutritionRecord::class) !in granted) {
            return LogResult.Refused(
                "CUFF is not allowed to change food entries. Allow it in Health Connect.",
            )
        }
        return runCatching {
            client.deleteRecords(NutritionRecord::class, listOf(id), emptyList())
        }.fold(
            onSuccess = { LogResult.Saved },
            onFailure = { error ->
                Log.w("AirBridge", "Could not delete food entry", error)
                LogResult.Refused(
                    // The likeliest reason by far, and one no error message
                    // says plainly: Health Connect lets an app delete only
                    // what it wrote itself.
                    "Health Connect would not delete it. An app can only delete " +
                        "entries it wrote itself, so this one has to go from the " +
                        "app that logged it.",
                )
            },
        )
    }

    /**
     * The second a meal occupies.
     *
     * Health Connect requires a nutrition record to start strictly before it
     * ends, so a thing eaten cannot be an instant however much it would like
     * to be -- passing the same time twice threw before the insert was even
     * attempted. One second is the smallest span that satisfies it and the
     * least invented duration available.
     *
     * The second never crosses midnight. A meal at 23:59:59 would otherwise
     * end on the following day and be counted in two days' aggregates, so
     * such a meal is logged as the last second of its own day instead.
     */
    internal fun span(at: Instant, zone: ZoneId): Pair<Instant, Instant> {
        val end = at.plusSeconds(1)
        val sameDay = at.atZone(zone).toLocalDate() == end.atZone(zone).toLocalDate()
        return if (sameDay) at to end else at.minusSeconds(1) to at
    }

    /**
     * Whether the macros typed agree with the calories typed.
     *
     * Four, four and nine per gram — the Atwater factors every label uses.
     * When the two disagree the screen says so and keeps both: the person
     * read them off a packet, and silently replacing one with the other
     * would be the app deciding which of their numbers was the lie.
     */
    fun macroEnergy(protein: Double?, carbs: Double?, fat: Double?): Double? {
        if (protein == null && carbs == null && fat == null) return null
        return (protein ?: 0.0) * 4 + (carbs ?: 0.0) * 4 + (fat ?: 0.0) * 9
    }

    /** True when the two figures are close enough not to be worth mentioning. */
    fun agrees(kcal: Double?, fromMacros: Double?): Boolean {
        if (kcal == null || fromMacros == null) return true
        val gap = kotlin.math.abs(kcal - fromMacros)
        return gap <= kcal * TOLERANCE || gap <= 25
    }

    /** A tenth out is rounding on a packet; a third out is a different meal. */
    private const val TOLERANCE = 0.1
}
