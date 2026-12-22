package com.hardalarm.app

enum class MissionType(val title: String, val emoji: String) {
    MATH("Математика", "🧮"),
    BARCODE("Штрих-код / QR", "📷"),
    MEMORY("Память (плитки)", "🧠"),
    SHAKE("Тряска телефона", "📱"),
    TYPING("Текст без ошибок", "⌨️")
}

enum class MathDifficulty(val title: String, val example: String) {
    EASY("Лёгкая", "14 + 9"),
    MEDIUM("Средняя", "48 + 76"),
    HARD("Сложная", "13 × 7 + 28"),
    HELL("Ад", "24 × 17 - 139")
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
    var missionCount: Int = 3, // problems / rounds / shakes
    var mathPenalty: Boolean = true,
    var barcodeValue: String = "",
    var memoryGridSize: Int = 3, // 3 or 4
    var volumePercent: Int = 100,
    var vibrate: Boolean = true,
    var ringtoneUri: String = "",
    var forceMaxVolume: Boolean = true,
    var antiCheat: Boolean = true,
    var wakeUpCheck: Boolean = false
) {
    fun timeFormatted(): String = String.format("%02d:%02d", hour, minute)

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
        MissionType.BARCODE -> {
            val tag = if (barcodeValue.isNotBlank()) "код задан" else "любой код"
            "${missionType.emoji} Штрих-код ($tag)"
        }
        MissionType.MEMORY -> "${missionType.emoji} Память (${memoryGridSize}×$memoryGridSize, $missionCount раунд.)"
        MissionType.SHAKE -> "${missionType.emoji} Тряска ($missionCount раз)"
        MissionType.TYPING -> "${missionType.emoji} Текст ($missionCount фраз.)"
    }
}
