package com.hardalarm.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getIntExtra(AlarmScheduler.EXTRA_ALARM_ID, -1)
        val isTest = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST, false)
        if (alarmId == -1) return

        val alarm = AlarmRepository.getById(context, alarmId) ?: return

        if (!isTest) {
            alarm.skipNextUntilMillis = 0L
            if (alarm.repeatDays.isEmpty()) {
                alarm.enabled = false
                AlarmRepository.upsert(context, alarm)
            } else {
                AlarmRepository.upsert(context, alarm)
                AlarmScheduler.schedule(context, alarm)
            }
        }

        val serviceIntent = Intent(context, AlarmRingService::class.java).apply {
            action = AlarmRingService.ACTION_START
            putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmScheduler.EXTRA_IS_TEST, isTest)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
