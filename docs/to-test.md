# Changes waiting to be tested on the phone

A running list. Each change is built and unit-tested on the computer;
everything below still needs a walk on the device. Tick it off there,
then delete this file once it is empty.

## 1. Food log: choosing and changing when food was eaten

Files: `health/HealthWriter.kt` (`eatenAt`, `moveFood`, shared `record()`),
`ui/HealthLogFoodScreen.kt`, `ui/HealthFoodLogScreen.kt`,
`HealthWriterTest.kt`, `docs/HANDOVER.md` (The food log).

**Logging a new entry** (Nutrition › Log › Log › Type it):

- [ ] A **When** section above the meal shows Day = Today, Time = Now.
- [ ] Save without touching the time: the entry shows at the moment Save was
      pressed, not when the screen opened.
- [ ] Set Time to earlier today, e.g. 08:30. The meal changes to Breakfast
      on its own. The entry lands at 08:30 under Breakfast.
- [ ] Pick a meal by hand first, then change the time: the meal stays what
      you picked.
- [ ] Set a time later than now: the time turns red, a "has not happened yet"
      line appears, and Save is greyed out.
- [ ] Day: the date picker opens, and the time picker opens straight after.
      You can't pick a future date or anything older than the tab's window.
      Cancelling the time picker leaves a real time showing, not "Now".
- [ ] Log yesterday's dinner. Page the food log back one day: it's there at
      that time. Today's total doesn't include it.
- [ ] The "Today after this" card is hidden when the day isn't today.
- [ ] The time picker shows 12-hour or 24-hour to match the phone's setting.
- [ ] Choosing a recent or saved food still fills the form, and the When
      choice is kept.

**Changing an existing entry** (food log › tap a Cuff entry):

- [ ] The open row has a **Time** button between Save food and Delete.
- [ ] Change the time: the row moves to the new time, on the same day, and
      keeps its meal.
- [ ] In Google Health / Health Connect the same entry moved. It was not
      duplicated, and nothing vanished and came back.
- [ ] A time later than now on today's entry: the bottom of the screen says
      "has not happened yet", and nothing changes.
- [ ] An entry written by another app has no Time button. Its note reads
      "can change or delete it".

## 2. Three rings widget (Widgets › Rings › Three rings)

Files: `widget/WidgetRings.kt`, `WidgetRingsTest.kt`.

Fixed from reading the code; the phone was not connected:

- **Clipped third ring on 4 × 2.** Three rows plus two 8dp gaps needed more
  than the ~128dp a 150dp cell has inside its padding, so Sleep fell off the
  bottom. The gap is now 4dp on Wide.
- **"0 of N" steps after midnight.** A snapshot restored from yesterday has no
  step count, which was drawn as an empty ring. That ring is now left out
  until today is counted, which is what Three dials already did.
- **The Active ring emptied every Monday.** It counted from Monday, while the
  Activity screen counts the last 7 days. It now uses the same 7-day window,
  and its note says "7 days" instead of "this week".
- The catalogue line said "steps, sleep and burn"; the rings are steps,
  activity and sleep.

Check:

- [ ] Place it at 4 × 2: all three rows (Steps, Active, Sleep) are fully
      visible.
- [ ] 2 × 2 and 4 × 4 draw arcs too.
- [ ] Active matches the figure on Health › Activity (7 days).
- [ ] Steps shows today's count and the goal.
- [ ] **If it still "does not work", note what you actually see:** a blank
      card, "Can't load widget", "No goal has a reading behind it yet", or
      wrong figures. Each points to a different cause.

## 3. Declined calls keep buzzing

Files: `RelayAlertKind.kt` (`RelayRingWatch.afterRemoval`),
`CalendarRelayService.kt`, `CalendarNotificationListener.kt`,
`RelayCallRulesTest.kt`, `docs/HANDOVER.md` (Traps).

Cause: with the ringer on vibrate or silent, declining a call removes the
ringing notification. Cuff ignored that, because a locked phone does the same
when it swaps to the call screen. Cuff then waited for a missed-call
notification, which a declined call never posts, so the band buzzed for the
full ring time. Now, 1.5 s after the ringing notification goes, Cuff checks
whether the calling app still shows a call. No call means it was declined, and
the ring stops.

**First set calls back to Ring** (Alerts › Calls), undoing the two-pulse
workaround. Try each case with the phone on **vibrate** and again with the
**ringer on**:

- [ ] Decline from the heads-up while the phone is unlocked: the buzzing stops
      within about 2 s.
- [ ] Decline from the locked call screen: it stops within about 2 s.
- [ ] **Regression check:** phone locked and on vibrate, let it ring without
      touching it. It keeps buzzing through the call screen and stops at the
      missed call or the ring's maximum. It must not stop after 2 s.
- [ ] Answer: it stops (Recent says "Ring ended").
- [ ] Caller hangs up first: it stops.
- [ ] A WhatsApp call, declined: it stops.
- [ ] Two calls in a row from the same number: the second one rings again.

## 4. WhatsApp call messages buzzing after a call, and call delay

Files: `RelayAlertKind.kt` (`isCallEcho`, `callLike`),
`CalendarRelayService.kt`, `CalendarNotificationListener.kt`,
`RelayActivity.kt`, `ui/ActivityScreen.kt`, `RelayCallRulesTest.kt`.

What changed:
- For 20 s after a ring ends, nothing from the app that rang buzzes. For
  2 min, that app's missed-call or call notifications also don't buzz.
  Recent shows these as "Not buzzed · part of the call that just rang".
- A call goes to the front of the band queue instead of waiting behind a
  message buzz or a battery read.
- A ring still waiting in the queue when its call ends no longer starts
  afterwards. Recent shows it as "the call ended before the band was free".

Check:
- [ ] WhatsApp call, declined or missed: after the ring stops, no extra
      single buzzes for the chat's call entries or the missed-call notice.
- [ ] A real WhatsApp message from someone else ~1 min after a call still
      buzzes.
- [ ] Known trade-off: a real message from that app in the 20 s right after
      a call does not buzz.
- [ ] Delay: time from the phone starting to ring to the first buzz, for a
      phone call and for a WhatsApp call. Note roughly how many seconds. If
      it's still long, capture a log during one call (plug the phone in
      first):

```powershell
& "C:\Users\SRINEER\AppData\Local\Android\Sdk\platform-tools\adb.exe" logcat -s AirBridge FitbitAir
```

## 5. Silent under "How apps buzz"

Files: `ui/VibrationScreen.kt`.

"How apps buzz" (Alerts › Apps, at the top) is the default for every app, and
the settings store refuses a silent default. The picker still offered Silent,
so tapping it threw an error, which most likely crashes the app. Silent is now
left out of that one picker, and a line under it explains where it does work.

Check:
- [ ] Alerts › Apps › How apps buzz: no Silent row, and the new explanation
      shows under the patterns.
- [ ] Alerts › Apps › WhatsApp › Notifications → **Silent**: it can be picked,
      and WhatsApp messages no longer buzz.
- [ ] With that set, a WhatsApp call still rings (Calls is a separate row).

## 6. Stack widget: arrows covering the cards

Files: `widget/WidgetParts.kt` (`LocalArrowRoom`), `widget/WidgetType.kt`,
`widget/WidgetStack.kt`.

The arrows stay where they were, in the bottom corners. Inside a stack,
every card now leaves an extra 30dp clear along its bottom and lays out its
content above that. The card's colour still fills the whole cell, so the
arrows sit on blank card. Cards whose size depends on the space available
(row counts, ring size, charts measured from the card) adjust by themselves.
Single widgets outside a stack don't change.

Check, in a 4 × 2 stack and a 4 × 4 stack, page through every card:
- [ ] Nothing (figures, chart bars, the last row of Summary or Trends) sits
      under either arrow.
- [ ] Nothing is cut off at the bottom now that there's less room. If a card
      looks clipped, note which design and size: it means that face uses a
      fixed height that needs adjusting.
- [ ] The same designs placed as single widgets look exactly as before.
- [ ] The arrows still page, and tapping the middle still opens the card's
      screen.

## 7. Widgets going completely black (e.g. sleep, overnight)

Files: `res/layout/widget_placeholder.xml`, `res/drawable/widget_placeholder_background.xml`,
`res/values*/colors.xml`, `res/values/strings.xml`, `res/xml/widget_{row,square,strip,tall,wide}.xml`,
`CalendarRelayService.kt`, `widget/WidgetTiles.kt`.

I couldn't watch this happen, so these are the likely causes found in the code:
- **Black placeholder.** When the launcher rebuilds a widget before Cuff has
  drawn it (after a reboot, a launcher restart, or ColorOS freezing Cuff
  overnight), it shows the widget's placeholder layout. That was Glance's
  default: the launcher's background colour, which is black in dark mode,
  plus a small spinner. It's now a Cuff card that follows light and dark and
  says "Updating. Unlock or open Cuff if this stays."
- **Nothing redrew it until the 30-min refresh**, which doesn't run while the
  app is frozen. Widgets now redraw from saved data when you unlock (at most
  every 15 min) and when the phone switches between light and dark. That
  switch also fixes charts and rings drawn in the wrong mode. Both need the
  relay running.
- **The sleep widget overnight said "Nothing writes this to Health Connect
  yet".** Before morning it now says "Last night appears once the band syncs
  it".

Check:
- [ ] Leave widgets overnight with dark mode on. In the morning, none is
      black. At worst you see the "Updating" card, and it fills in within
      seconds of unlocking.
- [ ] Switch dark mode on and off: charts and rings change with the card
      within a few seconds.
- [ ] Sleep widget between midnight and waking shows the new line, not a
      blank card.
- [ ] Reboot the phone: widgets show the Cuff "Updating" card, never black,
      then fill in.
- [ ] If one still goes fully black, note which design and size, the time,
      and whether the relay was running.

## 8. Band firmware 67.20001.254.14: battery and signal

Files: `air/.../AirLink.kt`, `air/.../AirBatteryDecoder.kt` (`layout`),
`air/.../AirReadOnlyResources.kt`, `ui/DeviceScreen.kt`, `band/BandLink.kt`,
`band/AirBandLink.kt`, `Band.kt`, `app/src/debug/` (`BandProbeReceiver`),
`docs/HANDOVER.md` (Traps).

Measured on the phone: the update locked every resource the band used to let
Cuff read (4.01 Unauthorized), the battery included. Buzzing still works.
There's no other way to read the battery from the band.

Check:
- [ ] Device tab: signal strength shows.
- [ ] Device tab: Battery reads **Good** ("No low-battery warning"), and
      no error line about the battery appears.
- [ ] Battery widgets (Band › Everything, Battery, and the Type battery)
      show Good, not the old percentage.
- [ ] **When the band next runs low:** Google Health's "Low battery"
      notification appears. Within seconds the Device tab and widgets say
      **Low**, "Google Health warned … ago". This can't be faked from the
      computer; it needs a real warning.
- [ ] Swipe that notification away: it still says Low.
- [ ] Put the band on charge: if Google Health takes its warning down, Cuff
      goes back to Good. If it stays Low while charging, note it. It means
      Google Health doesn't withdraw the warning, and Cuff needs another
      signal to clear it.
- [ ] Note the warning's exact wording (does it include a percentage?).
- [ ] A message still buzzes (already seen working on 254.14).
- [ ] Nothing to test for new settings: the sweep found the same two
      settings on 254.14 as before the update (see HANDOVER, Traps).

## 9. The band widget: last buzz first

Files: `widget/WidgetBand.kt` (`Everything`), `widget/WidgetPreviewData.kt`,
`widget/WidgetDesign.kt`.

The last buzz is now the main figure: the name in large type, with "Message ·
3 min ago" under it. The state and the battery are small on one top line,
with the state on the left and "Battery Good/Low" on the right; Low is in the
alert colour. It's sized to fit 4 × 2 inside a stack, where 4 × 2 used to
push the last buzz off the bottom. At 4 × 4 there's also a footer with
today's buzz count and where the battery word came from.

Check:
- [ ] 4 × 2 single widget: state, battery and the full last buzz (name and
      the line under it) all visible, nothing cut off.
- [ ] 4 × 2 inside a stack: the same, with nothing under the arrows.
- [ ] 4 × 4: larger name, footer at the bottom.
- [ ] A long contact or app name cuts off on one line rather than wrapping.
- [ ] Quiet hours on: "· quiet from 22:00" still fits beside the state with
      the battery on the right. If it crowds, note the width.

## 10. Timer (Alerts tab) and Find my band (Device tab)

Files: `BandTimer.kt` (state, alarms, notification, `TimerReceiver`),
`ui/TimerScreen.kt`, `ui/FindBandScreen.kt`, `Band.kt` (`ring`, `tap`,
`stopRing`, last-seen stamp), `CalendarRelayService.kt` (`stopLentRing`),
`widget/BandFacts.kt` (`BandStore.rememberSeen`/`seenAt`), and a row each in
`ui/AlertsScreen.kt` ("When you ask") and `ui/DeviceScreen.kt`.

**Timer.** It counts down on the phone; the band only hears about it at zero.
At zero it rings through the same held ring calls use: until stopped, up to
1 min, or three pulses if you switch "How it buzzes". Stop is on the screen
or in the notification: the band can't be tapped to stop it. While it rings,
other alerts wait until it stops. If exact alarms are off (they were on this
phone at install), the screen shows "Allow Alarms & reminders"; without it
the end can be minutes late with the screen off.

Check:
- [ ] Alerts tab: a "When you ask" section with a Timer row; the row's
      subtitle shows Running / Paused / Time's up live.
- [ ] 1 min timer with the screen on: the band rings at 0:00, the "Time's up"
      notification has Stop, and Stop ends the ring at once.
- [ ] 5 min timer with the phone locked and the screen off: on time? If not,
      note how late, then allow Alarms & reminders and try again.
- [ ] Notification while counting: live countdown, Pause / +1 min / Cancel
      all work, and the screen follows them.
- [ ] Halfway buzz on: one pulse at the midpoint.
- [ ] Relay off: the timer still rings (Cuff opens its own link).
- [ ] A message arriving while it rings buzzes after you stop it.
- [ ] Ring left alone stops by itself after about 1 min.

**Warm-up (added after "the timer is very slow").** The first try took about
5 s from the alarm to the first pulse (log of 13:15: alarm 25.4 s, first pulse
30.2 s). Now Cuff opens the Bluetooth link 1 min before zero (halfway for
timers under 2 min), and 6 s before zero it opens the ring's session and holds
the first pulse until 0:00.

- [ ] 1 min and 5 min timers: the band buzzes at 0:00 on the screen, not
      seconds after. `adb logcat -s BandTimer AirBridge` shows `prime ...ms
      ahead`, then `end late=...ms primed=true`, then `pulse 1` close to zero.
- [ ] Pause or +1 min in the last 6 s: no buzz at the old zero.
- [ ] A message arriving in the last 6 s waits until the ring is over.
- [ ] Band out of reach at the prime: the end still tries again from cold
      (`primed=false`).

**On time without exact alarms (after "halfway at the last 10 s, final after
20 s").** The log showed the alarms themselves were late, not the band: with
no exact-alarm right Android batched them (halfway 22 s late, end 35 s late).
Now a foreground service (`TimerService`, behind the timer's own notification)
holds a wake lock while the timer runs and checks the clock twice a second.
The alarms are only a backup.

- [x] 1 min timer: halfway at 0:30 and the ring at 0:00. Measured 2026-12-19
      13:30: first ring pulse 30 ms after zero, halfway about 1 s after its
      mark, start buzz about 3 s after Start (a cold connection).
- [ ] The same with the screen off and the phone locked.
- [ ] Starting a timer buzzes the band once (Start only, not Resume or +1 min).
- [ ] 10 min timer, phone locked in a pocket: on time.
- [ ] After the ring, or on Pause or Cancel, the timer notification behaves
      (no stuck "Timer" notification that can't be swiped).
- [ ] Ring with the band out of reach: the "didn't answer" notice stays.

**Find my band.** Short bursts of three pulses with a signal read between
them, for up to 3 min. The card shows Close / Near / Far, Getting warmer /
colder / Holding steady, and a bar from far to here, with the last half
minute as bars below. If the band can't be reached it says "Last seen", from
the last time the band answered anything.

Check:
- [ ] Device tab: "Find my band" row above Home screen widgets.
- [x] Band nearby: it buzzes within a few seconds and keeps buzzing in bursts.
      Measured 2026-12-19 13:27: a burst every ~6 s (handshake ~2.2 s, 3 pulses
      ~2.3 s, signal read ~1 s), so it buzzes about 40% of the time. Kept as
      bursts by choice; one held ring with side reads was offered and declined.
- [ ] Walk away and back: warmer / colder follows, roughly.
- [x] "Found it · stop buzzing" stops it (13:28:34). Leaving the screen: untested.
- [ ] Band out of range (another room far away, or Bluetooth off on the
      band's side): "not near this phone" with a sensible "Last seen".
- [ ] Not built: "Remember where" from the design. Android only hands the
      location to a background app with "Allow all the time" location, which
      Cuff doesn't ask for. Say if you want it anyway.
