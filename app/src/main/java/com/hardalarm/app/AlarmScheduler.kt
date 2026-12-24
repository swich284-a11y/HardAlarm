package com.hardalarm.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object AlarmScheduler {
    const val EXTRA_ALARM_ID = "extra_alarm_id"
    const val EXTRA_IS_TEST = "extra_is_test"
    private const val WAKEUP_CHECK_OFFSET = 50_000
    private const val RESURRECT_REQ_CODE = 99_999

    fun schedule(context: Context, alarm: AlarmItem): Long? {
        if (!alarm.enabled) {
            cancel(context, alarm.id)
            return null
        }

        val triggerAt = computeNextTriggerMillis(alarm) ?: return null
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(EXTRA_ALARM_ID, alarm.id)
            putExtra(EXTRA_IS_TEST, false)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            alarm.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showIntent = Intent(context, MainActivity::class.java)
        val showPi = PendingIntent.getActivity(
            context,
            alarm.id + 10_000,
            showIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            val info = AlarmManager.AlarmClockInfo(triggerAt, showPi)
            am.setAlarmClock(info, pi)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
        return triggerAt
    }

    fun cancel(context: Context, alarmId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            alarmId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }

    fun rescheduleAll(context: Context) {
        val alarms = AlarmRepository.loadAll(context)
        for (a in alarms) {
            if (a.enabled) schedule(context, a) else cancel(context, a.id)
        }
    }

    fun scheduleWakeUpCheck(context: Context, alarmId: Int, delayMinutes: Int = 5) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = System.currentTimeMillis() + delayMinutes * 60_000L
        val intent = Intent(context, WakeUpCheckReceiver::class.java).apply {
            putExtra(EXTRA_ALARM_ID, alarmId)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            WAKEUP_CHECK_OFFSET + alarmId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun scheduleResurrect(context: Context, alarmId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = System.currentTimeMillis() + 1200L
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(EXTRA_ALARM_ID, alarmId)
            putExtra(EXTRA_IS_TEST, false)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            RESURRECT_REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } catch (_: Exception) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun computeNextTriggerMillis(
        alarm: AlarmItem,
        now: Calendar = Calendar.getInstance(),
        ignoreSkip: Boolean = false
    ): Long? {
        val baseMillis = if (!ignoreSkip && alarm.skipNextUntilMillis > now.timeInMillis) {
            alarm.skipNextUntilMillis
        } else {
            now.timeInMillis
        }

        val candidate = Calendar.getInstance().apply {
            timeInMillis = baseMillis
            set(Calendar.HOUR_OF_DAY, alarm.hour)
            set(Calendar.MINUTE, alarm.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (alarm.repeatDays.isEmpty()) {
            if (candidate.timeInMillis <= baseMillis + 1000L) {
                candidate.add(Calendar.DAY_OF_YEAR, 1)
            }
            return candidate.timeInMillis
        }

        for (dayOffset in 0..7) {
            val check = Calendar.getInstance().apply {
                timeInMillis = candidate.timeInMillis
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }
            val isoDay = calendarDayToIso(check.get(Calendar.DAY_OF_WEEK))
            if (alarm.repeatDays.contains(isoDay) && check.timeInMillis > baseMillis + 1000L) {
                return check.timeInMillis
            }
        }
        return null
    }

    fun findNextUpcomingAlarm(context: Context): Pair<AlarmItem, Long>? {
        val now = Calendar.getInstance()
        return AlarmRepository.loadAll(context)
            .filter { it.enabled }
            .mapNotNull { a -> computeNextTriggerMillis(a, now)?.let { a to it } }
            .minByOrNull { it.second }
    }

    fun formatTimeUntil(targetMillis: Long): String {
        val diffMs = (targetMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        val diffMin = ((diffMs + 59_999L) / 60_000L).coerceAtLeast(1L)
        val days = diffMin / (24 * 60)
        val hours = (diffMin % (24 * 60)) / 60
        val mins = diffMin % 60
        return buildString {
            if (days > 0) append("${days} д ")
            if (hours > 0) append("${hours} ч ")
            if (mins > 0 || (days == 0L && hours == 0L)) append("${mins} мин")
        }.trim()
    }

    fun formatShortDayAndTime(targetMillis: Long): String {
        val fmt = SimpleDateFormat("EE, HH:mm", Locale("ru"))
        return fmt.format(Date(targetMillis))
            .replaceFirstChar { it.uppercase() }
    }

    fun computeTimeAfterMinutes(minutesFromNow: Int): Pair<Int, Int> {
        val cal = Calendar.getInstance().apply {
            add(Calendar.MINUTE, minutesFromNow)
        }
        return cal.get(Calendar.HOUR_OF_DAY) to cal.get(Calendar.MINUTE)
    }

    private fun calendarDayToIso(calDay: Int): Int = when (calDay) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        else -> 7
    }
}
