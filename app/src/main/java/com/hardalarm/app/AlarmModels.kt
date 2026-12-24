package com.hardalarm.app

import android.content.Context
import android.net.Uri

enum class MissionType(val title: String, val emoji: String) {
    MATH("Математика", "🧮"),
    ORDER("Порядок чисел", "🔢"),
    MEMORY("Память (плитки)", "🧠"),
    BARCODE("Штрих-код / QR", "📷"),
    SHAKE("Тряска телефона", "📱"),
    TYPING("Текст без ошибок", "⌨️")
}

enum class MathDifficulty(val title: String, val example: String) {
    EASY("Лёгкая", "14 + 9"),
    MEDIUM("Средняя", "48 + 76"),
    HARD("Сложная", "13 × 7 + 28"),
    HELL("Ад", "24 × 17 − 139")
}

enum class BuiltInRingtone(
    val id: String,
    val title: String,
    val emoji: String,
    val isGentle: Boolean,
    val rawResId: Int
) {
    MORNING_PIANO("morning_piano", "Утреннее пианино", "🎹", true, R.raw.alarm_morning_piano),
    WARM_MARIMBA("warm_marimba", "Тёплая маримба", "🪵", true, R.raw.alarm_warm_marimba),
    SUNRISE_CHIMES("sunrise_chimes", "Рассветные колокольчики", "🔔", true, R.raw.alarm_sunrise_chimes),
    COFFEE_LOFI("coffee_lofi", "Утренний бит", "☕", true, R.raw.alarm_coffee_lofi),
    CLASSIC_BELL("classic_bell", "Классический звонок", "⏰", false, R.raw.alarm_classic_bell),
    RADAR_PULSE("radar_pulse", "Бодрый радар", "📡", false, R.raw.alarm_radar_pulse),
    HARD_SIREN("hard_siren", "Жёсткая сирена", "🚨", false, R.raw.alarm_hard_siren),
    NUCLEAR_HORN("nuclear_horn", "Экстренный горн", "📢", false, R.raw.alarm_nuclear_horn);

    fun toUriString(): String = "builtin:$id"

    fun toAndroidResourceUri(context: Context): Uri =
        Uri.parse("android.resource://${context.packageName}/$rawResId")

    companion object {
        fun fromUriString(uriString: String): BuiltInRingtone? {
            if (!uriString.startsWith("builtin:")) return null
            val key = uriString.removePrefix("builtin:")
            return entries.firstOrNull { it.id == key }
        }
    }
}

data class AlarmItem(
    val id: Int,
    var hour: Int = 7,
    var minute: Int = 0,
    var enabled: Boolean = true,
    var label: String = "Подъём",
    var repeatDays: MutableSet<Int> = mutableSetOf(1, 2, 3, 4, 5), // 1=Mon .. 7=Sun
    var missionType: MissionType = MissionType.MATH,
    var mathDifficulty: MathDifficulty = MathDifficulty.MEDIUM,
    var missionCount: Int = 3,
    var mathPenalty: Boolean = true,
    var barcodeValue: String = "",
    var memoryGridSize: Int = 3,
    var volumePercent: Int = 100,
    var gradualVolume: Boolean = false,
    var vibrate: Boolean = true,
    var ringtoneUri: String = BuiltInRingtone.WARM_MARIMBA.toUriString(),
    var forceMaxVolume: Boolean = true,
    var forcePhoneSpeaker: Boolean = true,
    var antiCheat: Boolean = true,
    var wakeUpCheck: Boolean = false,
    var skipNextUntilMillis: Long = 0L,
    var autoDeleteAfterRing: Boolean = false
) {
    fun timeFormatted(): String = String.format("%02d:%02d", hour, minute)

    fun isSkipActive(nowMillis: Long = System.currentTimeMillis()): Boolean {
        return enabled && repeatDays.isNotEmpty() && skipNextUntilMillis > nowMillis
    }

    fun daysSummary(): String {
        if (repeatDays.isEmpty()) return "Один раз"
        if (repeatDays.size == 7) return "Каждый день"
        if (repeatDays == setOf(1, 2, 3, 4, 5)) return "Будни"
        if (repeatDays == setOf(6, 7)) return "Выходные"
        val names = mapOf(1 to "Пн", 2 to "Вт", 3 to "Ср", 4 to "Чт", 5 to "Пт", 6 to "Сб", 7 to "Вс")
        return repeatDays.sorted().mapNotNull { names[it] }.joinToString(", ")
    }

    fun missionSummary(): String = when (missionType) {
        MissionType.MATH -> "${missionType.emoji} Математика (${mathDifficulty.title}, ×$missionCount)"
        MissionType.ORDER -> "${missionType.emoji} Порядок (${memoryGridSize}×$memoryGridSize, $missionCount раунд.)"
        MissionType.BARCODE -> {
            val tag = if (barcodeValue.isNotBlank()) "код задан" else "любой код"
            "${missionType.emoji} Штрих-код ($tag)"
        }
        MissionType.MEMORY -> "${missionType.emoji} Память (${memoryGridSize}×$memoryGridSize, $missionCount раунд.)"
        MissionType.SHAKE -> "${missionType.emoji} Тряска ($missionCount раз)"
        MissionType.TYPING -> "${missionType.emoji} Текст ($missionCount фраз.)"
    }
}

data class WakeUpRecord(
    val timestampMillis: Long,
    val missionType: MissionType,
    val solveSeconds: Int,
    val label: String
)

data class WakeUpStats(
    val totalWakeUps: Int,
    val currentStreak: Int,
    val bestStreak: Int,
    val averageSolveSeconds: Int,
    val recentRecords: List<WakeUpRecord>
)
