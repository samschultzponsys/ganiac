package com.spazcat.gainiac.calibrate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.spazcat.gainiac.GainService
import com.spazcat.gainiac.MatchActivity
import com.spazcat.gainiac.R
import com.spazcat.gainiac.formatDb

/** Guides the user on top of whichever app is open. A heads-up notification needs no extra grant. */
class MatchPrompt(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var shown: String? = null

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.match_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // It would be measured, and startling at a boosted level.
                enableVibration(false)
            },
        )
    }

    fun update(controller: MatchController) {
        val matcher = controller.matcher?.takeUnless { controller.screenOpen } ?: return cancel()
        val step = matcher.step
        val checking = controller.checking
        // One pop-up per event. Tapping quieter or louder only updates the text.
        val event = when {
            step is Step.Listening -> "listening ${step.app.key}"
            step is Step.Open && matcher.heard.isNotEmpty() -> "next ${step.app.key}"
            checking != null -> "check ${checking.key} ${matcher.gains[checking.key]}"
            step == Step.Done -> "done"
            else -> return cancel()
        }
        if (event == shown) return
        val sameQuestion = checking != null && shown?.startsWith("check ${checking.key} ") == true
        shown = event

        val wizard = PendingIntent.getActivity(
            context, 10, Intent(context, MatchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(wizard)
            .setOngoing(true)
            .setOnlyAlertOnce(sameQuestion)
            .setCategory(Notification.CATEGORY_STATUS)
        when {
            step is Step.Listening -> builder.setContentTitle(context.getString(R.string.match_listening, step.app.label))
                .setContentText(context.getString(R.string.match_keep_playing))
            step is Step.Open -> {
                builder.setContentTitle(context.getString(R.string.match_next_title, step.app.label))
                    .setContentText(context.getString(R.string.match_next_text))
                MatchController.launchIntent(context, step.app.key)?.let {
                    val open = PendingIntent.getActivity(context, step.app.key.hashCode(), it, PendingIntent.FLAG_IMMUTABLE)
                    builder.addAction(action(context.getString(R.string.match_open, step.app.label), open))
                }
            }
            checking != null -> builder.setContentTitle(context.getString(R.string.match_check_title, checking.label))
                .setContentText(context.getString(R.string.match_check_text, formatDb(matcher.gains.getValue(checking.key))))
                .addAction(action(context.getString(R.string.match_quieter), service(GainService.ACTION_QUIETER)))
                .addAction(action(context.getString(R.string.match_louder), service(GainService.ACTION_LOUDER)))
                .addAction(action(context.getString(R.string.match_back), wizard))
            else -> builder.setContentTitle(context.getString(R.string.match_done_title))
                .setContentText(context.getString(R.string.match_done_prompt))
                .addAction(action(context.getString(R.string.match_see), wizard))
        }
        manager.notify(ID, builder.build())
    }

    fun cancel() {
        if (shown != null) manager.cancel(ID)
        shown = null
    }

    private fun action(label: String, intent: PendingIntent) = Notification.Action.Builder(null, label, intent).build()

    private fun service(name: String) =
        PendingIntent.getService(context, name.hashCode(), Intent(context, GainService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private companion object {
        const val CHANNEL = "calibration"
        const val ID = 2
    }
}
