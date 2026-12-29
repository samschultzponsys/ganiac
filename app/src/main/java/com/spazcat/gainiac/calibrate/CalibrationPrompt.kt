package com.spazcat.gainiac.calibrate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.spazcat.gainiac.CalibrationActivity
import com.spazcat.gainiac.GainService
import com.spazcat.gainiac.R
import com.spazcat.gainiac.formatDb

/** Asks "Is this the right level?" on top of whichever app is open. A heads-up notification needs no extra grant. */
class CalibrationPrompt(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var shown: Step? = null

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.calibration_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // It would be measured, and startling at a boosted level.
                enableVibration(false)
            },
        )
    }

    fun update(controller: CalibrationController) {
        val step = controller.calibrator?.step?.takeUnless { controller.screenOpen }
        val asking = step is Step.Confirm || step is Step.RestoreVolume
        if (step == shown) return
        // A new question pops up again. Moving the level by 1 dB only updates the one on screen.
        val sameApp = (step as? Step.Confirm)?.app == (shown as? Step.Confirm)?.app && shown != null
        shown = step
        if (!asking) return manager.cancel(ID)

        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(
                PendingIntent.getActivity(context, 10, Intent(context, CalibrationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(sameApp)
            .setCategory(Notification.CATEGORY_STATUS)
        when (step) {
            is Step.Confirm -> {
                val first = controller.calibrator?.reference == null
                builder.setContentTitle(context.getString(R.string.cal_question))
                    .setContentText(
                        if (first) context.getString(R.string.cal_prompt_reference, step.app.label)
                        else context.getString(R.string.cal_prompt_match, step.app.label, formatDb(step.gainDb)),
                    )
                if (!first) {
                    builder.addAction(action(R.string.cal_down, GainService.ACTION_CAL_DOWN))
                    builder.addAction(action(R.string.cal_up, GainService.ACTION_CAL_UP))
                }
                builder.addAction(action(R.string.cal_yes, GainService.ACTION_CAL_ACCEPT))
            }
            is Step.RestoreVolume -> builder.setContentTitle(context.getString(R.string.cal_restore_title, step.index))
                .setContentText(context.getString(R.string.cal_restore_text, step.app.label, formatDb(step.gainDb)))
            else -> Unit
        }
        manager.notify(ID, builder.build())
    }

    fun cancel() {
        shown = null
        manager.cancel(ID)
    }

    private fun action(label: Int, name: String) = Notification.Action.Builder(
        null, context.getString(label),
        PendingIntent.getService(context, name.hashCode(), Intent(context, GainService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    private companion object {
        const val CHANNEL = "calibration"
        const val ID = 2
    }
}
