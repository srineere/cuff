package com.srineere.airbridge

import android.os.Build
import android.util.Log
import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class CalendarNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        connected = true
        // A disconnect stops the relay, and Android disconnects us for
        // reasons that have nothing to do with the user: an app update, a
        // low-memory rebind, ordinary listener churn. Without this the relay
        // stayed down for the rest of the boot with nothing on screen saying
        // so, while wanted was still true the whole time. Guarded because a
        // background foreground-service start is refused on API 31+ unless
        // the app is exempt from battery optimisation, and a listener that
        // throws here is a listener Android stops rebinding.
        if (CalendarRelayService.isWanted(this) && !CalendarRelayService.isRunning) {
            runCatching { CalendarRelayService.start(this) }
                .onFailure { Log.w("AirBridge", "could not revive the relay on reconnect", it) }
        }
    }

    override fun onListenerDisconnected() {
        RelayConversations.stopCapture()
        RelayContacts.forgetNumbers()
        instance = null
        connected = false
        CalendarRelayService.active?.requestStop("Notification access disconnected. Start the relay again when access is available.")
    }

    override fun onDestroy() {
        RelayConversations.stopCapture()
        RelayContacts.forgetNumbers()
        instance = null
        connected = false
        CalendarRelayService.active?.requestStop("Notification listener stopped. Start the relay again when access is available.")
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Before the relay's own checks: the band's battery is worth knowing
        // whether or not Google Health is an app the relay buzzes for.
        if (Build.VERSION.SDK_INT >= 26 &&
            com.srineere.airbridge.widget.isBandLowBattery(sbn.packageName, sbn.notification.channelId)
        ) {
            Log.i("AirBridge", "band battery low, per Google Health")
            com.srineere.airbridge.widget.BandStore.rememberLow(this, sbn.postTime)
            com.srineere.airbridge.widget.WidgetRefresh.poke(this)
        }
        runCatching { RelayConversations.observe(sbn.packageName, sbn.notification, sbn.isOngoing) }
            .onFailure { RelayConversations.captureError() }
        val relay = CalendarRelayService.active ?: return
        if (!relay.acceptsPackage(sbn.packageName)) return
        // Metadata only: no sender, no message text.
        Log.i("AirBridge", "posted pkg=${sbn.packageName} ongoing=${sbn.isOngoing} " +
            "category=${sbn.notification.category} fullScreen=${sbn.notification.fullScreenIntent != null} " +
            "channel=${if (Build.VERSION.SDK_INT >= 26) sbn.notification.channelId else null}")
        val kind = RelayAlertClassifier.classify(sbn.notification, sbn.isOngoing)
        // Before anything else this posting might do. A missed call that
        // also ends a ring should end it first, so the ring's own stop is
        // recorded ahead of the buzz for the missed call rather than
        // landing underneath it in the activity list.
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching { relay.onSettledCall(sbn.packageName, sbn.notification.channelId) }
        }
        if (kind == RelayAlertKind.CALL) RelayAppSelection.rememberCalling(this, sbn.packageName)
        val caller = if (kind == RelayAlertKind.CALL) {
            RelayCallerIdentity.of(this, sbn.packageName, sbn.notification)
                ?.also {
                    RelayRecentCallers.remember(it)
                    RelayAppSelection.rememberNamesCallers(this, sbn.packageName)
                }
        } else null
        relay.onAlert(
            sbn.packageName, sbn.key, sbn.postTime, sbn.isOngoing,
            sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            latestMessageTimestamp(sbn.notification),
            RelayConversations.identities(sbn.packageName, sbn.notification), kind,
            caller?.id,
            callLike = RelayRingWatch.callLike(
                sbn.notification.category,
                if (Build.VERSION.SDK_INT >= 26) sbn.notification.channelId else null,
            ),
        )
    }

    /** A ring stops when the app that was ringing takes its notification back. */
    /**
     * Only Google Health taking its own warning down clears "Low", which is
     * what plugging the band in does. Swiping the warning away is the reader
     * dismissing it, not the band charging, so "Low" stays.
     */
    override fun onNotificationRemoved(
        sbn: StatusBarNotification,
        rankingMap: RankingMap,
        reason: Int,
    ) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        if (Build.VERSION.SDK_INT >= 26 &&
            com.srineere.airbridge.widget.isBandLowBattery(sbn.packageName, sbn.notification.channelId) &&
            (reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL)
        ) {
            Log.i("AirBridge", "band battery warning withdrawn by Google Health")
            com.srineere.airbridge.widget.BandStore.clearLow(this)
            com.srineere.airbridge.widget.WidgetRefresh.poke(this)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // Any notification going away, not only the ringing one. Nothing
        // here can cheaply tell them apart, and the memo is only ever safe
        // to drop early: the worst an unrelated dismissal costs is one more
        // pair of contacts queries on the next re-post of a ring.
        RelayContacts.forgetNumbers()
        CalendarRelayService.active?.onAlertRemoved(sbn.key)
    }

    companion object {
        private var instance: CalendarNotificationListener? = null

        @Suppress("DEPRECATION")
        fun latestMessageTimestamp(notification: Notification): Long? {
            // This public framework parser is available from Android 11.
            // Older devices retain conservative once-per-notification behavior.
            if (Build.VERSION.SDK_INT < 30) return null
            return runCatching {
                Notification.MessagingStyle.Message.getMessagesFromBundleArray(
                    notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ).maxOfOrNull { it.timestamp }?.takeIf { it > 0 }
            }.getOrNull()
        }

        fun captureExisting() {
            runCatching {
                instance?.activeNotifications?.filter { it.packageName in RelayConversationPolicy.packages }
                    ?.take(128)?.forEach { sbn ->
                        runCatching { RelayConversations.observe(sbn.packageName, sbn.notification, sbn.isOngoing, existing = true) }
                            .onFailure { RelayConversations.captureError() }
                    }
            }.onFailure { RelayConversations.captureError() }
        }

        fun existingKeys(selectedPackages: Set<String>): Map<String, Long?> = instance?.activeNotifications
            ?.filter { it.packageName in selectedPackages }
            ?.associate { it.key to latestMessageTimestamp(it.notification) } ?: emptyMap()

        /**
         * The keys of [packageName]'s notifications that are still a ringing
         * call, or null when the listener is not connected to be asked.
         */
        fun ringingCallKeys(packageName: String): List<String>? = runCatching {
            instance?.activeNotifications
                ?.filter { it.packageName == packageName }
                ?.filter { RelayAlertClassifier.classify(it.notification, it.isOngoing) == RelayAlertKind.CALL }
                ?.map { it.key }
        }.getOrNull()

        var connected = false
            private set
    }
}
