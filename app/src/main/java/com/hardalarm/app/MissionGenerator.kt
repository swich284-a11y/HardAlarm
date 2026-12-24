package com.hardalarm.app

import kotlin.random.Random

data class MathProblem(
    val expression: String,
    val answer: Int
)

object MissionGenerator {

    private val typingPhrases = listOf(
        "я проснулся и готов к новому дню",
        "подъем без отмазок и лишних минут",
        "лучше встать сейчас чем опоздать",
        "никакого сна еще пять минуточек",
        "утро начинается с победы над ленью",
        "вставай с кровати и умойся холодной водой",
        "дисциплина решает когда мотивация спит",
        "сегодня отличный день чтобы все успеть",
        "выключай лень и включай голову",
        "хватит спать пора делать дела",
        "свежая голова важнее лишнего сна",
        "каждое утро это шанс стать сильнее"
    )

    fun generateMath(difficulty: MathDifficulty): MathProblem {
        return when (difficulty) {
            MathDifficulty.EASY -> {
                val a = Random.nextInt(4, 25)
                val b = Random.nextInt(3, 20)
                if (Random.nextBoolean()) {
                    MathProblem("$a + $b", a + b)
                } else {
                    val big = maxOf(a, b)
                    val small = minOf(a, b)
                    MathProblem("$big − $small", big - small)
                }
            }
            MathDifficulty.MEDIUM -> {
                val a = Random.nextInt(23, 98)
                val b = Random.nextInt(17, 89)
                when (Random.nextInt(3)) {
                    0 -> MathProblem("$a + $b", a + b)
                    1 -> {
                        val big = maxOf(a, b) + 12
                        val small = minOf(a, b)
                        MathProblem("$big − $small", big - small)
                    }
                    else -> {
                        val x = Random.nextInt(6, 15)
                        val y = Random.nextInt(4, 12)
                        MathProblem("$x × $y", x * y)
                    }
                }
            }
            MathDifficulty.HARD -> {
                val a = Random.nextInt(7, 19)
                val b = Random.nextInt(5, 13)
                val c = Random.nextInt(14, 65)
                if (Random.nextBoolean()) {
                    MathProblem("$a × $b + $c", a * b + c)
                } else {
                    val prod = a * b
                    val sub = Random.nextInt(9, (prod - 5).coerceAtLeast(10))
                    MathProblem("$a × $b − $sub", prod - sub)
                }
            }
            MathDifficulty.HELL -> {
                val a = Random.nextInt(14, 34)
                val b = Random.nextInt(12, 26)
                val c = Random.nextInt(35, 160)
                if (Random.nextBoolean()) {
                    MathProblem("$a × $b + $c", a * b + c)
                } else {
                    MathProblem("$a × $b − $c", a * b - c)
                }
            }
        }
    }

    fun generateTypingPhrase(): String {
        return typingPhrases[Random.nextInt(typingPhrases.size)]
    }

    fun generateMemoryPattern(gridSize: Int, roundIndex: Int): Set<Int> {
        val total = gridSize * gridSize
        val count = if (gridSize == 3) {
            (4 + roundIndex / 2).coerceAtMost(6)
        } else {
            (5 + roundIndex / 2).coerceAtMost(9)
        }
        return (0 until total).shuffled().take(count).toSet()
    }

    fun generateOrderNumbers(gridSize: Int): List<Int> {
        return (1..(gridSize * gridSize)).shuffled()
    }
}
