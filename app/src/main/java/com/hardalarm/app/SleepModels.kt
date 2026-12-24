package com.hardalarm.app

enum class SleepSoundCategory(val title: String, val emoji: String) {
    RAIN("Дождь", "🌧️"),
    SEA("Море и вода", "🌊"),
    STREET("Улица и город", "🌃"),
    COZY("Уют и фон", "🔥")
}

enum class SleepSoundVariant(
    val category: SleepSoundCategory,
    val title: String,
    val description: String
) {
    RAIN_HEAVY(SleepSoundCategory.RAIN, "Тёплый ливень", "Ровный плотный дождь"),
    RAIN_WINDOW(SleepSoundCategory.RAIN, "По стеклу", "Дождь и капли по окну"),
    RAIN_THUNDER(SleepSoundCategory.RAIN, "Гроза вдали", "Дождь с мягким громом"),

    SEA_OCEAN(SleepSoundCategory.SEA, "Океан", "Медленный глубокий прибой"),
    SEA_SHORE(SleepSoundCategory.SEA, "Ночной берег", "Тихие волны и галька"),
    SEA_BROOK(SleepSoundCategory.SEA, "Ручей", "Мягкое журчание воды"),

    STREET_AVENUE(SleepSoundCategory.STREET, "Ночной проспект", "Далёкие авто и мягкий гул"),
    STREET_WET(SleepSoundCategory.STREET, "Мокрый асфальт", "Шины по мокрой дороге"),
    STREET_YARD(SleepSoundCategory.STREET, "Тихий двор", "Ночной воздух и ветер"),

    COZY_FIRE(SleepSoundCategory.COZY, "Камин", "Тепло и треск поленьев"),
    COZY_TRAIN(SleepSoundCategory.COZY, "Ночной поезд", "Стук колёс в темноте"),
    COZY_BROWN(SleepSoundCategory.COZY, "Тёплый шум", "Глубокий коричневый фон");

    companion object {
        fun forCategory(cat: SleepSoundCategory): List<SleepSoundVariant> =
            entries.filter { it.category == cat }

        fun defaultFor(cat: SleepSoundCategory): SleepSoundVariant =
            forCategory(cat).first()
    }
}

data class SleepSoundMix(
    var rainVariant: SleepSoundVariant = SleepSoundVariant.RAIN_HEAVY,
    var rainVolume: Int = 55,
    var seaVariant: SleepSoundVariant = SleepSoundVariant.SEA_OCEAN,
    var seaVolume: Int = 0,
    var streetVariant: SleepSoundVariant = SleepSoundVariant.STREET_AVENUE,
    var streetVolume: Int = 45,
    var cozyVariant: SleepSoundVariant = SleepSoundVariant.COZY_FIRE,
    var cozyVolume: Int = 0,
    var customAudioUri: String = "",
    var customAudioName: String = "",
    var customVolume: Int = 0,
    var timerMinutes: Int = 45 // 0 = all night
) {
    fun volumeFor(cat: SleepSoundCategory): Int = when (cat) {
        SleepSoundCategory.RAIN -> rainVolume
        SleepSoundCategory.SEA -> seaVolume
        SleepSoundCategory.STREET -> streetVolume
        SleepSoundCategory.COZY -> cozyVolume
    }

    fun setVolumeFor(cat: SleepSoundCategory, vol: Int) {
        val v = vol.coerceIn(0, 100)
        when (cat) {
            SleepSoundCategory.RAIN -> rainVolume = v
            SleepSoundCategory.SEA -> seaVolume = v
            SleepSoundCategory.STREET -> streetVolume = v
            SleepSoundCategory.COZY -> cozyVolume = v
        }
    }

    fun variantFor(cat: SleepSoundCategory): SleepSoundVariant = when (cat) {
        SleepSoundCategory.RAIN -> rainVariant
        SleepSoundCategory.SEA -> seaVariant
        SleepSoundCategory.STREET -> streetVariant
        SleepSoundCategory.COZY -> cozyVariant
    }

    fun setVariantFor(cat: SleepSoundCategory, v: SleepSoundVariant) {
        when (cat) {
            SleepSoundCategory.RAIN -> rainVariant = v
            SleepSoundCategory.SEA -> seaVariant = v
            SleepSoundCategory.STREET -> streetVariant = v
            SleepSoundCategory.COZY -> cozyVariant = v
        }
    }

    fun hasAnySound(): Boolean =
        rainVolume > 0 || seaVolume > 0 || streetVolume > 0 || cozyVolume > 0 ||
            (customAudioUri.isNotBlank() && customVolume > 0)

    fun activeSummary(): String {
        val parts = mutableListOf<String>()
        if (rainVolume > 0) parts.add("🌧️ ${rainVariant.title}")
        if (seaVolume > 0) parts.add("🌊 ${seaVariant.title}")
        if (streetVolume > 0) parts.add("🌃 ${streetVariant.title}")
        if (cozyVolume > 0) parts.add("🔥 ${cozyVariant.title}")
        if (customAudioUri.isNotBlank() && customVolume > 0) {
            parts.add("🎧 ${customAudioName.ifBlank { "Свой звук" }}")
        }
        return if (parts.isEmpty()) "Тишина" else parts.joinToString(" + ")
    }
}

enum class SnoreSensitivity(
    val title: String,
    val ratioThreshold: Float,
    val minRms: Float
) {
    LOW("Колонка рядом", 3.4f, 1350f),
    MEDIUM("Средняя", 2.5f, 800f),
    HIGH("Тихая комната", 1.85f, 440f)
}

enum class SleepMood(val emoji: String, val label: String) {
    NONE("—", "Не указано"),
    GREAT("😊", "Бодро"),
    OK("😐", "Норм"),
    TIRED("😴", "Сонно")
}

data class SleepClip(
    val id: String,
    val timestampMillis: Long,
    val durationSeconds: Int,
    val filePath: String,
    val isSnore: Boolean,
    val peakLevel: Int // 0..100
)

data class SleepMinuteBucket(
    val timestampMillis: Long,
    val noiseLevel: Int, // 0..100
    val snoreSeconds: Int
)

data class HeartRatePoint(
    val timestampMillis: Long,
    val bpm: Int
)

data class SleepSession(
    val id: String,
    val startMillis: Long,
    val endMillis: Long,
    val sleepScore: Int,
    val snoreCount: Int,
    val snoreTotalSeconds: Int,
    val soundMixSummary: String,
    val clips: List<SleepClip>,
    val buckets: List<SleepMinuteBucket>,
    val heartRatePoints: List<HeartRatePoint>,
    val hrMin: Int = 0,
    val hrAvg: Int = 0,
    val hrMax: Int = 0,
    var mood: SleepMood = SleepMood.NONE
) {
    fun durationMinutes(): Long = ((endMillis - startMillis) / 60_000L).coerceAtLeast(1L)

    fun durationFormatted(): String {
        val totalMin = durationMinutes()
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h} ч ${m} мин" else "${m} мин"
    }
}
