package com.hardalarm.app

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private lateinit var permissionsBox: LinearLayout
    private lateinit var alarmsContainer: LinearLayout
    private lateinit var heroTime: TextView
    private lateinit var heroLabel: TextView
    private lateinit var heroChip: TextView
    private lateinit var alarmCount: TextView

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        renderPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        renderPermissions()
        renderAlarms()
    }

    private fun buildUi(): View {
        val frame = FrameLayout(this)
        frame.addView(
            GlowBackground(this),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(26), dp(20), dp(40))
        }
        scroll.addView(root)

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(labelCaps("УМНЫЙ БУДИЛЬНИК", Palette.accent, 11f))
        titleCol.addView(TextView(this).apply {
            text = "HardAlarm"
            setTextColor(Palette.text)
            textSize = 32f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, 0)
            includeFontPadding = false
        })
        header.addView(titleCol)
        header.addView(TextView(this).apply {
            text = "v1.1"
            setTextColor(Palette.accent)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(Color.parseColor("#2A1B33"), 12)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        })
        root.addView(header)

        // Next alarm hero card
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradientDrawable(
                intArrayOf(Color.parseColor("#FF3E6C"), Color.parseColor("#B14CFF")),
                28
            )
            setPadding(dp(22), dp(20), dp(22), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20); bottomMargin = dp(24) }
            elevation = dp(10).toFloat()
        }
        hero.addView(labelCaps("СЛЕДУЮЩИЙ ПОДЪЁМ", Color.parseColor("#FFE4EB"), 11f))
        heroTime = TextView(this).apply {
            text = "--:--"
            setTextColor(Color.WHITE)
            textSize = 56f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(6), 0, 0)
            includeFontPadding = false
        }
        hero.addView(heroTime)
        heroLabel = TextView(this).apply {
            text = "Свободный день"
            setTextColor(Color.parseColor("#FFDCE6"))
            textSize = 14f
            setPadding(0, dp(4), 0, 0)
        }
        hero.addView(heroLabel)
        heroChip = TextView(this).apply {
            text = "Нет активных будильников"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(Color.parseColor("#33FFFFFF"), 14)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        hero.addView(heroChip)
        root.addView(hero)

        // Permissions card (rendered only when something is missing)
        permissionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(permissionsBox)

        // Section header
        val sectionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        sectionRow.addView(labelCaps("МОИ БУДИЛЬНИКИ", Palette.muted, 11.5f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        alarmCount = TextView(this).apply {
            setTextColor(Palette.muted)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
        }
        sectionRow.addView(alarmCount)
        root.addView(sectionRow)

        alarmsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(alarmsContainer)

        val addBtn = TextView(this).apply {
            text = "＋   Новый будильник"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            background = gradientDrawable(
                intArrayOf(Palette.accent, Color.parseColor("#E53360")),
                18
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            ).apply { topMargin = dp(20) }
            elevation = dp(8).toFloat()
            setOnClickListener {
                startActivity(Intent(this@MainActivity, EditAlarmActivity::class.java))
            }
        }
        root.addView(addBtn)

        frame.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        return frame
    }

    private fun renderPermissions() {
        permissionsBox.removeAllViews()

        val needNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val needExact = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val needBattery = !pm.isIgnoringBatteryOptimizations(packageName)

        val needOverlay = !Settings.canDrawOverlays(this)

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val needFullScreen = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !nm.canUseFullScreenIntent()

        val needGuard = !PowerGuardService.isEnabled(this)

        if (!needNotif && !needExact && !needBattery && !needOverlay && !needFullScreen && !needGuard) return

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedDrawable(Palette.surface, 24, Palette.stroke, 1)
            setPadding(dp(18), dp(18), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(24) }
        }

        card.addView(TextView(this).apply {
            text = "Почти готово к подъёму"
            setTextColor(Palette.text)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = "Выдай права ниже — и будильник нельзя будет заглушить, свернуть или выключить."
            setTextColor(Palette.muted)
            textSize = 12.5f
            setPadding(0, dp(4), 0, dp(10))
        })

        fun addPermRow(title: String, subtitle: String, highlight: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = title
                setTextColor(if (highlight) Palette.accent else Palette.text)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            })
            col.addView(TextView(this).apply {
                text = subtitle
                setTextColor(Palette.muted)
                textSize = 11.5f
                setPadding(0, dp(2), dp(10), 0)
            })
            row.addView(col)
            row.addView(TextView(this).apply {
                text = "Дать"
                setTextColor(Color.WHITE)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = roundedBg(
                    if (highlight) Palette.accent else Palette.surfaceHi,
                    14
                )
                setPadding(dp(16), dp(9), dp(16), dp(9))
                setOnClickListener { onClick() }
            })
            card.addView(row)
        }

        if (needGuard) {
            addPermRow(
                "Защита от выключения",
                "Пока идёт звонок, кнопка питания и меню выключения заблокированы",
                highlight = true
            ) {
                try {
                    startActivity(PowerGuardService.settingsIntent(this))
                } catch (_: Exception) {
                    Toast.makeText(
                        this,
                        "Открой Настройки → Специальные возможности → HardAlarm",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        if (needNotif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            addPermRow("Уведомления", "Полноэкранный сигнал и статус будильника") {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            addPermRow("Точные будильники", "Звонок секунда в секунду") {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                }
            }
        }
        if (needBattery) {
            addPermRow("Без ограничений батареи", "Samsung и Xiaomi любят усыплять будильники") {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }
        if (needOverlay) {
            addPermRow("Поверх других окон", "Античит: вернуть экран задания поверх всего") {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                }
            }
        }
        if (needFullScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            addPermRow("Полноэкранный сигнал", "Показ экрана задания поверх блокировки") {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                }
            }
        }

        permissionsBox.addView(card)
    }

    private fun renderAlarms() {
        alarmsContainer.removeAllViews()
        val alarms = AlarmRepository.loadAll(this)
        alarmCount.text = alarms.size.toString()

        val now = Calendar.getInstance()
        val upcoming = alarms
            .filter { it.enabled }
            .mapNotNull { a ->
                AlarmScheduler.computeNextTriggerMillis(a, now)?.let { a to it }
            }
            .minByOrNull { it.second }

        if (upcoming != null) {
            val (alarm, millis) = upcoming
            heroTime.text = alarm.timeFormatted()
            heroLabel.text = listOf(alarm.label, alarm.daysSummary())
                .filter { it.isNotBlank() }
                .joinToString("  •  ")
            heroChip.text = "Прозвонит через ${AlarmScheduler.formatTimeUntil(millis)}"
        } else {
            heroTime.text = "--:--"
            heroLabel.text = "Свободный день"
            heroChip.text = "Нет активных будильников"
        }

        if (alarms.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedDrawable(Palette.surface, 24, Palette.stroke, 1)
                setPadding(dp(20), dp(30), dp(20), dp(30))
            }
            empty.addView(TextView(this).apply {
                text = "🌙"
                textSize = 40f
                gravity = Gravity.CENTER
            })
            empty.addView(TextView(this).apply {
                text = "Пока ни одного будильника"
                setTextColor(Palette.text)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
            empty.addView(TextView(this).apply {
                text = "Нажми кнопку ниже, чтобы создать первый."
                setTextColor(Palette.muted)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
            alarmsContainer.addView(empty)
            return
        }

        for (item in alarms) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedDrawable(Palette.surface, 24, Palette.stroke, 1)
                setPadding(dp(18), dp(16), dp(14), dp(16))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, EditAlarmActivity::class.java).apply {
                        putExtra(AlarmScheduler.EXTRA_ALARM_ID, item.id)
                    })
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val timeCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            timeCol.addView(TextView(this).apply {
                text = item.timeFormatted()
                setTextColor(if (item.enabled) Palette.text else Palette.muted)
                textSize = 40f
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
            })
            val metaLine = buildString {
                if (item.label.isNotBlank()) append("${item.label}  •  ")
                append(item.daysSummary())
            }
            timeCol.addView(TextView(this).apply {
                text = metaLine
                setTextColor(Palette.muted)
                textSize = 12.5f
                setPadding(0, dp(4), 0, 0)
            })
            topRow.addView(timeCol)

            topRow.addView(SwitchCompat(this).apply {
                isChecked = item.enabled
                setOnCheckedChangeListener { _, checked ->
                    item.enabled = checked
                    AlarmRepository.upsert(this@MainActivity, item)
                    if (checked) {
                        val next = AlarmScheduler.schedule(this@MainActivity, item)
                        if (next != null) {
                            Toast.makeText(
                                this@MainActivity,
                                "Сработает через ${AlarmScheduler.formatTimeUntil(next)}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        AlarmScheduler.cancel(this@MainActivity, item.id)
                    }
                    renderAlarms()
                }
            })
            topRow.addView(TextView(this).apply {
                text = "✕"
                setTextColor(Palette.muted)
                textSize = 15f
                gravity = Gravity.CENTER
                background = roundedBg(Palette.surfaceHi, 12)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(8) }
                setOnClickListener {
                    AlarmScheduler.cancel(this@MainActivity, item.id)
                    AlarmRepository.delete(this@MainActivity, item.id)
                    renderAlarms()
                }
            })
            card.addView(topRow)

            val badgeText = buildString {
                append(item.missionSummary())
                if (item.antiCheat) append("  •  🔒 Античит")
                if (item.wakeUpCheck) append("  •  ⏰ Проверка")
            }
            card.addView(TextView(this).apply {
                text = badgeText
                setTextColor(if (item.enabled) Palette.accent else Palette.muted)
                textSize = 12f
                background = roundedBg(Palette.surfaceHi, 12)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            })

            alarmsContainer.addView(card)
        }
    }
}
