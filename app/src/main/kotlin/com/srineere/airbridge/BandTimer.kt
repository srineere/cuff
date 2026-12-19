package com.srineere.airbridge

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.srineere.airbridge.band.bandResult
import com.srineere.airbridge.widget.ROUTE_EXTRA
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.DateFormat
import java.util.Date

/**
 * One countdown, and where it stands.
 *
 * Wall-clock times rather than a ticking count, so that nothing has to run
 * for it to stay right: the phone can sleep, the process can die, and the
 * figure read back afterwards is still the true one.
 */
internal data class TimerState(
    /** The length last chosen. Kept while idle, so Start starts that again. */
    val totalMillis: Long = DEFAULT_MILLIS,
    /** When it reaches zero; 0 unless it is counting down. */
    val endsAt: Long = 0L,
    /** What was left when it was paused; 0 unless it is paused. */
    val leftWhenPaused: Long = 0L,
    val halfway: Boolean = false,
    /** True rings until stopped, up to [RING_MILLIS]; false is three pulses. */
    val ringUntilStopped: Boolean = true,
    /** The band is ringing because this reached zero. */
    val ringing: Boolean = false,
) {
    val running: Boolean get() = endsAt > 0L
    val paused: Boolean get() = !running && leftWhenPaused > 0L
    val idle: Boolean get() = !running && !paused && !ringing

    fun left(now: Long): Long = when {
        running -> (endsAt - now).coerceAtLeast(0L)
        paused -> leftWhenPaused
        else -> totalMillis
    }

    companion object {
        const val DEFAULT_MILLIS = 10 * 60_000L
    }
}

/**
 * The timer: counts on the phone, rings on the band.
 *
 * The band has no clock this app can set and no way to be told "in ten
 * minutes", so the countdown is an alarm on the phone and the band hears
 * about it only at zero, as a ring. The ring goes through [Band], which
 * borrows the relay's link when the relay holds one, so a timer never opens
 * a second session against the relay's.
 *
 * Stop is always on the phone. The Air reports no taps, so there is nothing
 * on the wrist to press.
 */
internal object BandTimer {

    /** Bounded, as every ring is: a timer nobody stops must still end. */
    const val RING_MILLIS = 60_000L
    private const val PULSES = 3

    private const val TAG = "BandTimer"
    private const val PREFS = "band_timer"
    private const val CHANNEL_RUNNING = "band_timer"
    private const val CHANNEL_UP = "band_timer_up"
    private const val NOTE_RUNNING = 920
    private const val NOTE_UP = 921
    const val ROUTE = "timer"

    internal const val ACTION_END = "com.srineere.airbridge.timer.END"
    internal const val ACTION_HALF = "com.srineere.airbridge.timer.HALF"
    internal const val ACTION_STOP = "com.srineere.airbridge.timer.STOP"
    internal const val ACTION_PAUSE = "com.srineere.airbridge.timer.PAUSE"
    internal const val ACTION_RESUME = "com.srineere.airbridge.timer.RESUME"
    internal const val ACTION_ADD = "com.srineere.airbridge.timer.ADD"
    internal const val ACTION_CANCEL = "com.srineere.airbridge.timer.CANCEL"
    internal const val ACTION_WARM = "com.srineere.airbridge.timer.WARM"
    internal const val ACTION_PRIME = "com.srineere.airbridge.timer.PRIME"

    /**
     * How far ahead the Bluetooth connection is opened: a minute, or half
     * the timer when that is shorter. Measured on the Air, a cold ring took
     * about 5 s from the alarm to the first pulse: connecting ~0.7 s, the
     * secure handshake ~2 s, a strength read and the first pulse ~1.8 s.
     */
    private const val WARM_MILLIS = 60_000L

    /**
     * How far ahead the ring's session itself is opened. It then holds the
     * first pulse until zero. Only seconds, because a held session is the
     * band's only one: alerts that arrive meanwhile wait for it.
     */
    private const val PRIME_MILLIS = 6_000L

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    /** The [TimerState.endsAt] a ring is already waiting for, or 0. */
    private var primedFor = 0L
    /** Set when that waiting ring gave up before zero: the end then rings afresh. */
    private var primeFailed = false
    /** Which ring an answer belongs to; a stale one is ignored. */
    private var ringGen = 0
    /** The halfway pulse has played for this run. */
    private var halfDone = false
    /** The [TimerState.endsAt] the link was warmed for, or 0. */
    private var warmedFor = 0L

    private val flow = MutableStateFlow<TimerState?>(null)
    private var wakeLock: PowerManager.WakeLock? = null

    fun state(context: Context): StateFlow<TimerState?> {
        if (flow.value == null) flow.value = load(context)
        return flow
    }

    private fun current(context: Context): TimerState = flow.value ?: load(context)

    fun start(context: Context, millis: Long = current(context).totalMillis) {
        if (millis <= 0L) return
        val now = System.currentTimeMillis()
        save(context, current(context).copy(totalMillis = millis, endsAt = now + millis,
            leftWhenPaused = 0L, ringing = false))
        halfDone = false
        arm(context)
        // One pulse to say it has started: the wrist confirms what the phone
        // was just told, and it is the same buzz the halfway mark plays.
        Band.tap(context, bandResult())
    }

    fun pause(context: Context) {
        val now = System.currentTimeMillis()
        val state = current(context)
        if (!state.running) return
        save(context, state.copy(endsAt = 0L, leftWhenPaused = state.left(now).coerceAtLeast(1L)))
        arm(context)
    }

    fun resume(context: Context) {
        val state = current(context)
        if (!state.paused) return
        save(context, state.copy(endsAt = System.currentTimeMillis() + state.leftWhenPaused,
            leftWhenPaused = 0L))
        arm(context)
    }

    fun addMinute(context: Context) {
        val state = current(context)
        when {
            state.running -> save(context, state.copy(endsAt = state.endsAt + 60_000L,
                totalMillis = state.totalMillis + 60_000L))
            state.paused -> save(context, state.copy(leftWhenPaused = state.leftWhenPaused + 60_000L,
                totalMillis = state.totalMillis + 60_000L))
            else -> return
        }
        arm(context)
    }

    /** Back to idle, keeping the length so Start runs it again. */
    fun cancel(context: Context) {
        val state = current(context)
        if (state.ringing) Band.stopRing()
        save(context, state.copy(endsAt = 0L, leftWhenPaused = 0L, ringing = false))
        arm(context)
    }

    /** Stops the band ringing at zero. */
    fun stop(context: Context) = cancel(context)

    fun choose(context: Context, millis: Long) {
        val state = current(context)
        if (!state.idle || millis <= 0L) return
        save(context, state.copy(totalMillis = millis))
    }

    fun setHalfway(context: Context, on: Boolean) {
        save(context, current(context).copy(halfway = on))
        arm(context)
    }

    fun setRingUntilStopped(context: Context, on: Boolean) =
        save(context, current(context).copy(ringUntilStopped = on))

    /** From [TimerReceiver]. */
    internal fun onAction(context: Context, action: String?) {
        Log.i(TAG, "action $action")
        when (action) {
            ACTION_END -> onEnd(context)
            ACTION_HALF -> onHalf(context)
            ACTION_WARM -> warm(context)
            ACTION_PRIME -> onPrime(context)
            ACTION_STOP, ACTION_CANCEL -> cancel(context)
            ACTION_PAUSE -> pause(context)
            ACTION_RESUME -> resume(context)
            ACTION_ADD -> addMinute(context)
        }
    }

    private fun onEnd(context: Context) {
        val state = current(context)
        val now = System.currentTimeMillis()
        // An alarm the platform delivered late is still this timer's end; one
        // delivered for a timer since paused, extended or cancelled is not.
        if (!state.running || state.endsAt - now > EARLY_MILLIS) {
            arm(context)
            return
        }
        // Already waiting on the band, session open, for exactly this moment.
        val primed = primedFor == state.endsAt && !primeFailed
        Log.i(TAG, "end late=${now - state.endsAt}ms primed=$primed")
        save(context, state.copy(endsAt = 0L, leftWhenPaused = 0L, ringing = true))
        if (!primed) {
            primedFor = 0L
            primeFailed = false
        }
        arm(context)
        if (!primed) startRing(context, state, startAt = null)
    }

    /**
     * A few seconds before zero: open the ring now and let it hold its first
     * pulse until zero. Also posts the end itself, so the screen and the
     * notification turn over on time even when the end alarm is late.
     */
    private fun onPrime(context: Context) {
        val state = current(context)
        val now = System.currentTimeMillis()
        if (!state.running || primedFor == state.endsAt) return
        val left = state.endsAt - now
        if (left > PRIME_MILLIS + 5_000L) return
        primedFor = state.endsAt
        primeFailed = false
        Log.i(TAG, "prime ${left}ms ahead")
        startRing(context, state, startAt = state.endsAt)
        handler.postDelayed({ onEnd(context) }, left.coerceAtLeast(0L))
    }

    private fun startRing(context: Context, state: TimerState, startAt: Long?) {
        val gen = ++ringGen
        hold()
        Band.ring(
            context,
            maxMillis = RING_MILLIS,
            pulses = if (state.ringUntilStopped) null else PULSES,
            reply = bandResult(
                onSuccess = { ringEnded(context, gen, failed = null) },
                onError = { code, _ -> ringEnded(context, gen, failed = code) },
            ),
            startAt = startAt,
        )
    }

    private fun ringEnded(context: Context, gen: Int, failed: String?) {
        if (gen != ringGen) return
        val state = current(context)
        if (!state.ringing) {
            if (state.running && primedFor == state.endsAt) {
                if (failed == null && System.currentTimeMillis() >= primedFor) {
                    // It rang on time and finished before the end landed:
                    // the end is done, there is nothing to ring again.
                    primedFor = 0L
                    save(context, state.copy(endsAt = 0L, leftWhenPaused = 0L))
                    arm(context)
                } else {
                    // Gave up before zero, most likely the band out of reach
                    // for the moment. The end tries again from cold.
                    primeFailed = true
                }
            }
            release()
            return
        }
        primedFor = 0L
        finishRing(context, failed)
    }

    private fun finishRing(context: Context, failed: String?) {
        release()
        Band.warm(context, false)
        val state = current(context)
        if (!state.ringing) return
        save(context, state.copy(ringing = false))
        // The service goes first: letting it go puts the notifications back
        // to the state, which would take the "didn't answer" notice with it.
        TimerService.sync(context)
        if (failed == null) {
            runCatching { manager(context).cancel(NOTE_UP) }
        } else {
            Log.w(TAG, "ring failed $failed")
            // The phone is the only thing left that can say it, so it does.
            notifyUp(context, missed = true)
        }
    }

    private fun onHalf(context: Context) {
        val state = current(context)
        if (!state.running || !state.halfway || halfDone) return
        halfDone = true
        Band.tap(context, bandResult())
    }

    private fun warm(context: Context) {
        val state = current(context)
        if (!state.running || warmedFor == state.endsAt) return
        warmedFor = state.endsAt
        Band.warm(context, true)
    }

    /**
     * The clock, checked twice a second by [TimerService] while a timer runs.
     *
     * This is what keeps the timer on time. The alarms below are only a
     * backup: without the exact-alarm right Android batches them, and on the
     * phone this was built on a 1 min timer's end arrived 35 s late and its
     * halfway 22 s late. A foreground service holding the CPU awake is not
     * batched.
     */
    internal fun tick(context: Context) {
        val state = current(context)
        if (!state.running) return
        val now = System.currentTimeMillis()
        val half = state.endsAt - state.totalMillis / 2
        // A window, so switching halfway on after the midpoint does not
        // buzz at once for a moment already gone.
        if (state.halfway && now >= half && now < half + 5_000L) onHalf(context)
        if (now >= warmAt(state)) warm(context)
        if (now >= state.endsAt - PRIME_MILLIS) onPrime(context)
        if (now >= state.endsAt) onEnd(context)
    }

    /**
     * When to open the connection: a minute before zero, or halfway on a
     * short timer. Not on top of the halfway pulse, though. Warming and that
     * pulse each open a connection, and started together on a 1 min timer
     * they broke each other's handshake: the pulse landed 8 s late. So when
     * the two would meet, the warm-up waits 5 s past the pulse.
     */
    internal fun warmAt(state: TimerState): Long {
        val at = state.endsAt - minOf(WARM_MILLIS, state.totalMillis / 2)
        val half = state.endsAt - state.totalMillis / 2
        return if (state.halfway && at in (half - 5_000L)..(half + 5_000L)) half + 5_000L else at
    }

    /** Whether [TimerService] should be up: counting down, or ringing. */
    internal fun wantsService(context: Context): Boolean =
        current(context).let { it.running || it.ringing }

    /** The notification [TimerService] stands behind, with its id. */
    internal fun foregroundNote(context: Context): Pair<Int, Notification>? {
        val state = current(context)
        return when {
            state.ringing -> NOTE_UP to upNote(context, missed = false)
            state.running -> NOTE_RUNNING to runningNote(context, state)
            else -> null
        }
    }

    internal fun renotify(context: Context) = notifyState(context)

    // Arming -------------------------------------------------------------

    /** Brings the alarms and the notification in line with the state. */
    private fun arm(context: Context) {
        val state = current(context)
        val alarms = context.getSystemService(AlarmManager::class.java)
        alarms?.cancel(alarmIntent(context, ACTION_END, 20))
        alarms?.cancel(alarmIntent(context, ACTION_HALF, 21))
        alarms?.cancel(alarmIntent(context, ACTION_WARM, 22))
        alarms?.cancel(alarmIntent(context, ACTION_PRIME, 23))
        // A ring waiting for an end that has since moved (paused, +1 min,
        // cancelled) is let go; the band is released at once.
        if (primedFor != 0L && !state.ringing && !(state.running && state.endsAt == primedFor)) {
            primedFor = 0L
            primeFailed = false
            ringGen++
            Band.stopRing()
            release()
        }
        if (!state.running && !state.ringing) {
            Band.warm(context, false)
            warmedFor = 0L
        }
        if (state.running && alarms != null) {
            val now = System.currentTimeMillis()
            set(context, alarms, state.endsAt, alarmIntent(context, ACTION_END, 20))
            val warmAt = warmAt(state)
            if (warmAt > now + 1_000L) set(context, alarms, warmAt, alarmIntent(context, ACTION_WARM, 22))
            else Band.warm(context, true)
            val primeAt = state.endsAt - PRIME_MILLIS
            if (primeAt > now + 500L) set(context, alarms, primeAt, alarmIntent(context, ACTION_PRIME, 23))
            val half = state.endsAt - state.totalMillis / 2
            if (state.halfway && half > System.currentTimeMillis() + 1_000L) {
                set(context, alarms, half, alarmIntent(context, ACTION_HALF, 21))
            }
        }
        notifyState(context)
        TimerService.sync(context)
    }

    /**
     * Exact when Android allows it, which the battery exemption the Device
     * tab asks for does. Without either right this falls back to an inexact
     * alarm, which Doze may hold back by minutes: the screen says so.
     */
    private fun set(context: Context, alarms: AlarmManager, at: Long, intent: PendingIntent) {
        val exact = canArmExactAlarm(
            Build.VERSION.SDK_INT,
            Build.VERSION.SDK_INT >= 31 && alarms.canScheduleExactAlarms(),
            CalendarRelayService.batteryExempt(context),
        )
        runCatching {
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }.onFailure {
            Log.w(TAG, "exact alarm refused", it)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    /** Whether the end will land on time; the screen warns when it may not. */
    fun exact(context: Context): Boolean {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
        return canArmExactAlarm(
            Build.VERSION.SDK_INT,
            Build.VERSION.SDK_INT >= 31 && alarms.canScheduleExactAlarms(),
            CalendarRelayService.batteryExempt(context),
        )
    }

    private fun alarmIntent(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, TimerReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    // Notifications --------------------------------------------------------

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    private fun channels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = manager(context)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RUNNING, "Timer", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_UP, "Timer finished", NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null); enableVibration(false) },
        )
    }

    private fun builder(context: Context, channel: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, channel)
        else @Suppress("DEPRECATION") Notification.Builder(context)

    private fun open(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 30,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ROUTE_EXTRA, ROUTE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, label: String, action: String, code: Int) =
        Notification.Action.Builder(
            null, label,
            PendingIntent.getBroadcast(
                context, code,
                Intent(context, TimerReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        ).build()

    private fun notifyState(context: Context) {
        val state = current(context)
        val manager = manager(context)
        if (!state.ringing) runCatching { manager.cancel(NOTE_UP) }
        when {
            state.ringing -> {
                runCatching { manager.cancel(NOTE_RUNNING) }
                notifyUp(context, missed = false)
            }
            state.running || state.paused ->
                runCatching { manager.notify(NOTE_RUNNING, runningNote(context, state)) }
            else -> runCatching { manager.cancel(NOTE_RUNNING) }
        }
    }

    private fun runningNote(context: Context, state: TimerState): Notification {
                channels(context)
                val b = builder(context, CHANNEL_RUNNING)
                    .setSmallIcon(R.drawable.ic_cuff_notification)
                    .setContentIntent(open(context))
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                if (Build.VERSION.SDK_INT >= 31) b.setCategory(Notification.CATEGORY_STOPWATCH)
                if (state.running) {
                    b.setContentTitle("Timer")
                        .setContentText("Ends at ${clock(state.endsAt)}")
                        .setWhen(state.endsAt)
                        .setShowWhen(true)
                        .setUsesChronometer(true)
                        .setChronometerCountDown(true)
                        .addAction(action(context, "Pause", ACTION_PAUSE, 31))
                        .addAction(action(context, "+1 min", ACTION_ADD, 32))
                        .addAction(action(context, "Cancel", ACTION_CANCEL, 33))
                } else {
                    b.setContentTitle("Timer paused")
                        .setContentText("${figure(state.leftWhenPaused)} left")
                        .setShowWhen(false)
                        .addAction(action(context, "Resume", ACTION_RESUME, 34))
                        .addAction(action(context, "Cancel", ACTION_CANCEL, 33))
                }
                return b.build()
    }

    private fun notifyUp(context: Context, missed: Boolean) {
        runCatching { manager(context).notify(NOTE_UP, upNote(context, missed)) }
    }

    private fun upNote(context: Context, missed: Boolean): Notification {
        channels(context)
        val b = builder(context, CHANNEL_UP)
            .setSmallIcon(R.drawable.ic_cuff_notification)
            .setContentIntent(open(context))
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentTitle("Time's up")
            .setContentText(
                if (missed) "The band didn't answer, so it didn't buzz."
                else "Buzzing your band",
            )
            .setAutoCancel(missed)
        if (!missed) b.setOngoing(true).addAction(action(context, "Stop", ACTION_STOP, 35))
        return b.build()
    }

    // Keeping awake while the band rings ------------------------------------

    private fun hold() {
        val context = appContext ?: return
        val lock = wakeLock ?: context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "air_bridge:Timer")
            .apply { setReferenceCounted(false) }
        wakeLock = lock
        lock.acquire(RING_MILLIS + 30_000L)
    }

    private fun release() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
    }

    // Storage -----------------------------------------------------------

    private var appContext: Context? = null

    private fun load(context: Context): TimerState {
        appContext = context.applicationContext
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return TimerState(
            totalMillis = p.getLong("total", TimerState.DEFAULT_MILLIS),
            endsAt = p.getLong("ends_at", 0L),
            leftWhenPaused = p.getLong("left", 0L),
            halfway = p.getBoolean("halfway", false),
            ringUntilStopped = p.getBoolean("until_stopped", true),
            // A ring does not survive the process, so neither does the flag.
            ringing = false,
        )
    }

    private fun save(context: Context, state: TimerState) {
        appContext = context.applicationContext
        flow.value = state
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong("total", state.totalMillis)
            .putLong("ends_at", state.endsAt)
            .putLong("left", state.leftWhenPaused)
            .putBoolean("halfway", state.halfway)
            .putBoolean("until_stopped", state.ringUntilStopped)
            .apply()
    }

    /** An alarm may arrive a touch early; within this it still counts. */
    private const val EARLY_MILLIS = 2_000L

    fun clock(atMillis: Long): String =
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))

    /** 6:42, or 1:05:00 past the hour. Rounded up, so it never reads 0:00 early. */
    fun figure(millis: Long): String {
        val total = (millis + 999L) / 1_000L
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/**
 * Where the timer's alarms and notification buttons land. Not exported.
 *
 * goAsync, held a few seconds, so the band has time to be reached before the
 * process is let go: the ring itself then runs under the timer's wake lock.
 */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        BandTimer.onAction(context.applicationContext, intent.action)
        Handler(Looper.getMainLooper()).postDelayed({ pending.finish() }, 8_000L)
    }
}

/**
 * Keeps a running timer on time.
 *
 * Up only while a timer counts down or rings, standing behind the timer's
 * own notification, so it costs nothing that is not already on screen. It
 * holds a partial wake lock and checks the clock twice a second through
 * [BandTimer.tick]: alarms without the exact-alarm right arrive tens of
 * seconds late, and a foreground service is the one way to be on time
 * without that right. Paused, the service goes and the alarms are cancelled.
 *
 * Connected-device type, because what it is waiting to do is reach the band.
 */
class TimerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private var shownId = 0
    private var ticking = false
    private val tick = object : Runnable {
        override fun run() {
            BandTimer.tick(this@TimerService)
            if (ticking) handler.postDelayed(this, 500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        instance = this
        if (!refresh()) { halt(); return START_NOT_STICKY }
        if (!ticking) {
            ticking = true
            handler.post(tick)
        }
        return START_NOT_STICKY
    }

    /** Shows whichever notification the timer is on now; false when it needs none. */
    internal fun refresh(): Boolean {
        val (id, note) = BandTimer.foregroundNote(this) ?: return false
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(id, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else startForeground(id, note)
        }.onFailure { Log.w("BandTimer", "could not enter the foreground", it) }.isSuccess
        if (!ok) return false
        if (shownId != 0 && shownId != id) {
            runCatching { getSystemService(NotificationManager::class.java).cancel(shownId) }
        }
        shownId = id
        // Long enough for the rest of the countdown and a full ring; renewed
        // on every change, so +1 min extends it.
        val left = BandTimer.state(this).value?.left(System.currentTimeMillis()) ?: 0L
        val held = lock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "air_bridge:TimerClock")
            .apply { setReferenceCounted(false) }
        lock = held
        held.acquire(left + BandTimer.RING_MILLIS + 60_000L)
        return true
    }

    internal fun halt() {
        ticking = false
        handler.removeCallbacks(tick)
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
        if (instance === this) instance = null
        // Detached, the last notification stays as it was; put the right one up.
        BandTimer.renotify(this)
    }

    override fun onDestroy() {
        ticking = false
        handler.removeCallbacks(tick)
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private var instance: TimerService? = null

        /** Brings the service in line with the timer: up while it runs or rings. */
        internal fun sync(context: Context) {
            val running = instance
            if (BandTimer.wantsService(context)) {
                if (running != null) {
                    if (!running.refresh()) running.halt()
                } else {
                    runCatching {
                        val intent = Intent(context, TimerService::class.java)
                        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                        else context.startService(intent)
                    }.onFailure { Log.w("BandTimer", "timer service refused; alarms only", it) }
                }
            } else running?.halt()
        }
    }
}
