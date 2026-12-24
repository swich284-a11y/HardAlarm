package com.hardalarm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

object AlarmRepository {
    private const val PREFS = "hard_alarm_prefs"
    private const val KEY_ALARMS = "alarms_json"
    private const val KEY_NEXT_ID = "next_id"
    private const val KEY_ACTIVE_RINGING_ID = "active_ringing_id"
    private const val KEY_ACTIVE_IS_TEST = "active_is_test"
    private const val KEY_WAKEUP_HISTORY = "wakeup_history_json"
    private const val KEY_TOTAL_WAKEUPS = "total_wakeups"
    private const val KEY_BEST_STREAK = "best_streak"
    private const val KEY_PERMS_COLLAPSED = "perms_collapsed"

    fun loadAll(context: Context): MutableList<AlarmItem> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ALARMS, null)
        if (raw.isNullOrBlank()) {
            val starter = mutableListOf(
                AlarmItem(
                    id = 1,
                    hour = 7,
                    minute = 0,
                    enabled = false,
                    label = "Утренний подъём",
                    repeatDays = mutableSetOf(1, 2, 3, 4, 5),
                    missionType = MissionType.MATH,
                    mathDifficulty = MathDifficulty.MEDIUM,
                    missionCount = 3,
                    ringtoneUri = BuiltInRingtone.WARM_MARIMBA.toUriString(),
                    forcePhoneSpeaker = true
                )
            )
            saveAll(context, starter)
            prefs.edit().putInt(KEY_NEXT_ID, 2).apply()
            return starter
        }
        val list = mutableListOf<AlarmItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val daysSet = mutableSetOf<Int>()
                val dArr = o.optJSONArray("repeatDays")
                if (dArr != null) {
                    for (j in 0 until dArr.length()) {
                        daysSet.add(dArr.getInt(j))
                    }
                }
                val mType = runCatching {
                    MissionType.valueOf(o.optString("missionType", "MATH"))
                }.getOrDefault(MissionType.MATH)
                val mDiff = runCatching {
                    MathDifficulty.valueOf(o.optString("mathDifficulty", "MEDIUM"))
                }.getOrDefault(MathDifficulty.MEDIUM)

                list.add(
                    AlarmItem(
                        id = o.getInt("id"),
                        hour = o.optInt("hour", 7),
                        minute = o.optInt("minute", 0),
                        enabled = o.optBoolean("enabled", true),
                        label = o.optString("label", "Подъём"),
                        repeatDays = daysSet,
                        missionType = mType,
                        mathDifficulty = mDiff,
                        missionCount = o.optInt("missionCount", 3),
                        mathPenalty = o.optBoolean("mathPenalty", true),
                        barcodeValue = o.optString("barcodeValue", ""),
                        memoryGridSize = o.optInt("memoryGridSize", 3),
                        volumePercent = o.optInt("volumePercent", 100),
                        gradualVolume = o.optBoolean("gradualVolume", false),
                        vibrate = o.optBoolean("vibrate", true),
                        ringtoneUri = o.optString("ringtoneUri", BuiltInRingtone.WARM_MARIMBA.toUriString()),
                        forceMaxVolume = o.optBoolean("forceMaxVolume", true),
                        forcePhoneSpeaker = o.optBoolean("forcePhoneSpeaker", true),
                        antiCheat = o.optBoolean("antiCheat", true),
                        wakeUpCheck = o.optBoolean("wakeUpCheck", false),
                        skipNextUntilMillis = o.optLong("skipNextUntilMillis", 0L),
                        autoDeleteAfterRing = o.optBoolean("autoDeleteAfterRing", false)
                    )
                )
            }
        } catch (_: Exception) {
            return mutableListOf()
        }
        return list.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id })).toMutableList()
    }

    fun getById(context: Context, id: Int): AlarmItem? {
        return loadAll(context).firstOrNull { it.id == id }
    }

    fun saveAll(context: Context, alarms: List<AlarmItem>) {
        val arr = JSONArray()
        for (a in alarms) {
            val dArr = JSONArray()
            a.repeatDays.sorted().forEach { dArr.put(it) }
            arr.put(JSONObject().apply {
                put("id", a.id)
                put("hour", a.hour)
                put("minute", a.minute)
                put("enabled", a.enabled)
                put("label", a.label)
                put("repeatDays", dArr)
                put("missionType", a.missionType.name)
                put("mathDifficulty", a.mathDifficulty.name)
                put("missionCount", a.missionCount)
                put("mathPenalty", a.mathPenalty)
                put("barcodeValue", a.barcodeValue)
                put("memoryGridSize", a.memoryGridSize)
                put("volumePercent", a.volumePercent)
                put("gradualVolume", a.gradualVolume)
                put("vibrate", a.vibrate)
                put("ringtoneUri", a.ringtoneUri)
                put("forceMaxVolume", a.forceMaxVolume)
                put("forcePhoneSpeaker", a.forcePhoneSpeaker)
                put("antiCheat", a.antiCheat)
                put("wakeUpCheck", a.wakeUpCheck)
                put("skipNextUntilMillis", a.skipNextUntilMillis)
                put("autoDeleteAfterRing", a.autoDeleteAfterRing)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ALARMS, arr.toString())
            .apply()
    }

    fun upsert(context: Context, item: AlarmItem): AlarmItem {
        val all = loadAll(context)
        val idx = all.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            all[idx] = item
        } else {
            all.add(item)
        }
        saveAll(context, all)
        return item
    }

    fun delete(context: Context, id: Int) {
        val all = loadAll(context).filter { it.id != id }
        saveAll(context, all)
    }

    fun allocateId(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existingMax = loadAll(context).maxOfOrNull { it.id } ?: 1
        val next = maxOf(prefs.getInt(KEY_NEXT_ID, 2), existingMax + 1)
        prefs.edit().putInt(KEY_NEXT_ID, next + 1).apply()
        return next
    }

    fun setActiveRinging(context: Context, alarmId: Int, isTest: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ACTIVE_RINGING_ID, alarmId)
            .putBoolean(KEY_ACTIVE_IS_TEST, isTest)
            .apply()
    }

    fun clearActiveRinging(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ACTIVE_RINGING_ID)
            .remove(KEY_ACTIVE_IS_TEST)
            .apply()
    }

    fun getActiveRingingId(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val isTest = prefs.getBoolean(KEY_ACTIVE_IS_TEST, false)
        if (isTest) return -1
        return prefs.getInt(KEY_ACTIVE_RINGING_ID, -1)
    }

    fun isPermissionsCollapsed(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PERMS_COLLAPSED, false)
    }

    fun setPermissionsCollapsed(context: Context, collapsed: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PERMS_COLLAPSED, collapsed)
            .apply()
    }

    fun recordWakeUp(context: Context, alarm: AlarmItem, solveSeconds: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val records = loadWakeUpRecords(context).toMutableList()
        records.add(
            0,
            WakeUpRecord(
                timestampMillis = System.currentTimeMillis(),
                missionType = alarm.missionType,
                solveSeconds = solveSeconds.coerceAtLeast(1),
                label = alarm.label.ifBlank { "Подъём" }
            )
        )
        val trimmed = records.take(30)
        val arr = JSONArray()
        for (r in trimmed) {
            arr.put(JSONObject().apply {
                put("ts", r.timestampMillis)
                put("mission", r.missionType.name)
                put("sec", r.solveSeconds)
                put("label", r.label)
            })
        }
        val total = prefs.getInt(KEY_TOTAL_WAKEUPS, 0) + 1
        val streak = computeCurrentStreak(trimmed)
        val best = maxOf(prefs.getInt(KEY_BEST_STREAK, 0), streak)
        prefs.edit()
            .putString(KEY_WAKEUP_HISTORY, arr.toString())
            .putInt(KEY_TOTAL_WAKEUPS, total)
            .putInt(KEY_BEST_STREAK, best)
            .apply()
    }

    fun loadWakeUpStats(context: Context): WakeUpStats {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val records = loadWakeUpRecords(context)
        val total = maxOf(prefs.getInt(KEY_TOTAL_WAKEUPS, 0), records.size)
        val currentStreak = computeCurrentStreak(records)
        val bestStreak = maxOf(prefs.getInt(KEY_BEST_STREAK, 0), currentStreak)
        val avgSec = if (records.isEmpty()) 0 else records.map { it.solveSeconds }.average().toInt()
        return WakeUpStats(
            totalWakeUps = total,
            currentStreak = currentStreak,
            bestStreak = bestStreak,
            averageSolveSeconds = avgSec,
            recentRecords = records.take(10)
        )
    }

    private fun loadWakeUpRecords(context: Context): List<WakeUpRecord> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WAKEUP_HISTORY, null) ?: return emptyList()
        val list = mutableListOf<WakeUpRecord>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val m = runCatching {
                    MissionType.valueOf(o.optString("mission", "MATH"))
                }.getOrDefault(MissionType.MATH)
                list.add(
                    WakeUpRecord(
                        timestampMillis = o.optLong("ts", 0L),
                        missionType = m,
                        solveSeconds = o.optInt("sec", 1),
                        label = o.optString("label", "Подъём")
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return list.sortedByDescending { it.timestampMillis }
    }

    private fun computeCurrentStreak(records: List<WakeUpRecord>): Int {
        if (records.isEmpty()) return 0
        val dayKeys = records.map { epochDay(it.timestampMillis) }.distinct().sortedDescending()
        val today = epochDay(System.currentTimeMillis())
        val first = dayKeys.first()
        if (first < today - 1) return 0
        var streak = 1
        var expected = first - 1
        for (i in 1 until dayKeys.size) {
            if (dayKeys[i] == expected) {
                streak++
                expected--
            } else {
                break
            }
        }
        return streak
    }

    private fun epochDay(millis: Long): Long {
        return Instant.ofEpochMilli(millis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .toEpochDay()
    }
}
