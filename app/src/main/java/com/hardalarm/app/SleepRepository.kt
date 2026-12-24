package com.hardalarm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object SleepRepository {
    private const val PREFS = "hard_alarm_sleep_prefs"
    private const val KEY_MIX = "sleep_sound_mix_json"
    private const val KEY_SESSIONS = "sleep_sessions_json"
    private const val KEY_RECORD_SNORE = "sleep_record_snore"
    private const val KEY_SNORE_SENS = "sleep_snore_sensitivity"
    private const val KEY_WAIT_TIMER = "sleep_wait_sound_timer"

    @Volatile
    var dataRevision: Int = 0

    fun loadMix(context: Context): SleepSoundMix {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MIX, null) ?: return SleepSoundMix()
        return try {
            val o = JSONObject(raw)
            SleepSoundMix(
                rainVariant = runCatching {
                    SleepSoundVariant.valueOf(o.optString("rainVariant", "RAIN_HEAVY"))
                }.getOrDefault(SleepSoundVariant.RAIN_HEAVY),
                rainVolume = o.optInt("rainVolume", 55).coerceIn(0, 100),
                seaVariant = runCatching {
                    SleepSoundVariant.valueOf(o.optString("seaVariant", "SEA_OCEAN"))
                }.getOrDefault(SleepSoundVariant.SEA_OCEAN),
                seaVolume = o.optInt("seaVolume", 0).coerceIn(0, 100),
                streetVariant = runCatching {
                    SleepSoundVariant.valueOf(o.optString("streetVariant", "STREET_AVENUE"))
                }.getOrDefault(SleepSoundVariant.STREET_AVENUE),
                streetVolume = o.optInt("streetVolume", 45).coerceIn(0, 100),
                cozyVariant = runCatching {
                    SleepSoundVariant.valueOf(o.optString("cozyVariant", "COZY_FIRE"))
                }.getOrDefault(SleepSoundVariant.COZY_FIRE),
                cozyVolume = o.optInt("cozyVolume", 0).coerceIn(0, 100),
                customAudioUri = o.optString("customAudioUri", ""),
                customAudioName = o.optString("customAudioName", ""),
                customVolume = o.optInt("customVolume", 0).coerceIn(0, 100),
                timerMinutes = o.optInt("timerMinutes", 45).coerceIn(0, 180)
            )
        } catch (_: Exception) {
            SleepSoundMix()
        }
    }

    fun saveMix(context: Context, mix: SleepSoundMix) {
        val o = JSONObject().apply {
            put("rainVariant", mix.rainVariant.name)
            put("rainVolume", mix.rainVolume)
            put("seaVariant", mix.seaVariant.name)
            put("seaVolume", mix.seaVolume)
            put("streetVariant", mix.streetVariant.name)
            put("streetVolume", mix.streetVolume)
            put("cozyVariant", mix.cozyVariant.name)
            put("cozyVolume", mix.cozyVolume)
            put("customAudioUri", mix.customAudioUri)
            put("customAudioName", mix.customAudioName)
            put("customVolume", mix.customVolume)
            put("timerMinutes", mix.timerMinutes)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MIX, o.toString())
            .apply()
    }

    fun isSnoreRecordingEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_RECORD_SNORE, false)

    fun setSnoreRecordingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RECORD_SNORE, enabled)
            .apply()
    }

    fun getSnoreSensitivity(context: Context): SnoreSensitivity {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SNORE_SENS, SnoreSensitivity.LOW.name) ?: SnoreSensitivity.LOW.name
        return runCatching { SnoreSensitivity.valueOf(name) }.getOrDefault(SnoreSensitivity.LOW)
    }

    fun setSnoreSensitivity(context: Context, sens: SnoreSensitivity) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SNORE_SENS, sens.name)
            .apply()
    }

    fun isWaitForSoundTimerEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WAIT_TIMER, true)

    fun setWaitForSoundTimerEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WAIT_TIMER, enabled)
            .apply()
    }

    fun loadSessions(context: Context): MutableList<SleepSession> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SESSIONS, null) ?: return mutableListOf()
        val list = mutableListOf<SleepSession>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val clips = mutableListOf<SleepClip>()
                val cArr = o.optJSONArray("clips")
                if (cArr != null) {
                    for (j in 0 until cArr.length()) {
                        val c = cArr.getJSONObject(j)
                        val fp = c.optString("filePath", "")
                        if (fp.isNotBlank() && File(fp).exists()) {
                            clips.add(
                                SleepClip(
                                    id = c.optString("id", "$j"),
                                    timestampMillis = c.optLong("ts", 0L),
                                    durationSeconds = c.optInt("dur", 1),
                                    filePath = fp,
                                    isSnore = c.optBoolean("snore", true),
                                    peakLevel = c.optInt("peak", 50)
                                )
                            )
                        }
                    }
                }
                val buckets = mutableListOf<SleepMinuteBucket>()
                val bArr = o.optJSONArray("buckets")
                if (bArr != null) {
                    for (j in 0 until bArr.length()) {
                        val b = bArr.getJSONObject(j)
                        buckets.add(
                            SleepMinuteBucket(
                                timestampMillis = b.optLong("ts", 0L),
                                noiseLevel = b.optInt("lvl", 10),
                                snoreSeconds = b.optInt("snore", 0)
                            )
                        )
                    }
                }
                val hrPts = mutableListOf<HeartRatePoint>()
                val hArr = o.optJSONArray("hrPoints")
                if (hArr != null) {
                    for (j in 0 until hArr.length()) {
                        val hp = hArr.getJSONObject(j)
                        hrPts.add(
                            HeartRatePoint(
                                timestampMillis = hp.optLong("ts", 0L),
                                bpm = hp.optInt("bpm", 60)
                            )
                        )
                    }
                }
                val mood = runCatching {
                    SleepMood.valueOf(o.optString("mood", SleepMood.NONE.name))
                }.getOrDefault(SleepMood.NONE)

                list.add(
                    SleepSession(
                        id = o.optString("id", "${o.optLong("start", 0L)}"),
                        startMillis = o.optLong("start", 0L),
                        endMillis = o.optLong("end", 0L),
                        sleepScore = o.optInt("score", 80),
                        snoreCount = o.optInt("snoreCount", 0),
                        snoreTotalSeconds = o.optInt("snoreSec", 0),
                        soundMixSummary = o.optString("mix", "Тишина"),
                        clips = clips,
                        buckets = buckets,
                        heartRatePoints = hrPts,
                        hrMin = o.optInt("hrMin", 0),
                        hrAvg = o.optInt("hrAvg", 0),
                        hrMax = o.optInt("hrMax", 0),
                        mood = mood
                    )
                )
            }
        } catch (_: Exception) {
            return mutableListOf()
        }
        return list.sortedByDescending { it.startMillis }.toMutableList()
    }

    fun saveSessions(context: Context, sessions: List<SleepSession>) {
        val trimmed = sessions.sortedByDescending { it.startMillis }.take(21)
        val arr = JSONArray()
        for (s in trimmed) {
            val cArr = JSONArray()
            for (c in s.clips) {
                cArr.put(JSONObject().apply {
                    put("id", c.id)
                    put("ts", c.timestampMillis)
                    put("dur", c.durationSeconds)
                    put("filePath", c.filePath)
                    put("snore", c.isSnore)
                    put("peak", c.peakLevel)
                })
            }
            val bArr = JSONArray()
            for (b in s.buckets) {
                bArr.put(JSONObject().apply {
                    put("ts", b.timestampMillis)
                    put("lvl", b.noiseLevel)
                    put("snore", b.snoreSeconds)
                })
            }
            val hArr = JSONArray()
            for (h in s.heartRatePoints) {
                hArr.put(JSONObject().apply {
                    put("ts", h.timestampMillis)
                    put("bpm", h.bpm)
                })
            }
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("start", s.startMillis)
                put("end", s.endMillis)
                put("score", s.sleepScore)
                put("snoreCount", s.snoreCount)
                put("snoreSec", s.snoreTotalSeconds)
                put("mix", s.soundMixSummary)
                put("clips", cArr)
                put("buckets", bArr)
                put("hrPoints", hArr)
                put("hrMin", s.hrMin)
                put("hrAvg", s.hrAvg)
                put("hrMax", s.hrMax)
                put("mood", s.mood.name)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SESSIONS, arr.toString())
            .apply()
        dataRevision++
    }

    fun addOrUpdateSession(context: Context, session: SleepSession) {
        val all = loadSessions(context)
        val idx = all.indexOfFirst { it.id == session.id }
        if (idx >= 0) {
            all[idx] = session
        } else {
            all.add(0, session)
        }
        saveSessions(context, all)
        cleanupOldClipFolders(context, all)
    }

    fun deleteSession(context: Context, sessionId: String) {
        val all = loadSessions(context)
        val target = all.firstOrNull { it.id == sessionId }
        target?.clips?.forEach { runCatching { File(it.filePath).delete() } }
        val folder = File(context.filesDir, "sleep_clips/$sessionId")
        runCatching { folder.deleteRecursively() }
        saveSessions(context, all.filter { it.id != sessionId })
    }

    fun deleteClip(context: Context, sessionId: String, clipId: String) {
        val all = loadSessions(context)
        val idx = all.indexOfFirst { it.id == sessionId }
        if (idx < 0) return
        val session = all[idx]
        val clip = session.clips.firstOrNull { it.id == clipId }
        if (clip != null) {
            runCatching { File(clip.filePath).delete() }
        }
        val remaining = session.clips.filter { it.id != clipId }
        all[idx] = session.copy(
            clips = remaining,
            snoreCount = remaining.count { it.isSnore },
            snoreTotalSeconds = remaining.filter { it.isSnore }.sumOf { it.durationSeconds }
        )
        saveSessions(context, all)
    }

    fun updateSessionMood(context: Context, sessionId: String, mood: SleepMood) {
        val all = loadSessions(context)
        val idx = all.indexOfFirst { it.id == sessionId }
        if (idx < 0) return
        all[idx] = all[idx].copy(mood = mood)
        saveSessions(context, all)
    }

    fun updateSessionHeartRate(context: Context, sessionId: String, points: List<HeartRatePoint>) {
        if (points.isEmpty()) return
        val all = loadSessions(context)
        val idx = all.indexOfFirst { it.id == sessionId }
        if (idx < 0) return
        val bpms = points.map { it.bpm }
        all[idx] = all[idx].copy(
            heartRatePoints = downsampleHeartRate(points, 48),
            hrMin = bpms.minOrNull() ?: 0,
            hrAvg = bpms.average().toInt(),
            hrMax = bpms.maxOrNull() ?: 0
        )
        saveSessions(context, all)
    }

    fun downsampleHeartRate(points: List<HeartRatePoint>, maxCount: Int): List<HeartRatePoint> {
        if (points.size <= maxCount) return points
        val sorted = points.sortedBy { it.timestampMillis }
        val step = sorted.size.toFloat() / maxCount.toFloat()
        val result = mutableListOf<HeartRatePoint>()
        for (i in 0 until maxCount) {
            val from = (i * step).toInt().coerceIn(0, sorted.lastIndex)
            val to = (((i + 1) * step).toInt()).coerceIn(from + 1, sorted.size)
            val slice = sorted.subList(from, to)
            val avgBpm = slice.map { it.bpm }.average().toInt()
            val midTs = slice[slice.size / 2].timestampMillis
            result.add(HeartRatePoint(midTs, avgBpm))
        }
        return result
    }

    private fun cleanupOldClipFolders(context: Context, keptSessions: List<SleepSession>) {
        val keepIds = keptSessions.map { it.id }.toSet()
        val root = File(context.filesDir, "sleep_clips")
        if (!root.exists()) return
        root.listFiles()?.forEach { dir ->
            if (dir.isDirectory && !keepIds.contains(dir.name)) {
                runCatching { dir.deleteRecursively() }
            }
        }
    }
}
