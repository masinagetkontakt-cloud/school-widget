package ru.schedule.widget

import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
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
    private lateinit var tvCanteenBar: TextView
    private lateinit var containerLessons: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnTabToday = findViewById(R.id.btnTabToday)
        btnTabTomorrow = findViewById(R.id.btnTabTomorrow)
        tvCanteenBar = findViewById(R.id.tvCanteenBar)
        containerLessons = findViewById(R.id.containerLessons)

        // Авто-открытие «Завтра», если сегодня уроки уже закончились
        currentDay = if (ScheduleStorage.isSchoolOverForToday(this)) "tomorrow" else "today"

        btnTabToday.setOnClickListener { switchTab("today") }
        btnTabTomorrow.setOnClickListener { switchTab("tomorrow") }
        tvCanteenBar.setOnClickListener { showCanteenDialog() }

        findViewById<Button>(R.id.btnSyncBot).setOnClickListener { fetchFromCloudflare() }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showCompactSettings() }
        findViewById<Button>(R.id.btnAddLesson).setOnClickListener { showAddLessonDialog() }

        refreshUI()
    }

    private fun switchTab(day: String) {
        currentDay = day
        refreshUI()
    }

    private fun refreshUI() {
        val activeBg = Color.parseColor("#3B4261")
        val inactiveBg = Color.parseColor("#1A1D29")
        btnTabToday.setBackgroundColor(if (currentDay == "today") activeBg else inactiveBg)
        btnTabTomorrow.setBackgroundColor(if (currentDay == "tomorrow") activeBg else inactiveBg)

        val canteen = ScheduleStorage.getCanteenTime(this)
        tvCanteenBar.text = if (canteen.isNotBlank()) "🍽️ Обед: $canteen" else "🚫 Без столовой"

        containerLessons.removeAllViews()
        val lessons = ScheduleStorage.getLessons(this, currentDay)

        for (lesson in lessons) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(24, 22, 24, 22)
                setBackgroundColor(Color.parseColor("#1E2233"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, 14) }
            }

            val tvNum = TextView(this).apply {
                text = "${lesson.number}"
                setTextColor(Color.parseColor("#7AA2F7"))
                textSize = 16f
                setPadding(0, 0, 24, 0)
            }

            val tvSubject = TextView(this).apply {
                text = lesson.subject
                setTextColor(Color.WHITE)
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val isReplaced = ScheduleStorage.isRoomReplaced(lesson.subject, lesson.room)
            val tvRoom = TextView(this).apply {
                text = if (isReplaced) "${lesson.room}!" else lesson.room
                setTextColor(if (isReplaced) Color.parseColor("#FFB86C") else Color.parseColor("#A9B1D6"))
                textSize = 15f
                setPadding(18, 8, 18, 8)
                setBackgroundColor(Color.parseColor("#292E42"))
            }

            row.setOnLongClickListener {
                val updated = lessons.filterNot { it.number == lesson.number }
                ScheduleStorage.saveLessons(this, currentDay, updated)
                refreshUI()
                ScheduleWidgetProvider.updateAll(this)
                true
            }

            row.addView(tvNum)
            row.addView(tvSubject)
            row.addView(tvRoom)
            containerLessons.addView(row)
        }
    }

    private fun fetchFromCloudflare() {
        Toast.makeText(this, "Обновляю из бота...", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val conn = URL("${ScheduleStorage.WORKER_URL}/latest").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val text = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(text)
                val arr = json.optJSONArray("lessons")
                val list = mutableListOf<Lesson>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        list.add(Lesson(o.getInt("number"), o.getString("subject"), o.optString("room", "")))
                    }
                }
                val canteen = json.optString("canteenTime", "13:40")

                ScheduleStorage.saveLessons(this, currentDay, list)
                ScheduleStorage.setCanteenTime(this, canteen)

                runOnUiThread {
                    refreshUI()
                    ScheduleWidgetProvider.updateAll(this)
                    Toast.makeText(this, "✅ Обновлено (${list.size} ур.)", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Ошибка сети: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showCompactSettings() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 24)
        }

        val swHome = Switch(this).apply {
            text = "🏠 Я сегодня дома (пауза на день)"
            isChecked = ScheduleStorage.isHomeToday(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                ScheduleStorage.setHomeToday(this@MainActivity, checked)
                ScheduleWidgetProvider.updateAll(this@MainActivity)
            }
        }

        val swProgress = Switch(this).apply {
            text = "📊 Прогресс-бар дня на виджете"
            isChecked = ScheduleStorage.isProgressBarEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                ScheduleStorage.setProgressBarEnabled(this@MainActivity, checked)
                ScheduleWidgetProvider.updateAll(this@MainActivity)
            }
        }

        val swSilent = Switch(this).apply {
            text = "🔕 Авто-тишина на уроках"
            isChecked = ScheduleStorage.isAutoSilentEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (checked && !nm.isNotificationPolicyAccessGranted) {
                    isChecked = false
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    Toast.makeText(this@MainActivity, "Выдай доступ «Не беспокоить»", Toast.LENGTH_LONG).show()
                } else {
                    ScheduleStorage.setAutoSilentEnabled(this@MainActivity, checked)
                    ScheduleWidgetProvider.updateAll(this@MainActivity)
                }
            }
        }

        val tvVersion = TextView(this).apply {
            text = if (ScheduleStorage.isSecretUnlocked(this@MainActivity)) "v2.0 • Dev Mode (открыть)" else "v2.0"
            setPadding(0, 36, 0, 8)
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

        layout.addView(swHome)
        layout.addView(swProgress)
        layout.addView(swSilent)
        layout.addView(tvVersion)

        AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setView(layout)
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
                    ScheduleWidgetProvider.updateAll(this)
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
            setPadding(48, 32, 48, 24)
        }

        // 1. Умная ИИ-заметка
        val etNote = EditText(this).apply { hint = "Например: через неделю КР по физике" }
        val btnSaveNote = Button(this).apply {
            text = "✨ Запомнить через ИИ"
            setOnClickListener {
                val raw = etNote.text.toString().trim()
                if (raw.isNotEmpty()) sendSmartNoteToWorker(raw)
            }
        }
        layout.addView(TextView(this).apply { text = "📌 Умная заметка (напомнит на виджете)" })
        layout.addView(etNote)
        layout.addView(btnSaveNote)

        // 2. Таблица подъёмов (для счётчика сна с 22:00)
        layout.addView(TextView(this).apply {
            text = "\n😴 Время подъёма к урокам (считает сон с 22:00):"
        })
        val wakeInputs = mutableMapOf<Int, EditText>()
        for (i in 1..6) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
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
                ScheduleWidgetProvider.updateAll(this)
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
                    ScheduleWidgetProvider.updateAll(this)
                    Toast.makeText(this, "✅ Запомнил: ${note.text} (${note.date ?: "без даты"})", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Ошибка: ${e.message}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun showCanteenDialog() {
        val options = arrayOf("13:40 (обычно)", "12:45", "Без столовой")
        AlertDialog.Builder(this)
            .setTitle("Время обеда")
            .setItems(options) { _, which ->
                val value = when (which) {
                    0 -> "13:40"
                    1 -> "12:45"
                    else -> ""
                }
                ScheduleStorage.setCanteenTime(this, value)
                refreshUI()
                ScheduleWidgetProvider.updateAll(this)
            }
            .show()
    }

    private fun showAddLessonDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etNum = EditText(this).apply { hint = "Номер урока (1-7)" }
        val etSubj = EditText(this).apply { hint = "Предмет" }
        val etRoom = EditText(this).apply { hint = "Кабинет" }
        layout.addView(etNum); layout.addView(etSubj); layout.addView(etRoom)

        AlertDialog.Builder(this)
            .setTitle("Добавить урок")
            .setView(layout)
            .setPositiveButton("Добавить") { _, _ ->
                val num = etNum.text.toString().toIntOrNull() ?: return@setPositiveButton
                val subj = etSubj.text.toString().trim()
                val room = etRoom.text.toString().trim()
                if (subj.isNotEmpty()) {
                    val list = ScheduleStorage.getLessons(this, currentDay).filterNot { it.number == num }.toMutableList()
                    list.add(Lesson(num, subj, room))
                    ScheduleStorage.saveLessons(this, currentDay, list)
                    refreshUI()
                    ScheduleWidgetProvider.updateAll(this)
                }
            }
            .show()
    }
}
