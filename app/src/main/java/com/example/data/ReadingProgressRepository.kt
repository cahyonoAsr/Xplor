package com.example.data

import android.content.Context
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

@Immutable
data class ReadingChapterMarker(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val positionIndex: Int,
    val positionLabel: String,
    val isRead: Boolean = true,
    val note: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Immutable
data class DocumentReadingState(
    val filePath: String,
    val fileName: String,
    val unitLabel: String = "Hal",
    val lastPositionIndex: Int = 0,
    val totalUnits: Int = 1,
    val readUnitIndices: Set<Int> = emptySet(),
    val chapters: List<ReadingChapterMarker> = emptyList(),
    val isCompleted: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val readChapterCount: Int
        get() = chapters.count { it.isRead }

    val lastReadChapter: ReadingChapterMarker?
        get() = chapters
            .filter { it.isRead }
            .maxWithOrNull(compareBy<ReadingChapterMarker> { it.positionIndex }.thenBy { it.updatedAtMs })

    val progressPercent: Int
        get() {
            if (isCompleted) return 100
            val safeTotal = totalUnits.coerceAtLeast(1)
            val maxReadUnit = readUnitIndices.maxOrNull()?.plus(1) ?: 0
            val maxReadChapterUnit = chapters.filter { it.isRead }.maxOfOrNull { it.positionIndex + 1 } ?: 0
            val fromPos = if (lastPositionIndex > 0 || readUnitIndices.isNotEmpty() || maxReadChapterUnit > 0) {
                maxOf(lastPositionIndex + 1, maxReadUnit, maxReadChapterUnit)
            } else {
                0
            }
            val unitPct = ((fromPos.toFloat() / safeTotal.toFloat()) * 100f).toInt().coerceIn(0, 100)
            if (chapters.isNotEmpty()) {
                val chapterPct = ((readChapterCount.toFloat() / chapters.size.toFloat()) * 100f).toInt().coerceIn(0, 100)
                return maxOf(unitPct, chapterPct)
            }
            return unitPct
        }

    val hasAnyProgress: Boolean
        get() = isCompleted || chapters.any { it.isRead } || readUnitIndices.isNotEmpty() || lastPositionIndex > 0

    val nextSuggestedChapterTitle: String
        get() {
            val regex = Regex("(?i)\\bbab\\s*(\\d+)")
            val maxNum = chapters.mapNotNull { ch ->
                regex.find(ch.title)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }.maxOrNull() ?: chapters.size
            return "Bab ${maxNum + 1}"
        }

    val shortBadgeText: String?
        get() {
            if (!hasAnyProgress) return null
            if (isCompleted) return "Selesai dibaca"
            val ch = lastReadChapter
            if (ch != null) {
                return if (totalUnits > 1 && progressPercent in 1..99) {
                    "${ch.title} · $progressPercent%"
                } else {
                    ch.title
                }
            }
            val pct = progressPercent
            return if (totalUnits > 1) {
                "$unitLabel ${lastPositionIndex + 1}/$totalUnits ($pct%)"
            } else {
                "Sudah dibaca"
            }
        }
}

data class DetectedChapterCandidate(
    val title: String,
    val positionIndex: Int,
    val positionLabel: String
)

object ReadingProgressRepository {
    private const val FILE_NAME = "xplor_reading_progress_v1.json"
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progressMap = MutableStateFlow<Map<String, DocumentReadingState>>(emptyMap())
    val progressFlow: StateFlow<Map<String, DocumentReadingState>> = _progressMap.asStateFlow()

    @Volatile
    private var storageFile: File? = null

    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            storageFile = file
            if (file.exists()) {
                val loaded = runCatching { parseJson(file.readText()) }.getOrDefault(emptyMap())
                _progressMap.value = loaded
            }
            initialized = true
        }
    }

    fun getState(filePath: String): DocumentReadingState? = _progressMap.value[filePath]

    fun updateLastPosition(
        context: Context,
        filePath: String,
        fileName: String,
        unitLabel: String,
        positionIndex: Int,
        totalUnits: Int
    ) {
        ensureInitialized(context)
        val safeTotal = totalUnits.coerceAtLeast(1)
        val safePos = positionIndex.coerceIn(0, safeTotal - 1)
        mutate(filePath, fileName, unitLabel, safeTotal) { current ->
            if (current.lastPositionIndex == safePos && current.totalUnits == safeTotal) {
                return@mutate current
            }
            current.copy(
                lastPositionIndex = safePos,
                totalUnits = safeTotal,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun toggleUnitRead(
        context: Context,
        filePath: String,
        fileName: String,
        unitLabel: String,
        positionIndex: Int,
        totalUnits: Int
    ) {
        ensureInitialized(context)
        val safeTotal = totalUnits.coerceAtLeast(1)
        val safePos = positionIndex.coerceIn(0, safeTotal - 1)
        mutate(filePath, fileName, unitLabel, safeTotal) { current ->
            val nextSet = current.readUnitIndices.toMutableSet()
            if (safePos in nextSet) {
                nextSet.remove(safePos)
            } else {
                nextSet.add(safePos)
            }
            current.copy(
                lastPositionIndex = maxOf(current.lastPositionIndex, safePos),
                totalUnits = safeTotal,
                readUnitIndices = nextSet,
                isCompleted = current.isCompleted && nextSet.size >= safeTotal,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun markUpToCurrentAsRead(
        context: Context,
        filePath: String,
        fileName: String,
        unitLabel: String,
        upToIndex: Int,
        totalUnits: Int
    ) {
        ensureInitialized(context)
        val safeTotal = totalUnits.coerceAtLeast(1)
        val safePos = upToIndex.coerceIn(0, safeTotal - 1)
        mutate(filePath, fileName, unitLabel, safeTotal) { current ->
            val nextSet = current.readUnitIndices.toMutableSet()
            for (i in 0..safePos) nextSet.add(i)
            current.copy(
                lastPositionIndex = safePos,
                totalUnits = safeTotal,
                readUnitIndices = nextSet,
                isCompleted = nextSet.size >= safeTotal,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun addOrUpdateChapterMarker(
        context: Context,
        filePath: String,
        fileName: String,
        unitLabel: String,
        title: String,
        positionIndex: Int,
        totalUnits: Int,
        note: String = "",
        isRead: Boolean = true
    ) {
        ensureInitialized(context)
        val safeTotal = totalUnits.coerceAtLeast(1)
        val safePos = positionIndex.coerceIn(0, safeTotal - 1)
        val cleanTitle = title.trim().ifEmpty { "Bab 1" }
        val posLabel = "$unitLabel ${safePos + 1}"
        mutate(filePath, fileName, unitLabel, safeTotal) { current ->
            val existingIdx = current.chapters.indexOfFirst {
                it.title.equals(cleanTitle, ignoreCase = true) ||
                    (it.positionIndex == safePos && it.title.equals(cleanTitle, ignoreCase = true))
            }
            val updatedChapters = current.chapters.toMutableList()
            val marker = ReadingChapterMarker(
                id = if (existingIdx >= 0) updatedChapters[existingIdx].id else UUID.randomUUID().toString(),
                title = cleanTitle,
                positionIndex = safePos,
                positionLabel = posLabel,
                isRead = isRead,
                note = note.trim(),
                updatedAtMs = System.currentTimeMillis()
            )
            if (existingIdx >= 0) {
                updatedChapters[existingIdx] = marker
            } else {
                updatedChapters.add(marker)
            }
            updatedChapters.sortWith(compareBy<ReadingChapterMarker> { it.positionIndex }.thenBy { it.updatedAtMs })
            val nextReadUnits = current.readUnitIndices.toMutableSet()
            if (isRead) nextReadUnits.add(safePos)
            current.copy(
                lastPositionIndex = safePos,
                totalUnits = safeTotal,
                readUnitIndices = nextReadUnits,
                chapters = updatedChapters,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun importDetectedChapters(
        context: Context,
        filePath: String,
        fileName: String,
        unitLabel: String,
        totalUnits: Int,
        candidates: List<DetectedChapterCandidate>
    ) {
        if (candidates.isEmpty()) return
        ensureInitialized(context)
        val safeTotal = totalUnits.coerceAtLeast(1)
        mutate(filePath, fileName, unitLabel, safeTotal) { current ->
            val existing = current.chapters.toMutableList()
            for (cand in candidates) {
                val dup = existing.any {
                    it.positionIndex == cand.positionIndex || it.title.equals(cand.title, ignoreCase = true)
                }
                if (!dup) {
                    existing.add(
                        ReadingChapterMarker(
                            title = cand.title,
                            positionIndex = cand.positionIndex.coerceIn(0, safeTotal - 1),
                            positionLabel = cand.positionLabel,
                            isRead = false
                        )
                    )
                }
            }
            existing.sortBy { it.positionIndex }
            current.copy(
                totalUnits = safeTotal,
                chapters = existing,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun toggleChapterRead(
        context: Context,
        filePath: String,
        chapterId: String
    ) {
        ensureInitialized(context)
        val existing = _progressMap.value[filePath] ?: return
        val updatedChapters = existing.chapters.map { ch ->
            if (ch.id == chapterId) ch.copy(isRead = !ch.isRead, updatedAtMs = System.currentTimeMillis()) else ch
        }
        val toggled = updatedChapters.firstOrNull { it.id == chapterId }
        val nextUnits = existing.readUnitIndices.toMutableSet()
        if (toggled != null) {
            if (toggled.isRead) nextUnits.add(toggled.positionIndex) else nextUnits.remove(toggled.positionIndex)
        }
        val allChaptersRead = updatedChapters.isNotEmpty() && updatedChapters.all { it.isRead }
        val next = existing.copy(
            chapters = updatedChapters,
            readUnitIndices = nextUnits,
            lastPositionIndex = if (toggled?.isRead == true) maxOf(existing.lastPositionIndex, toggled.positionIndex) else existing.lastPositionIndex,
            isCompleted = allChaptersRead || existing.isCompleted,
            updatedAtMs = System.currentTimeMillis()
        )
        commit(filePath, next)
    }

    fun deleteChapterMarker(
        context: Context,
        filePath: String,
        chapterId: String
    ) {
        ensureInitialized(context)
        val existing = _progressMap.value[filePath] ?: return
        val next = existing.copy(
            chapters = existing.chapters.filterNot { it.id == chapterId },
            updatedAtMs = System.currentTimeMillis()
        )
        commit(filePath, next)
    }

    fun setDocumentCompleted(
        context: Context,
        filePath: String,
        fileName: String,
        unitLabel: String,
        totalUnits: Int,
        completed: Boolean
    ) {
        ensureInitialized(context)
        val safeTotal = totalUnits.coerceAtLeast(1)
        mutate(filePath, fileName, unitLabel, safeTotal) { current ->
            val updatedChapters = if (completed) {
                current.chapters.map { it.copy(isRead = true) }
            } else {
                current.chapters
            }
            current.copy(
                totalUnits = safeTotal,
                isCompleted = completed,
                chapters = updatedChapters,
                lastPositionIndex = if (completed) safeTotal - 1 else current.lastPositionIndex,
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun resetProgress(context: Context, filePath: String) {
        ensureInitialized(context)
        _progressMap.update { it - filePath }
        persistAsync()
    }

    fun detectChaptersFromDocx(paragraphs: List<DocParagraph>): List<DetectedChapterCandidate> {
        val chapterRegex = Regex("(?i)^(bab|bagian|chapter|pasal|modul|unit|sesi)\\s+([ivxlcdm]+|\\d+)(\\b.*)?$")
        val out = mutableListOf<DetectedChapterCandidate>()
        paragraphs.forEachIndexed { index, para ->
            val text = para.text.trim()
            if (text.isEmpty() || text.length > 90) return@forEachIndexed
            val isMatch = para.headingLevel in 1..2 || chapterRegex.matches(text)
            if (isMatch) {
                out.add(
                    DetectedChapterCandidate(
                        title = text.take(48),
                        positionIndex = index,
                        positionLabel = "Paragraf ${index + 1}"
                    )
                )
            }
        }
        return out.take(60)
    }

    fun detectChaptersFromText(content: String): List<DetectedChapterCandidate> {
        val chapterRegex = Regex("(?i)^(#{1,3}\\s+)?(bab|bagian|chapter|pasal|modul|unit|sesi)\\s+([ivxlcdm]+|\\d+)(\\b.*)?$")
        val mdHeadingRegex = Regex("^#{1,2}\\s+(.+)$")
        val out = mutableListOf<DetectedChapterCandidate>()
        content.lines().forEachIndexed { index, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.length > 90) return@forEachIndexed
            when {
                chapterRegex.matches(line) -> {
                    out.add(
                        DetectedChapterCandidate(
                            title = line.removePrefix("###").removePrefix("##").removePrefix("#").trim().take(48),
                            positionIndex = index,
                            positionLabel = "Baris ${index + 1}"
                        )
                    )
                }
                mdHeadingRegex.matches(line) -> {
                    val title = mdHeadingRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    if (title.isNotEmpty()) {
                        out.add(
                            DetectedChapterCandidate(
                                title = title.take(48),
                                positionIndex = index,
                                positionLabel = "Baris ${index + 1}"
                            )
                        )
                    }
                }
            }
        }
        return out.take(60)
    }

    private fun mutate(
        filePath: String,
        fileName: String,
        unitLabel: String,
        totalUnits: Int,
        transform: (DocumentReadingState) -> DocumentReadingState
    ) {
        val current = _progressMap.value[filePath] ?: DocumentReadingState(
            filePath = filePath,
            fileName = fileName,
            unitLabel = unitLabel,
            totalUnits = totalUnits
        )
        val updated = transform(current)
        if (updated != current || !_progressMap.value.containsKey(filePath)) {
            commit(filePath, updated)
        }
    }

    private fun commit(filePath: String, state: DocumentReadingState) {
        _progressMap.update { map -> map + (filePath to state) }
        persistAsync()
    }

    private fun persistAsync() {
        val file = storageFile ?: return
        val snapshot = _progressMap.value
        ioScope.launch {
            runCatching {
                val root = JSONObject()
                val itemsArr = JSONArray()
                snapshot.values.forEach { state ->
                    val obj = JSONObject().apply {
                        put("filePath", state.filePath)
                        put("fileName", state.fileName)
                        put("unitLabel", state.unitLabel)
                        put("lastPositionIndex", state.lastPositionIndex)
                        put("totalUnits", state.totalUnits)
                        put("isCompleted", state.isCompleted)
                        put("updatedAtMs", state.updatedAtMs)
                        val unitsArr = JSONArray()
                        state.readUnitIndices.sorted().forEach { unitsArr.put(it) }
                        put("readUnitIndices", unitsArr)
                        val chArr = JSONArray()
                        state.chapters.forEach { ch ->
                            chArr.put(
                                JSONObject().apply {
                                    put("id", ch.id)
                                    put("title", ch.title)
                                    put("positionIndex", ch.positionIndex)
                                    put("positionLabel", ch.positionLabel)
                                    put("isRead", ch.isRead)
                                    put("note", ch.note)
                                    put("updatedAtMs", ch.updatedAtMs)
                                }
                            )
                        }
                        put("chapters", chArr)
                    }
                    itemsArr.put(obj)
                }
                root.put("version", 1)
                root.put("documents", itemsArr)
                val tmp = File(file.parentFile, "$FILE_NAME.tmp")
                tmp.writeText(root.toString())
                if (!tmp.renameTo(file)) {
                    file.writeText(root.toString())
                    tmp.delete()
                }
            }
        }
    }

    private fun parseJson(raw: String): Map<String, DocumentReadingState> {
        val result = LinkedHashMap<String, DocumentReadingState>()
        val root = JSONObject(raw)
        val docs = root.optJSONArray("documents") ?: return result
        for (i in 0 until docs.length()) {
            val obj = docs.optJSONObject(i) ?: continue
            val path = obj.optString("filePath", "").trim()
            if (path.isEmpty()) continue
            val unitsSet = mutableSetOf<Int>()
            obj.optJSONArray("readUnitIndices")?.let { arr ->
                for (u in 0 until arr.length()) {
                    unitsSet.add(arr.optInt(u, 0))
                }
            }
            val chapters = mutableListOf<ReadingChapterMarker>()
            obj.optJSONArray("chapters")?.let { arr ->
                for (c in 0 until arr.length()) {
                    val cObj = arr.optJSONObject(c) ?: continue
                    val title = cObj.optString("title", "").trim()
                    if (title.isEmpty()) continue
                    chapters.add(
                        ReadingChapterMarker(
                            id = cObj.optString("id", UUID.randomUUID().toString()),
                            title = title,
                            positionIndex = cObj.optInt("positionIndex", 0).coerceAtLeast(0),
                            positionLabel = cObj.optString("positionLabel", "Hal 1"),
                            isRead = cObj.optBoolean("isRead", true),
                            note = cObj.optString("note", ""),
                            updatedAtMs = cObj.optLong("updatedAtMs", 0L)
                        )
                    )
                }
            }
            result[path] = DocumentReadingState(
                filePath = path,
                fileName = obj.optString("fileName", File(path).name),
                unitLabel = obj.optString("unitLabel", "Hal"),
                lastPositionIndex = obj.optInt("lastPositionIndex", 0).coerceAtLeast(0),
                totalUnits = obj.optInt("totalUnits", 1).coerceAtLeast(1),
                readUnitIndices = unitsSet,
                chapters = chapters.sortedBy { it.positionIndex },
                isCompleted = obj.optBoolean("isCompleted", false),
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }
        return result
    }
}
