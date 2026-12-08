package com.musheer360.swiftslate.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.musheer360.swiftslate.R

class VoiceCommandConfirmationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        when (intent.action) {
            ACTION_CONFIRM -> {
                val command = decodeCommand(
                    intent.getStringExtra(EXTRA_ACTION),
                    intent.getStringExtra(EXTRA_LABEL)
                )
                if (command == null || !VoiceCommandBridge.submit(command)) {
                    Toast.makeText(
                        context,
                        R.string.voice_error_accessibility_disabled,
                        Toast.LENGTH_LONG
                    ).show()
                }
                manager.cancel(NOTIFICATION_ID)
            }
            ACTION_CANCEL -> manager.cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        private const val CHANNEL_ID = "voice_confirmation"
        private const val NOTIFICATION_ID = 2841
        private const val EXTRA_ACTION = "voice_action"
        private const val EXTRA_LABEL = "voice_label"
        private const val ACTION_CONFIRM = "com.musheer360.swiftslate.voice.CONFIRM"
        private const val ACTION_CANCEL = "com.musheer360.swiftslate.voice.CANCEL"

        fun notifyConfirmation(context: Context, command: VoiceCommand) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.voice_confirmation_channel),
                        NotificationManager.IMPORTANCE_HIGH
                    )
                )
            }
            val requestCode = command.hashCode()
            val confirmIntent = actionIntent(context, command, ACTION_CONFIRM)
            val cancelIntent = actionIntent(context, command, ACTION_CANCEL)
            val confirmPendingIntent = PendingIntent.getBroadcast(
                context,
                requestCode,
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancelPendingIntent = PendingIntent.getBroadcast(
                context,
                requestCode + 1,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val description = when (command) {
                VoiceCommand.AnalyzeScreen -> context.getString(R.string.voice_confirm_screen_upload)
                VoiceCommand.ReadScreen -> context.getString(R.string.voice_confirm_read_screen)
                is VoiceCommand.ClickControl -> context.getString(R.string.voice_confirm_click, command.label)
            }
            manager.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.voice_confirmation_title))
                    .setContentText(description)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(description))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setAutoCancel(false)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .addAction(R.drawable.ic_notification, context.getString(R.string.voice_confirmation_confirm), confirmPendingIntent)
                    .addAction(R.drawable.ic_notification, context.getString(R.string.voice_confirmation_cancel), cancelPendingIntent)
                    .build()
            )
        }

        private fun actionIntent(context: Context, command: VoiceCommand, action: String) =
            Intent(context, VoiceCommandConfirmationReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_ACTION, command.actionName())
                if (command is VoiceCommand.ClickControl) putExtra(EXTRA_LABEL, command.label)
            }

        private fun decodeCommand(action: String?, label: String?): VoiceCommand? = when (action) {
            "analyze" -> VoiceCommand.AnalyzeScreen
            "read" -> VoiceCommand.ReadScreen
            "click" -> label?.takeIf { it.isNotBlank() }?.let { VoiceCommand.ClickControl(it) }
            else -> null
        }

        private fun VoiceCommand.actionName(): String = when (this) {
            VoiceCommand.AnalyzeScreen -> "analyze"
            VoiceCommand.ReadScreen -> "read"
            is VoiceCommand.ClickControl -> "click"
        }
    }
}
