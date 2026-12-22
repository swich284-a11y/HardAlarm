package com.hardalarm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object AlarmRepository {
    private const val PREFS = "hard_alarm_prefs"
    private const val KEY_ALARMS = "alarms_json"
    private const val KEY_NEXT_ID = "next_id"
    private const val KEY_ACTIVE_RINGING_ID = "active_ringing_id"
    private const val KEY_ACTIVE_IS_TEST = "active_is_test"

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
                    label = "В школу",
                    repeatDays = mutableSetOf(1, 2, 3, 4, 5),
                    missionType = MissionType.MATH,
                    mathDifficulty = MathDifficulty.MEDIUM,
                    missionCount = 3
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
                        vibrate = o.optBoolean("vibrate", true),
                        ringtoneUri = o.optString("ringtoneUri", ""),
                        forceMaxVolume = o.optBoolean("forceMaxVolume", true),
                        antiCheat = o.optBoolean("antiCheat", true),
                        wakeUpCheck = o.optBoolean("wakeUpCheck", false)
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
                put("vibrate", a.vibrate)
                put("ringtoneUri", a.ringtoneUri)
                put("forceMaxVolume", a.forceMaxVolume)
                put("antiCheat", a.antiCheat)
                put("wakeUpCheck", a.wakeUpCheck)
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
        val next = prefs.getInt(KEY_NEXT_ID, 2)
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
}
