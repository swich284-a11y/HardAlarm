package com.hardalarm.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AlarmScheduler.rescheduleAll(context)

        // Anti-cheat: if user rebooted phone while alarm was ringing, restart it immediately!
        val activeId = AlarmRepository.getActiveRingingId(context)
        if (activeId != -1) {
            val alarm = AlarmRepository.getById(context, activeId)
            if (alarm != null && alarm.antiCheat) {
                val serviceIntent = Intent(context, AlarmRingService::class.java).apply {
                    action = AlarmRingService.ACTION_START
                    putExtra(AlarmScheduler.EXTRA_ALARM_ID, activeId)
                    putExtra(AlarmScheduler.EXTRA_IS_TEST, false)
                }
                ContextCompat.startForegroundService(context, serviceIntent)
            } else {
                AlarmRepository.clearActiveRinging(context)
            }
        }
    }
}
