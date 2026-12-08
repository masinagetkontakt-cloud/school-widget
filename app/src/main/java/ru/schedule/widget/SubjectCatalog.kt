package ru.schedule.widget

data class SubjectPreset(
    val name: String,
    val shortName: String,
    val emoji: String,
    val defaultRoom: String,
    val aliases: List<String> = emptyList()
)

object SubjectCatalog {
    val subjects: List<SubjectPreset> = listOf(
        SubjectPreset(
            name = "Классный час",
            shortName = "Классный час",
            emoji = "💬",
            defaultRoom = "66",
            aliases = listOf("кл час", "кл. час", "классный", "разговор о важном", "ров", "кч")
        ),
        SubjectPreset(
            name = "Алгебра",
            shortName = "Алгебра",
            emoji = "📈",
            defaultRoom = "45",
            aliases = listOf("алг", "алгебра и начала", "математика")
        ),
        SubjectPreset(
            name = "Геометрия",
            shortName = "Геометрия",
            emoji = "📐",
            defaultRoom = "45",
            aliases = listOf("геом", "геометр")
        ),
        SubjectPreset(
            name = "Вероятность",
            shortName = "ВиС",
            emoji = "🎲",
            defaultRoom = "45",
            aliases = listOf("вис", "вероятность и статистика", "статистика", "вер")
        ),
        SubjectPreset(
            name = "Русский язык",
            shortName = "Русский",
            emoji = "✍️",
            defaultRoom = "66",
            aliases = listOf("русский", "рус", "рус яз", "рус. яз")
        ),
        SubjectPreset(
            name = "Литература",
            shortName = "Литература",
            emoji = "📖",
            defaultRoom = "66",
            aliases = listOf("лит", "литра", "литер")
        ),
        SubjectPreset(
            name = "Родной русский",
            shortName = "Род. русский",
            emoji = "✒️",
            defaultRoom = "66",
            aliases = listOf("родной язык", "род рус", "род. рус", "родной (русский) язык", "родной")
        ),
        SubjectPreset(
            name = "Родная литература",
            shortName = "Род. лит-ра",
            emoji = "📚",
            defaultRoom = "66",
            aliases = listOf("род лит", "род. лит", "родная лит", "родная (русская) лит", "родная")
        ),
        SubjectPreset(
            name = "Физика",
            shortName = "Физика",
            emoji = "⚡",
            defaultRoom = "30",
            aliases = listOf("физ", "физика")
        ),
        SubjectPreset(
            name = "Информатика",
            shortName = "Информатика",
            emoji = "💻",
            defaultRoom = "36",
            aliases = listOf("инф", "инфа", "икт")
        ),
        SubjectPreset(
            name = "Химия",
            shortName = "Химия",
            emoji = "🧪",
            defaultRoom = "52",
            aliases = listOf("хим")
        ),
        SubjectPreset(
            name = "Биология",
            shortName = "Биология",
            emoji = "🧬",
            defaultRoom = "57",
            aliases = listOf("био", "биол")
        ),
        SubjectPreset(
            name = "География",
            shortName = "География",
            emoji = "🌍",
            defaultRoom = "42",
            aliases = listOf("гео", "геогр")
        ),
        SubjectPreset(
            name = "История",
            shortName = "История",
            emoji = "🏛️",
            defaultRoom = "64",
            aliases = listOf("ист")
        ),
        SubjectPreset(
            name = "Обществознание",
            shortName = "Общество",
            emoji = "⚖️",
            defaultRoom = "44",
            aliases = listOf("общ", "общество", "обществ")
        ),
        SubjectPreset(
            name = "Английский",
            shortName = "Английский",
            emoji = "🇬🇧",
            defaultRoom = "65",
            aliases = listOf("англ", "ин яз", "иняз", "иностранный", "english")
        ),
        SubjectPreset(
            name = "ОБЗР",
            shortName = "ОБЗР",
            emoji = "🛡️",
            defaultRoom = "23",
            aliases = listOf("обж", "основы безопасности", "безопасность")
        ),
        SubjectPreset(
            name = "Физкультура",
            shortName = "Физкультура",
            emoji = "🏃",
            defaultRoom = "спортзал",
            aliases = listOf("физра", "физ-ра", "фк", "физическая культура")
        )
    )

    fun findByName(name: String): SubjectPreset? {
        val clean = name.trim().lowercase()
        if (clean.isEmpty()) return null
        return subjects.firstOrNull { preset ->
            preset.name.lowercase() == clean || preset.shortName.lowercase() == clean
        }
    }

    fun matchFromText(rawText: String): SubjectPreset? {
        val clean = rawText.trim().lowercase()
        if (clean.isEmpty()) return null

        // Check exact or alias matches first (preferring longer aliases like "родной русский" over "русский")
        val scored = subjects.mapNotNull { preset ->
            val keys = (listOf(preset.name.lowercase(), preset.shortName.lowercase()) + preset.aliases)
                .sortedByDescending { it.length }
            val matchedKey = keys.firstOrNull { key ->
                clean == key || clean.startsWith("$key ") || clean.contains(key)
            }
            if (matchedKey != null) {
                val exactBonus = if (clean == matchedKey) 100 else 0
                preset to (matchedKey.length + exactBonus)
            } else {
                null
            }
        }
        return scored.maxByOrNull { it.second }?.first
    }

    fun emojiFor(subjectName: String): String {
        return findByName(subjectName)?.emoji
            ?: matchFromText(subjectName)?.emoji
            ?: "📘"
    }

    fun shortNameFor(subjectName: String): String {
        return findByName(subjectName)?.shortName ?: subjectName
    }

    fun formatRoom(rawRoom: String): String {
        val trimmed = rawRoom.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.first().isDigit()) {
            "каб. $trimmed"
        } else {
            trimmed
        }
    }

    fun parseBulkSchedule(input: String): List<LessonEntry> {
        val result = MutableList(BellSchedule.slots.size) { LessonEntry() }
        val lines = input.lines().map { it.trim() }.filter { it.isNotEmpty() }

        var autoIndex = 0
        val numberedRegex = Regex("^([1-9])\s*[.)\-:]\s*(.+)$")
        val trailingRoomRegex = Regex("^(.*?)(?:\s+(?:каб\.?\s*)?(\d+[а-яА-Яa-zA-Z]?|спортзал))$", RegexOption.IGNORE_CASE)

        for (line in lines) {
            var slotIdx = autoIndex
            var body = line

            val numMatch = numberedRegex.matchEntire(line)
            if (numMatch != null) {
                slotIdx = numMatch.groupValues[1].toInt() - 1
                body = numMatch.groupValues[2].trim()
            }

            if (slotIdx !in result.indices) continue
            autoIndex = slotIdx + 1

            val lowerBody = body.lowercase()
            if (lowerBody == "-" || lowerBody == "—" || lowerBody.contains("окно") || lowerBody == "нет" || lowerBody == "нет урока") {
                result[slotIdx] = LessonEntry("", "")
                continue
            }

            var explicitRoom = ""
            var subjectPart = body
            val roomMatch = trailingRoomRegex.matchEntire(body)
            if (roomMatch != null && roomMatch.groupValues[1].trim().isNotEmpty()) {
                subjectPart = roomMatch.groupValues[1].trim()
                explicitRoom = roomMatch.groupValues[2].trim()
            }

            val preset = matchFromText(subjectPart)
            if (preset != null) {
                val room = explicitRoom.ifEmpty { preset.defaultRoom }
                result[slotIdx] = LessonEntry(preset.name, room)
            } else {
                val cleanName = subjectPart.replaceFirstChar { it.uppercase() }
                result[slotIdx] = LessonEntry(cleanName, explicitRoom)
            }
        }
        return result
    }
}
