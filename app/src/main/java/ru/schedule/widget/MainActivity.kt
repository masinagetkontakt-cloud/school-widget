package ru.schedule.widget

import android.app.AlarmManager
import android.app.ProgressDialog
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var repo: ScheduleRepository
    private var editingTomorrow: Boolean = false
    private var isBinding: Boolean = false
    private var currentLessons: MutableList<LessonEntry> =
        MutableList(BellSchedule.slots.size) { LessonEntry() }

    private lateinit var tvSubtitle: TextView
    private lateinit var toggleDay: MaterialButtonToggleGroup
    private lateinit var toggleWidgetMode: MaterialButtonToggleGroup
    private lateinit var btnTransfer: MaterialButton
    private lateinit var lessonsContainer: LinearLayout
    private lateinit var tvCanteenStatus: TextView

    private val rowHolders = mutableListOf<RowHolder>()

    private data class RowHolder(
        val slotIndex: Int,
        val tvSubject: TextView,
        val etRoom: EditText,
        val btnClear: View
    )

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            processScheduleImage(uri, switchToTomorrow = editingTomorrow)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = ScheduleRepository(this)
        repo.checkAndRolloverIfNeeded()

        tvSubtitle = findViewById(R.id.tv_header_subtitle)
        toggleDay = findViewById(R.id.toggle_day)
        toggleWidgetMode = findViewById(R.id.toggle_widget_mode)
        btnTransfer = findViewById(R.id.btn_transfer_day)
        lessonsContainer = findViewById(R.id.lessons_container)

        setupHeaderDate()
        buildLessonRows()
        setupControls()
        loadSelectedDay()
        ScheduleWidgetProvider.updateAllWidgets(this)

        handleIncomingShareIntent(intent)
        checkBotCloudUpdates(silent = true)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            handleIncomingShareIntent(intent)
        }
    }

    private fun handleIncomingShareIntent(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val imageUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (imageUri != null) {
                toggleDay.check(R.id.btn_tab_tomorrow)
                processScheduleImage(imageUri, switchToTomorrow = true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (repo.checkAndRolloverIfNeeded()) {
            loadSelectedDay()
        }
        setupHeaderDate()
        ScheduleWidgetProvider.updateAllWidgets(this)
    }

    private fun checkBotCloudUpdates(silent: Boolean) {
        thread {
            val updated = repo.syncFromBotCloud(forceApply = !silent)
            runOnUiThread {
                if (updated) {
                    toggleDay.check(R.id.btn_tab_tomorrow)
                    loadSelectedDay()
                    ScheduleWidgetProvider.updateAllWidgets(this)
                    Toast.makeText(
                        this,
                        "Загружено новое расписание от Telegram-бота ✓",
                        Toast.LENGTH_SHORT
                    ).show()
                } else if (!silent) {
                    Toast.makeText(
                        this,
                        "Новых расписаний в боте пока нет",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun setupHeaderDate() {
        val today = LocalDate.now()
        val dayName = ScheduleCalculator.formatDayNominative(today.dayOfWeek)
        val formatter = DateTimeFormatter.ofPattern("d MMMM", Locale("ru"))
        tvSubtitle.text = "$dayName, ${today.format(formatter)}"
    }

    private fun buildLessonRows() {
        lessonsContainer.removeAllViews()
        rowHolders.clear()

        val topActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 20
            }
        }

        val canteenCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(28, 24, 24, 24)
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(this@MainActivity, R.color.surface_card))
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = 12
            }
            setOnClickListener {
                showCanteenPickerDialog()
            }
        }

        val tvCanteenTitle = TextView(this).apply {
            text = "🍽️ Обед"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        tvCanteenStatus = TextView(this).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
        }

        canteenCard.addView(tvCanteenTitle)
        canteenCard.addView(tvCanteenStatus)

        val botSyncCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(26, 24, 26, 24)
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(this@MainActivity, R.color.surface_card))
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = 12
            }
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Проверяю Telegram-бота...", Toast.LENGTH_SHORT).show()
                checkBotCloudUpdates(silent = false)
            }
        }

        val tvBotSync = TextView(this).apply {
            text = "✈️ Из бота"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        botSyncCard.addView(tvBotSync)

        val photoScanCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(26, 24, 26, 24)
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(this@MainActivity, R.color.surface_card))
                cornerRadius = 36f
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                pickImageLauncher.launch("image/*")
            }
        }

        val tvPhotoScan = TextView(this).apply {
            text = "📷 Фото"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        photoScanCard.addView(tvPhotoScan)

        topActionsRow.addView(canteenCard)
        topActionsRow.addView(botSyncCard)
        topActionsRow.addView(photoScanCard)
        lessonsContainer.addView(topActionsRow)

        val inflater = LayoutInflater.from(this)
        for ((index, slot) in BellSchedule.slots.withIndex()) {
            val rowView = inflater.inflate(R.layout.item_lesson_row, lessonsContainer, false)
            val tvNum = rowView.findViewById<TextView>(R.id.tv_slot_number)
            val tvTime = rowView.findViewById<TextView>(R.id.tv_slot_time)
            val tvSubject = rowView.findViewById<TextView>(R.id.tv_subject_picker)
            val etRoom = rowView.findViewById<EditText>(R.id.et_room)
            val btnClear = rowView.findViewById<View>(R.id.btn_clear_row)

            tvNum.text = slot.number.toString()
            tvTime.text = slot.rangeFormatted()

            tvSubject.setOnClickListener {
                showSubjectPicker(index)
            }

            etRoom.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (isBinding) return
                    val newRoom = s?.toString()?.trim() ?: ""
                    val old = currentLessons[index]
                    if (old.room != newRoom) {
                        currentLessons[index] = old.copy(room = newRoom)
                        saveAndRefreshWidget()
                    }
                }
            })

            btnClear.setOnClickListener {
                currentLessons[index] = LessonEntry()
                bindRow(rowHolders[index], currentLessons[index])
                saveAndRefreshWidget()
            }

            lessonsContainer.addView(rowView)
            rowHolders.add(RowHolder(index, tvSubject, etRoom, btnClear))
        }
    }

    private fun processScheduleImage(uri: Uri, switchToTomorrow: Boolean) {
        val workerUrl = repo.getWorkerUrl()
        val targetClass = repo.getClassName()
        @Suppress("DEPRECATION")
        val progress = ProgressDialog(this).apply {
            setMessage("Ищу расписание для «$targetClass»...")
            setCancelable(false)
            show()
        }

        thread {
            try {
                val base64Image = encodeUriToScaledBase64(uri)
                val payload = JSONObject().apply {
                    put("imageBase64", base64Image)
                    put("mimeType", "image/jpeg")
                    put("className", targetClass)
                }

                val url = URL(workerUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connectTimeout = 25000
                    readTimeout = 35000
                    doOutput = true
                }

                conn.outputStream.use { os ->
                    os.write(payload.toString().toByteArray(Charsets.UTF_8))
                }

                val code = conn.responseCode
                val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }

                if (code !in 200..299) {
                    throw RuntimeException("Ошибка сервера ($code): $respText")
                }

                val parsedJson = JSONObject(respText)
                if (parsedJson.has("error")) {
                    throw RuntimeException(parsedJson.getString("error"))
                }

                val newLessons = MutableList(BellSchedule.slots.size) { LessonEntry() }
                val lessonsArr = parsedJson.optJSONArray("lessons")
                if (lessonsArr != null) {
                    for (i in 0 until lessonsArr.length()) {
                        val obj = lessonsArr.getJSONObject(i)
                        val num = obj.optInt("number", i + 1)
                        val slotIdx = num - 1
                        if (slotIdx in newLessons.indices) {
                            val rawSubj = obj.optString("subject", "").trim()
                            val rawRoom = obj.optString("room", "").trim()
                            if (rawSubj.isNotEmpty()) {
                                val matched = SubjectCatalog.subjects.firstOrNull {
                                    it.name.equals(rawSubj, ignoreCase = true)
                                }
                                val finalSubj = matched?.name ?: rawSubj
                                val finalRoom = rawRoom.ifEmpty { matched?.defaultRoom ?: "" }
                                newLessons[slotIdx] = LessonEntry(finalSubj, finalRoom)
                            }
                        }
                    }
                }

                val canteenStr = parsedJson.optString("canteenTime", "").trim()
                val parsedCanteen: CanteenSetting? = parseCanteenTimeString(canteenStr)

                runOnUiThread {
                    progress.dismiss()
                    editingTomorrow = switchToTomorrow
                    currentLessons = newLessons
                    if (switchToTomorrow) {
                        repo.saveTomorrowLessons(newLessons)
                        if (parsedCanteen != null) repo.saveTomorrowCanteen(parsedCanteen)
                    } else {
                        repo.saveTodayLessons(newLessons)
                        if (parsedCanteen != null) repo.saveTodayCanteen(parsedCanteen)
                    }
                    updateCanteenBar()
                    bindAllRows()
                    ScheduleWidgetProvider.updateAllWidgets(this)
                    val targetLabel = if (switchToTomorrow) "Завтра" else "Сегодня"
                    Toast.makeText(
                        this,
                        "Готово! Расписание ($targetClass) загружено на «$targetLabel»",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Не удалось распознать")
                        .setMessage(e.message ?: "Неизвестная ошибка сети")
                        .setPositiveButton("Ок", null)
                        .show()
                }
            }
        }
    }

    private fun parseCanteenTimeString(raw: String): CanteenSetting? {
        val match = Regex("""(\d{1,2}):(\d{2})""").find(raw) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].toIntOrNull() ?: return null
        return when {
            h == 13 && m == 30 -> CanteenSetting(CanteenMode.USUAL, 13, 30)
            h == 12 && m == 45 -> CanteenSetting(CanteenMode.EARLY_1245, 12, 45)
            else -> CanteenSetting(CanteenMode.CUSTOM, h, m)
        }
    }

    private fun encodeUriToScaledBase64(uri: Uri): String {
        val inputStream = contentResolver.openInputStream(uri)
            ?: throw RuntimeException("Не удалось открыть файл изображения")
        val original = inputStream.use { BitmapFactory.decodeStream(it) }
            ?: throw RuntimeException("Файл не является корректным изображением")

        val maxSide = 1800
        val w = original.width
        val h = original.height
        val scaled = if (w > maxSide || h > maxSide) {
            val scale = maxSide.toFloat() / maxOf(w, h)
            Bitmap.createScaledBitmap(
                original,
                (w * scale).toInt(),
                (h * scale).toInt(),
                true
            )
        } else {
            original
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun setupControls() {
        toggleDay.check(R.id.btn_tab_today)
        toggleDay.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            editingTomorrow = (checkedId == R.id.btn_tab_tomorrow)
            updateTransferButtonLabel()
            loadSelectedDay()
        }

        val modeBtnId = when (repo.getDisplayMode()) {
            DisplayMode.AUTO -> R.id.btn_mode_auto
            DisplayMode.TODAY -> R.id.btn_mode_today
            DisplayMode.TOMORROW -> R.id.btn_mode_tomorrow
        }
        toggleWidgetMode.check(modeBtnId)
        toggleWidgetMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.btn_mode_today -> DisplayMode.TODAY
                R.id.btn_mode_tomorrow -> DisplayMode.TOMORROW
                else -> DisplayMode.AUTO
            }
            repo.setDisplayMode(mode)
            ScheduleWidgetProvider.updateAllWidgets(this)
        }

        findViewById<MaterialButton>(R.id.btn_quick_paste).setOnClickListener {
            showBulkPasteDialog()
        }

        updateTransferButtonLabel()
        btnTransfer.setOnClickListener {
            if (editingTomorrow) {
                repo.promoteTomorrowToToday()
                Toast.makeText(this, "Перенесено в «Сегодня»", Toast.LENGTH_SHORT).show()
                toggleDay.check(R.id.btn_tab_today)
            } else {
                repo.copyTodayToTomorrow()
                Toast.makeText(this, "Скопировано в «Завтра»", Toast.LENGTH_SHORT).show()
            }
            loadSelectedDay()
            ScheduleWidgetProvider.updateAllWidgets(this)
        }

        findViewById<MaterialButton>(R.id.btn_clear_day).setOnClickListener {
            val dayLabel = if (editingTomorrow) "«Завтра»" else "«Сегодня»"
            MaterialAlertDialogBuilder(this)
                .setTitle("Очистить $dayLabel?")
                .setMessage("Все уроки на этот день будут удалены.")
                .setPositiveButton("Очистить") { _, _ ->
                    currentLessons = MutableList(BellSchedule.slots.size) { LessonEntry() }
                    bindAllRows()
                    saveAndRefreshWidget()
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        findViewById<View>(R.id.btn_settings).setOnClickListener {
            showToolsMenu()
        }
    }

    private fun updateTransferButtonLabel() {
        btnTransfer.text = if (editingTomorrow) {
            "На сегодня"
        } else {
            "В завтра"
        }
    }

    private fun loadSelectedDay() {
        val loaded = if (editingTomorrow) {
            repo.getTomorrowLessons()
        } else {
            repo.getTodayLessons()
        }
        currentLessons = loaded.toMutableList()
        updateCanteenBar()
        bindAllRows()
    }

    private fun updateCanteenBar() {
        val setting = if (editingTomorrow) repo.getTomorrowCanteen() else repo.getTodayCanteen()
        val shortLabel = when (setting.mode) {
            CanteenMode.USUAL -> "13:30"
            CanteenMode.EARLY_1245 -> "12:45"
            CanteenMode.CUSTOM -> String.format(
                Locale.US,
                "%02d:%02d",
                setting.customHour,
                setting.customMinute
            )
            CanteenMode.NONE -> "Нет"
        }
        tvCanteenStatus.text = "$shortLabel ▾"
    }

    private fun showCanteenPickerDialog() {
        val current = if (editingTomorrow) repo.getTomorrowCanteen() else repo.getTodayCanteen()
        val options = arrayOf(
            "🍽️ Как обычно (13:30)",
            "🥪 В 12:45",
            "🕒 Своё время...",
            "🚫 Без столовой"
        )
        val checkedIdx = when (current.mode) {
            CanteenMode.USUAL -> 0
            CanteenMode.EARLY_1245 -> 1
            CanteenMode.CUSTOM -> 2
            CanteenMode.NONE -> 3
        }
        val dayLabel = if (editingTomorrow) "Завтра" else "Сегодня"

        MaterialAlertDialogBuilder(this)
            .setTitle("Столовая на «$dayLabel»")
            .setSingleChoiceItems(options, checkedIdx) { dialog, which ->
                dialog.dismiss()
                when (which) {
                    0 -> saveCanteenForCurrentTab(CanteenSetting(CanteenMode.USUAL, 13, 30))
                    1 -> saveCanteenForCurrentTab(CanteenSetting(CanteenMode.EARLY_1245, 12, 45))
                    2 -> {
                        val initH = if (current.mode == CanteenMode.CUSTOM) current.customHour else 13
                        val initM = if (current.mode == CanteenMode.CUSTOM) current.customMinute else 30
                        TimePickerDialog(
                            this,
                            { _, hourOfDay, minute ->
                                saveCanteenForCurrentTab(
                                    CanteenSetting(CanteenMode.CUSTOM, hourOfDay, minute)
                                )
                            },
                            initH,
                            initM,
                            true
                        ).show()
                    }
                    3 -> saveCanteenForCurrentTab(CanteenSetting(CanteenMode.NONE))
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun saveCanteenForCurrentTab(setting: CanteenSetting) {
        if (editingTomorrow) {
            repo.saveTomorrowCanteen(setting)
        } else {
            repo.saveTodayCanteen(setting)
        }
        updateCanteenBar()
        ScheduleWidgetProvider.updateAllWidgets(this)
        Toast.makeText(this, "Столовая: ${setting.formatLabel()}", Toast.LENGTH_SHORT).show()
    }

    private fun bindAllRows() {
        isBinding = true
        for (i in rowHolders.indices) {
            bindRow(rowHolders[i], currentLessons.getOrNull(i) ?: LessonEntry())
        }
        isBinding = false
    }

    private fun bindRow(holder: RowHolder, entry: LessonEntry) {
        val wasBinding = isBinding
        isBinding = true
        if (entry.isEmpty) {
            holder.tvSubject.text = "Выбрать урок..."
            holder.tvSubject.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            holder.btnClear.visibility = View.INVISIBLE
        } else {
            val emoji = SubjectCatalog.emojiFor(entry.subject)
            holder.tvSubject.text = "$emoji ${entry.subject}"
            holder.tvSubject.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            holder.btnClear.visibility = View.VISIBLE
        }

        if (holder.etRoom.text.toString() != entry.room) {
            holder.etRoom.setText(entry.room)
        }
        isBinding = wasBinding
    }

    private fun saveAndRefreshWidget() {
        if (editingTomorrow) {
            repo.saveTomorrowLessons(currentLessons)
        } else {
            repo.saveTodayLessons(currentLessons)
        }
        ScheduleWidgetProvider.updateAllWidgets(this)
    }

    private fun showSubjectPicker(slotIndex: Int) {
        val dialog = BottomSheetDialog(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 48)
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.surface_card))
        }

        val slot = BellSchedule.slots[slotIndex]
        val title = TextView(this).apply {
            text = "${slot.number}-й урок (${slot.rangeFormatted()})"
            textSize = 18f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(8, 0, 8, 24)
        }
        container.addView(title)

        val recycler = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val items = SubjectCatalog.subjects + listOf(
            SubjectPreset("Свой предмет...", "Свой", "✏️", ""),
            SubjectPreset("Окно (нет урока)", "Нет урока", "☕", "")
        )

        recycler.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val view = LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_subject_chip, parent, false)
                return object : RecyclerView.ViewHolder(view) {}
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val preset = items[position]
                val tvTitle = holder.itemView.findViewById<TextView>(R.id.tv_chip_title)
                val tvRoom = holder.itemView.findViewById<TextView>(R.id.tv_chip_room)

                tvTitle.text = "${preset.emoji} ${preset.name}"
                if (preset.defaultRoom.isNotEmpty()) {
                    tvRoom.text = SubjectCatalog.formatRoom(preset.defaultRoom)
                    tvRoom.visibility = View.VISIBLE
                } else {
                    tvRoom.visibility = View.GONE
                }

                holder.itemView.setOnClickListener {
                    dialog.dismiss()
                    when (preset.name) {
                        "Окно (нет урока)" -> {
                            currentLessons[slotIndex] = LessonEntry()
                            bindRow(rowHolders[slotIndex], currentLessons[slotIndex])
                            saveAndRefreshWidget()
                        }
                        "Свой предмет..." -> {
                            showCustomSubjectDialog(slotIndex)
                        }
                        else -> {
                            currentLessons[slotIndex] = LessonEntry(
                                subject = preset.name,
                                room = preset.defaultRoom
                            )
                            bindRow(rowHolders[slotIndex], currentLessons[slotIndex])
                            saveAndRefreshWidget()
                        }
                    }
                }
            }
        }

        container.addView(recycler)
        dialog.setContentView(container)
        dialog.show()
    }

    private fun showCustomSubjectDialog(slotIndex: Int) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(52, 24, 52, 8)
        }
        val etName = EditText(this).apply {
            hint = "Название предмета"
            setText(currentLessons[slotIndex].subject)
        }
        val etRoom = EditText(this).apply {
            hint = "Кабинет (необязательно)"
            setText(currentLessons[slotIndex].room)
        }
        layout.addView(etName)
        layout.addView(etRoom)

        MaterialAlertDialogBuilder(this)
            .setTitle("Свой предмет")
            .setView(layout)
            .setPositiveButton("Сохранить") { _, _ ->
                val name = etName.text.toString().trim()
                val room = etRoom.text.toString().trim()
                currentLessons[slotIndex] = LessonEntry(name, room)
                bindRow(rowHolders[slotIndex], currentLessons[slotIndex])
                saveAndRefreshWidget()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showBulkPasteDialog() {
        val et = EditText(this).apply {
            hint = listOf(
                "Вставь список уроков (каждый с новой строки):",
                "1. Алгебра",
                "2. Русский",
                "3. Физика 32",
                "4. Физра"
            ).joinToString("\n")
            minLines = 7
            gravity = Gravity.TOP
            setPadding(48, 32, 48, 32)
        }
        val dayName = if (editingTomorrow) "Завтра" else "Сегодня"

        MaterialAlertDialogBuilder(this)
            .setTitle("Быстрый ввод на «$dayName»")
            .setMessage("Предметы и стандартные кабинеты определятся автоматически. Можно указать другой кабинет в конце строки.")
            .setView(et)
            .setPositiveButton("Заполнить") { _, _ ->
                val text = et.text.toString()
                if (text.isNotBlank()) {
                    currentLessons = SubjectCatalog.parseBulkSchedule(text).toMutableList()
                    bindAllRows()
                    saveAndRefreshWidget()
                    Toast.makeText(this, "Расписание обновлено", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showToolsMenu() {
        val options = arrayOf(
            "✈️ Проверить расписание из Telegram-бота",
            "🎓 Класс для поиска (${repo.getClassName()})",
            "🌐 Сервер распознавания (Cloudflare)",
            "🍽️ Время столовой",
            "🎨 Цвет и фон виджета",
            "📌 Добавить виджет на рабочий стол",
            "🔔 Посмотреть расписание звонков",
            "🔋 Разрешить фоновую работу (важно для таймера)",
            "⏰ Проверить разрешение точных будильников"
        )

        MaterialAlertDialogBuilder(this)
            .setTitle("Настройки и инструменты")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> checkBotCloudUpdates(silent = false)
                    1 -> showClassNameDialog()
                    2 -> showWorkerUrlDialog()
                    3 -> showCanteenPickerDialog()
                    4 -> showThemePickerDialog()
                    5 -> requestPinWidget()
                    6 -> showBellScheduleDialog()
                    7 -> requestIgnoreBatteryOptimization()
                    8 -> openExactAlarmSettings()
                }
            }
            .show()
    }

    private fun showWorkerUrlDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(52, 24, 52, 8)
        }
        val etUrl = EditText(this).apply {
            hint = "https://school-schedule-ai.masinagetkontakt.workers.dev"
            setText(repo.getWorkerUrl())
        }
        container.addView(etUrl)

        MaterialAlertDialogBuilder(this)
            .setTitle("Сервер распознавания (без VPN)")
            .setMessage("Ссылка уже вшита автоматически, менять не нужно:")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                repo.setWorkerUrl(etUrl.text.toString())
                Toast.makeText(this, "Ссылка сохранена ✓", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showClassNameDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(52, 24, 52, 8)
        }
        val etClass = EditText(this).apply {
            hint = "Например: 10А тех"
            setText(repo.getClassName())
        }
        container.addView(etClass)

        MaterialAlertDialogBuilder(this)
            .setTitle("Какой класс искать")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                repo.setClassName(etClass.text.toString())
                Toast.makeText(this, "Класс: ${repo.getClassName()}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showThemePickerDialog() {
        val themes = WidgetTheme.values()
        val titles = themes.map { it.title }.toTypedArray()
        val currentIdx = themes.indexOf(repo.getWidgetTheme()).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle("Цвет и фон виджета")
            .setSingleChoiceItems(titles, currentIdx) { dialog, which ->
                repo.setWidgetTheme(themes[which])
                ScheduleWidgetProvider.updateAllWidgets(this)
                dialog.dismiss()
                Toast.makeText(this, "Цвет виджета обновлён", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun requestPinWidget() {
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, ScheduleWidgetProvider::class.java)
        if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(provider, null, null)
        } else {
            Toast.makeText(
                this,
                "Зажми пустое место на рабочем столе → Виджеты → Уроки",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showBellScheduleDialog() {
        val text = BellSchedule.slots.joinToString("\n") { slot ->
            "${slot.number} урок:   ${slot.rangeFormatted()}"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Расписание звонков")
            .setMessage(text)
            .setPositiveButton("Ок", null)
            .show()
    }

    private fun requestIgnoreBatteryOptimization() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Фоновая работа уже разрешена ✓", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Открой Настройки → Приложения → Уроки → Батарея → Без ограничений", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (am.canScheduleExactAlarms()) {
                Toast.makeText(this, "Точные будильники уже включены ✓", Toast.LENGTH_SHORT).show()
            } else {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(this, "Включи точные будильники в настройках приложения", Toast.LENGTH_LONG).show()
                }
            }
        } else {
            Toast.makeText(this, "На этой версии Android разрешение не требуется ✓", Toast.LENGTH_SHORT).show()
        }
    }
}
