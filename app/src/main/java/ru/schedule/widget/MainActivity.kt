package ru.schedule.widget

import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private var currentDay = "today"
    private var versionTapCount = 0

    private lateinit var btnTabToday: Button
    private lateinit var btnTabTomorrow: Button
    private lateinit var tvStatusBanner: TextView
    private lateinit var tvCanteenBar: TextView
    private lateinit var containerLessons: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ScheduleStorage.checkDayRollover(this)

        btnTabToday = findViewById(R.id.btnTabToday)
        btnTabTomorrow = findViewById(R.id.btnTabTomorrow)
        tvStatusBanner = findViewById(R.id.tvStatusBanner)
        tvCanteenBar = findViewById(R.id.tvCanteenBar)
        containerLessons = findViewById(R.id.containerLessons)

        // Авто-выбор вкладки «Завтра», если сегодня уроки уже закончились
        currentDay = if (ScheduleStorage.isSchoolOverForToday(this)) "tomorrow" else "today"

        btnTabToday.setOnClickListener { switchTab("today") }
        btnTabTomorrow.setOnClickListener { switchTab("tomorrow") }
        tvCanteenBar.setOnClickListener { showCanteenDialog() }

        findViewById<Button>(R.id.btnSyncBot).setOnClickListener { fetchFromCloudflare() }
        findViewById<Button>(R.id.btnShare).setOnClickListener { copyScheduleToClipboard() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        findViewById<Button>(R.id.btnAddLesson).setOnClickListener { showLessonEditor(null) }

        refreshUI()
        ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedBg(colorHex: String, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun switchTab(day: String) {
        currentDay = day
        refreshUI()
    }

    private fun refreshUI() {
        btnTabToday.background = roundedBg(if (currentDay == "today") "#3D59A1" else "#1E2233", 12)
        btnTabTomorrow.background = roundedBg(if (currentDay == "tomorrow") "#3D59A1" else "#1E2233", 12)

        tvStatusBanner.background = roundedBg("#1B2032", 12)
        tvStatusBanner.text = ScheduleStorage.buildLiveStatus(this)

        val canteen = ScheduleStorage.getCanteenTime(this)
        tvCanteenBar.text = if (canteen.isNotBlank()) "🍽️ Обед: $canteen" else "🚫 Без столовой"

        containerLessons.removeAllViews()
        val lessons = ScheduleStorage.getLessons(this, currentDay)

        if (lessons.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Список пуст.\nНажми «✈ Из бота» или «+ Добавить урок»."
                setTextColor(Color.parseColor("#8B93B3"))
                gravity = Gravity.CENTER
                textSize = 15f
                setPadding(dp(16), dp(40), dp(16), dp(40))
            }
            containerLessons.addView(emptyTv)
            return
        }

        for (lesson in lessons) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBg("#1E2233", 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
            }

            val bellRange = ScheduleStorage.BELLS[lesson.number]
            val timeCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, 0, dp(12), 0)
            }
            timeCol.addView(TextView(this).apply {
                text = "${lesson.number}"
                setTextColor(Color.parseColor("#7AA2F7"))
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            if (bellRange != null) {
                timeCol.addView(TextView(this).apply {
                    text = ScheduleStorage.formatMinutes(bellRange.first)
                    setTextColor(Color.parseColor("#7880A0"))
                    textSize = 11f
                })
            }

            val tvSubject = TextView(this).apply {
                text = lesson.subject
                setTextColor(Color.WHITE)
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val isReplaced = ScheduleStorage.isRoomReplaced(lesson.subject, lesson.room)
            val tvRoom = TextView(this).apply {
                text = when {
                    lesson.room.isBlank() -> "—"
                    isReplaced -> "${lesson.room}!"
                    else -> lesson.room
                }
                setTextColor(if (isReplaced) Color.parseColor("#FFB86C") else Color.parseColor("#A9B1D6"))
                textSize = 14f
                setTypeface(null, if (isReplaced) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = roundedBg(if (isReplaced) "#3D2B1F" else "#292E42", 8)
            }

            row.setOnClickListener { showLessonEditor(lesson) }

            row.addView(timeCol)
            row.addView(tvSubject)
            row.addView(tvRoom)
            containerLessons.addView(row)
        }
    }

    private fun fetchFromCloudflare() {
        Toast.makeText(this, "Обновляю из бота...", Toast.LENGTH_SHORT).show()
        ScheduleWidgetProvider.syncFromCloudAsync(this, targetDayOverride = currentDay) { ok, count ->
            runOnUiThread {
                if (ok) {
                    refreshUI()
                    Toast.makeText(this, "✅ Загружено уроков: $count", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "❌ Не удалось связаться с облаком", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun copyScheduleToClipboard() {
        val lessons = ScheduleStorage.getLessons(this, currentDay)
        val dayName = if (currentDay == "tomorrow") "Завтра" else "Сегодня"
        val sb = StringBuilder("📅 $dayName (10А тех):\n")
        if (lessons.isEmpty()) {
            sb.append("Уроков нет")
        } else {
            lessons.forEach { l ->
                val r = if (l.room.isNotBlank()) " (каб. ${l.room})" else ""
                sb.append("${l.number}. ${l.subject}$r\n")
            }
        }
        val canteen = ScheduleStorage.getCanteenTime(this)
        if (canteen.isNotBlank()) sb.append("\n🍽️ Столовая: $canteen")

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("schedule", sb.toString().trim()))
        Toast.makeText(this, "📋 Расписание скопировано", Toast.LENGTH_SHORT).show()
    }

    private fun showSettingsDialog() {
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
        }

        val currentTheme = ScheduleStorage.getTheme(this)
        val btnTheme = Button(this).apply {
            text = "🎨 Тема виджета: ${currentTheme.title}"
            setOnClickListener {
                val themes = WidgetTheme.values()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Выбери тему виджета")
                    .setItems(themes.map { it.title }.toTypedArray()) { _, which ->
                        ScheduleStorage.setTheme(this@MainActivity, themes[which])
                        text = "🎨 Тема виджета: ${themes[which].title}"
                        ScheduleWidgetProvider.updateAll(this@MainActivity, skipAutoSync = true)
                    }
                    .show()
            }
        }

        val sizeLabels = arrayOf("Мелкий", "Обычный", "Крупный")
        val btnFont = Button(this).apply {
            text = "🔤 Шрифт виджета: ${sizeLabels[ScheduleStorage.getFontSizeMode(this@MainActivity)]}"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Размер шрифта на виджете")
                    .setItems(sizeLabels) { _, which ->
                        ScheduleStorage.setFontSizeMode(this@MainActivity, which)
                        text = "🔤 Шрифт виджета: ${sizeLabels[which]}"
                        ScheduleWidgetProvider.updateAll(this@MainActivity, skipAutoSync = true)
                    }
                    .show()
            }
        }

        val swAutoSync = Switch(this).apply {
            text = "☁️ Авто-обновление из бота (10 мин)"
            isChecked = ScheduleStorage.isAutoSyncEnabled(this@MainActivity)
            setPadding(0, dp(10), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                ScheduleStorage.setAutoSyncEnabled(this@MainActivity, checked)
            }
        }

        val swHome = Switch(this).apply {
            text = "🏠 Я сегодня дома (пауза на день)"
            isChecked = ScheduleStorage.isHomeToday(this@MainActivity)
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                ScheduleStorage.setHomeToday(this@MainActivity, checked)
                refreshUI()
                ScheduleWidgetProvider.updateAll(this@MainActivity, skipAutoSync = true)
            }
        }

        val swProgress = Switch(this).apply {
            text = "📊 Прогресс-бар дня на виджете"
            isChecked = ScheduleStorage.isProgressBarEnabled(this@MainActivity)
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                ScheduleStorage.setProgressBarEnabled(this@MainActivity, checked)
                ScheduleWidgetProvider.updateAll(this@MainActivity, skipAutoSync = true)
            }
        }

        val swSilent = Switch(this).apply {
            text = "🔕 Авто-тишина на уроках"
            isChecked = ScheduleStorage.isAutoSilentEnabled(this@MainActivity)
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (checked && !nm.isNotificationPolicyAccessGranted) {
                    isChecked = false
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    Toast.makeText(this@MainActivity, "Выдай доступ «Не беспокоить»", Toast.LENGTH_LONG).show()
                } else {
                    ScheduleStorage.setAutoSilentEnabled(this@MainActivity, checked)
                    ScheduleWidgetProvider.updateAll(this@MainActivity, skipAutoSync = true)
                }
            }
        }

        val tvVersion = TextView(this).apply {
            text = if (ScheduleStorage.isSecretUnlocked(this@MainActivity)) "v2.1 • Скрытый режим (открыть)" else "v2.1"
            setPadding(0, dp(18), 0, dp(4))
            setTextColor(Color.GRAY)
            setOnClickListener {
                if (ScheduleStorage.isSecretUnlocked(this@MainActivity)) {
                    showSecretMenu()
                } else {
                    versionTapCount++
                    if (versionTapCount >= 5) {
                        versionTapCount = 0
                        showPinDialog()
                    }
                }
            }
        }

        layout.addView(btnTheme)
        layout.addView(btnFont)
        layout.addView(swAutoSync)
        layout.addView(swHome)
        layout.addView(swProgress)
        layout.addView(swSilent)
        layout.addView(tvVersion)
        scroll.addView(layout)

        AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setView(scroll)
            .setPositiveButton("Готово", null)
            .show()
    }

    private fun showPinDialog() {
        val input = EditText(this).apply { hint = "Пароль" }
        AlertDialog.Builder(this)
            .setTitle("Скрытый режим")
            .setView(input)
            .setPositiveButton("Войти") { _, _ ->
                if (input.text.toString().trim() == ScheduleStorage.SECRET_PIN) {
                    ScheduleStorage.setSecretUnlocked(this, true)
                    ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
                    showSecretMenu()
                } else {
                    Toast.makeText(this, "Неверный пароль", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showSecretMenu() {
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
        }

        layout.addView(TextView(this).apply {
            text = "📌 Умная ИИ-заметка"
            setTypeface(null, Typeface.BOLD)
        })
        val etNote = EditText(this).apply { hint = "Напр.: через неделю КР по физике" }
        val btnSaveNote = Button(this).apply {
            text = "✨ Запомнить через ИИ"
            setOnClickListener {
                val raw = etNote.text.toString().trim()
                if (raw.isNotEmpty()) sendSmartNoteToWorker(raw)
            }
        }
        layout.addView(etNote)
        layout.addView(btnSaveNote)

        val notes = ScheduleStorage.getSmartNotes(this)
        if (notes.isNotEmpty()) {
            layout.addView(TextView(this).apply {
                text = "\nАктивные заметки (нажми, чтобы удалить):"
                setTextColor(Color.GRAY)
            })
            for (n in notes) {
                val tv = TextView(this).apply {
                    text = "• ${n.text} (${n.date ?: "без даты"})  ✕"
                    setPadding(0, dp(6), 0, dp(6))
                    setOnClickListener {
                        ScheduleStorage.removeSmartNote(this@MainActivity, n.id)
                        ScheduleWidgetProvider.updateAll(this@MainActivity, skipAutoSync = true)
                        Toast.makeText(this@MainActivity, "Удалено", Toast.LENGTH_SHORT).show()
                        visibility = android.view.View.GONE
                    }
                }
                layout.addView(tv)
            }
        }

        layout.addView(TextView(this).apply {
            text = "\n😴 Подъём к урокам (считает сон с 22:00):"
            setTypeface(null, Typeface.BOLD)
        })
        val wakeInputs = mutableMapOf<Int, EditText>()
        for (i in 1..6) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply { text = "К $i-му уроку:  " })
            val et = EditText(this).apply { setText(ScheduleStorage.getWakeTime(this@MainActivity, i)) }
            wakeInputs[i] = et
            row.addView(et)
            layout.addView(row)
        }

        scroll.addView(layout)
        AlertDialog.Builder(this)
            .setTitle("Секретный режим")
            .setView(scroll)
            .setPositiveButton("Сохранить подъёмы") { _, _ ->
                wakeInputs.forEach { (num, et) ->
                    ScheduleStorage.setWakeTime(this, num, et.text.toString().trim())
                }
                ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
                Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun sendSmartNoteToWorker(text: String) {
        Toast.makeText(this, "ИИ разбирает заметку...", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val conn = URL("${ScheduleStorage.WORKER_URL}/parse-note").openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val payload = JSONObject().apply {
                    put("text", text)
                    put("today", ScheduleStorage.todayKey())
                }.toString()
                conn.outputStream.use { it.write(payload.toByteArray()) }

                val resp = JSONObject(conn.inputStream.bufferedReader().readText())
                val note = SmartNote(
                    id = UUID.randomUUID().toString(),
                    date = if (resp.isNull("date")) null else resp.optString("date"),
                    subject = if (resp.isNull("subject")) null else resp.optString("subject"),
                    text = resp.optString("text", text)
                )
                ScheduleStorage.addSmartNote(this, note)
                runOnUiThread {
                    ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
                    Toast.makeText(this, "✅ Запомнил: ${note.text} (${note.date ?: "без даты"})", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Ошибка: ${e.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun showCanteenDialog() {
        val options = arrayOf("13:40 (обычно)", "12:45", "Своё время...", "Без столовой")
        AlertDialog.Builder(this)
            .setTitle("Время обеда")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> updateCanteen("13:40")
                    1 -> updateCanteen("12:45")
                    2 -> {
                        val et = EditText(this).apply { hint = "Например 12:30" }
                        AlertDialog.Builder(this)
                            .setTitle("Своё время обеда")
                            .setView(et)
                            .setPositiveButton("ОК") { _, _ -> updateCanteen(et.text.toString().trim()) }
                            .show()
                    }
                    else -> updateCanteen("")
                }
            }
            .show()
    }

    private fun updateCanteen(value: String) {
        ScheduleStorage.setCanteenTime(this, value)
        refreshUI()
        ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
    }

    private fun showLessonEditor(existing: Lesson?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val etNum = EditText(this).apply {
            hint = "Номер урока (1-9)"
            if (existing != null) setText(existing.number.toString())
        }
        val etSubj = EditText(this).apply {
            hint = "Предмет"
            if (existing != null) setText(existing.subject)
        }
        val etRoom = EditText(this).apply {
            hint = "Кабинет"
            if (existing != null) setText(existing.room)
        }
        layout.addView(etNum); layout.addView(etSubj); layout.addView(etRoom)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Добавить урок" else "Редактировать урок")
            .setView(layout)
            .setPositiveButton("Сохранить") { _, _ ->
                val num = etNum.text.toString().toIntOrNull() ?: return@setPositiveButton
                val subj = etSubj.text.toString().trim()
                val room = etRoom.text.toString().trim()
                if (subj.isNotEmpty()) {
                    val list = ScheduleStorage.getLessons(this, currentDay)
                        .filterNot { it.number == num || (existing != null && it.number == existing.number) }
                        .toMutableList()
                    list.add(Lesson(num, subj, room))
                    ScheduleStorage.saveLessons(this, currentDay, list)
                    refreshUI()
                    ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
                }
            }
            .setNegativeButton("Отмена", null)

        if (existing != null) {
            builder.setNeutralButton("Удалить") { _, _ ->
                val updated = ScheduleStorage.getLessons(this, currentDay).filterNot { it.number == existing.number }
                ScheduleStorage.saveLessons(this, currentDay, updated)
                refreshUI()
                ScheduleWidgetProvider.updateAll(this, skipAutoSync = true)
            }
        }
        builder.show()
    }
}
