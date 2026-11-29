package com.novainc.nas.core

import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Realtime publish pushes (owner's order 2026-11-28). The Publisher sends
 * a data message to the `nas_updates` topic the moment a new build is
 * published; NAS wakes immediately and runs the standard update check —
 * no waiting for the periodic schedule. The push carries no catalogue
 * data and is never trusted: the signed registry remains the only source
 * of truth, exactly as spec §10 requires.
 */
class NasMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != "nas_update") return
        Background.scheduleImmediateCheck(applicationContext)
    }

    override fun onNewToken(token: String) {
        // Topic-based delivery: no per-device token registry is kept.
        subscribeToUpdateTopic()
    }

    companion object {
        const val TOPIC = "nas_updates"

        fun subscribeToUpdateTopic() {
            FirebaseMessaging.getInstance().subscribeToTopic(TOPIC)
        }
    }
}
