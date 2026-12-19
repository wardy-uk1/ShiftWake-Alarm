package uk.wardy.shiftwake.ui.importer

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import uk.wardy.shiftwake.AppGraph
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import uk.wardy.shiftwake.core.roster.Candidate
import uk.wardy.shiftwake.core.roster.ColumnMap
import uk.wardy.shiftwake.core.roster.Confidence
import uk.wardy.shiftwake.core.roster.GridResult
import uk.wardy.shiftwake.core.roster.GridRosterParser
import uk.wardy.shiftwake.core.roster.OcrWord
import uk.wardy.shiftwake.core.roster.RosterParser
import uk.wardy.shiftwake.core.roster.toLines
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.importer.ColumnDraft
import uk.wardy.shiftwake.importer.ColumnMapStore
import uk.wardy.shiftwake.importer.Extracted
import uk.wardy.shiftwake.importer.ImportException
import uk.wardy.shiftwake.importer.ImportSource
import uk.wardy.shiftwake.importer.TOO_BIG
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * One found day. [conflict] means you changed this day yourself; [alreadySaved] means the same shift is
 * already saved for it; [duplicate] means the import has several different shifts for that date.
 */
data class ReviewRow(
    val candidate: Candidate,
    val include: Boolean,
    val conflict: Boolean,
    val alreadySaved: Boolean = false,
    val duplicate: Boolean = false,
)

sealed interface ImportUi {
    data object Idle : ImportUi
    data object Loading : ImportUi

    /** A CSV/XLSX waiting for the user to say which column is which. */
    data class Mapping(
        val preview: List<List<String>>,
        val columnCount: Int,
        val draft: ColumnDraft,
        val error: String? = null,
    ) : ImportUi

    data object Review : ImportUi

    /** Asks "What's your name on the roster?"; [current] pre-fills the field. */
    data class NeedName(val current: String = "") : ImportUi

    /** [changeName] adds a "Change name" action (the roster has no row with your name). */
    data class Failed(val message: String, val changeName: Boolean = false, val readWithoutNames: Boolean = false) : ImportUi

    /** Several rows match your name equally well: pick yours. */
    data class PickName(val names: List<String>) : ImportUi
    data class Saved(val count: Int) : ImportUi
}

const val NO_SHIFTS_IMAGE = "No shifts found — try a clearer screenshot"
const val NO_SHIFTS_COLUMNS = "No shifts found — check the columns you picked"
const val UNRELIABLE_DATES = "This roster's dates couldn't be read clearly — try a sharper screenshot"
const val CANT_READ = "Couldn't read that file"
/** The "settings" preference holding the user's name as it appears on the roster. */
const val PREF_ROSTER_NAME = "roster_name"
private const val MAX_NOTE = 200
private const val PAGE_SPAN = 1_000_000f
private const val PREVIEW_ROWS = 5

class ImportViewModel(
    private val repo: RotaRepository,
    private val sourceFor: suspend (Uri) -> ImportSource,
    private val columnMaps: ColumnMapStore,
    private val clock: Clock,
    private val zone: ZoneId,
    private val release: () -> Unit = {},
    private val rosterName: () -> String = { "" },
    private val setRosterName: (String) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow<ImportUi>(ImportUi.Idle)
    val state: StateFlow<ImportUi> = _state.asStateFlow()

    private val _rows = MutableStateFlow<List<ReviewRow>>(emptyList())
    val rows: StateFlow<List<ReviewRow>> = _rows.asStateFlow()

    /** The name as printed on the roster row these shifts came from; null for other imports. */
    private val _matchedName = MutableStateFlow<String?>(null)
    val matchedName: StateFlow<String?> = _matchedName.asStateFlow()

    /** A message from the source (e.g. pages skipped), shown above the review list. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val types: StateFlow<List<ShiftType>> = repo.observeShiftTypes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var job: Job? = null
    private var allRows: List<List<String>> = emptyList()
    private var headerKey = ""
    private var parser: RosterParser? = null
    private var shiftTypes: List<ShiftType> = emptyList()
    private var today: LocalDate = LocalDate.now()
    private var pages: List<List<OcrWord>> = emptyList()
    private var existing: Map<LocalDate, List<DayOverride>> = emptyMap()

    fun load(uri: Uri) {
        pages = emptyList()
        _matchedName.value = null
        _state.value = ImportUi.Loading
        guarded {
            val extracted = sourceFor(uri).extract(uri)
            _notice.value = extracted.notice
            shiftTypes = repo.observeShiftTypes().first()
            today = LocalDate.now(clock.withZone(zone))
            parser = RosterParser(shiftTypes, today)
            when (extracted) {
                is Extracted.Words -> {
                    pages = extracted.pages
                    readWords()
                }
                is Extracted.Lines -> {
                    val found = parser!!.parseLines(extracted.lines)
                    if (found.isEmpty()) _state.value = ImportUi.Failed(NO_SHIFTS_IMAGE) else showReview(found)
                }
                is Extracted.Rows -> startMapping(extracted.rows)
            }
        }
    }

    /**
     * A grid roster (found without needing a name) is read for the user's own row; anything else is read as lines.
     * The name is asked for only once a grid is found and none is saved.
     */
    private suspend fun readWords() {
        val grid = GridRosterParser(shiftTypes, today)
        if (!grid.hasGrid(pages)) return readLines()
        val name = rosterName().trim()
        if (name.isEmpty()) {
            _state.value = ImportUi.NeedName()
            return
        }
        when (val r = grid.parsePages(pages, name)) {
            is GridResult.Found ->
                if (r.candidates.isEmpty()) _state.value = ImportUi.Failed(NO_SHIFTS_IMAGE)
                else {
                    _matchedName.value = r.matchedName
                    showReview(r.candidates)
                }
            is GridResult.NoGrid -> readLines()
            is GridResult.NameNotFound ->
                _state.value = ImportUi.Failed("Couldn't find \"$name\" on this roster", changeName = true, readWithoutNames = true)
            is GridResult.Ambiguous -> _state.value = ImportUi.PickName(r.names)
            is GridResult.Unreliable -> _state.value = ImportUi.Failed(UNRELIABLE_DATES)
        }
    }

    /** Reads the words as text lines (every row of a grid mixed together). */
    private suspend fun readLines() {
        val lines = pages.flatMapIndexed { i, p -> p.toLines().map { it.copy(top = it.top + i * PAGE_SPAN) } }
        val found = parser!!.parseLines(lines)
        if (found.isEmpty()) _state.value = ImportUi.Failed(NO_SHIFTS_IMAGE) else showReview(found)
    }

    /** Skips the name and reads the roster as plain lines. */
    fun readWithoutNames() {
        if (pages.isEmpty()) return
        _state.value = ImportUi.Loading
        guarded { readLines() }
    }

    /** Shows the name question again, pre-filled with the saved name. */
    fun askName() {
        if (pages.isNotEmpty()) _state.value = ImportUi.NeedName(rosterName())
    }

    /** Remembers [name] as your name on the roster and reads the roster again with it. */
    fun submitName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || pages.isEmpty()) return
        setRosterName(trimmed)
        _state.value = ImportUi.Loading
        guarded { readWords() }
    }

    /** Runs [block] as the one current job (cancelling the previous), turning any failure into a plain message. */
    private fun guarded(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportException) {
                _state.value = ImportUi.Failed(e.message ?: CANT_READ)
            } catch (e: OutOfMemoryError) {
                _state.value = ImportUi.Failed(TOO_BIG)
            } catch (e: Exception) {
                _state.value = ImportUi.Failed(CANT_READ)
            }
        }
    }

    private suspend fun startMapping(rows: List<List<String>>) {
        if (rows.isEmpty()) {
            _state.value = ImportUi.Failed(NO_SHIFTS_COLUMNS)
            return
        }
        allRows = rows
        headerKey = rows.first().joinToString("|") { it.trim().lowercase() }
        val columns = rows.maxOf { it.size }
        val remembered = columnMaps.get(headerKey)?.takeIf { d -> listOf(d.date, d.start, d.end, d.label).all { it == null || it < columns } }
        _state.value = ImportUi.Mapping(rows.take(PREVIEW_ROWS), columns, remembered ?: guessColumns(rows.first(), columns))
    }

    fun setColumn(role: ColumnRole, index: Int?) {
        val s = _state.value as? ImportUi.Mapping ?: return
        val d = s.draft
        _state.value = s.copy(
            error = null,
            draft = when (role) {
                ColumnRole.DATE -> d.copy(date = index)
                ColumnRole.START -> d.copy(start = index)
                ColumnRole.END -> d.copy(end = index)
                ColumnRole.LABEL -> d.copy(label = index)
            },
        )
    }

    fun confirmMapping() {
        val s = _state.value as? ImportUi.Mapping ?: return
        val d = s.draft
        if (!d.valid) return
        guarded {
            val found = parser!!.parseRows(allRows, ColumnMap(d.date!!, d.start, d.end, d.label))
            if (found.isEmpty()) {
                _state.value = s.copy(error = NO_SHIFTS_COLUMNS)
            } else {
                columnMaps.put(headerKey, d)
                showReview(found)
            }
        }
    }

    private suspend fun showReview(found: List<Candidate>) {
        // Identical candidates for one date are one shift.
        val unique = found.distinctBy { listOf(it.date, it.kind, it.shiftTypeId, it.start, it.end) }.sortedBy { it.date }
        existing = repo.overridesIn(unique.first().date..unique.last().date).groupBy { it.date }
        _rows.value = annotate(unique, includes = null)
        _state.value = ImportUi.Review
    }

    private fun sameShift(c: Candidate, o: DayOverride) =
        c.kind == o.kind && c.shiftTypeId == o.shiftTypeId && c.start == o.customStart && c.end == o.customEnd

    /** Works out each row's flags. [includes] keeps the user's choices; null (or a null entry) uses the defaults. */
    private fun annotate(candidates: List<Candidate>, includes: List<Boolean?>?): List<ReviewRow> {
        val firstOfDate = mutableSetOf<LocalDate>()
        val perDate = candidates.groupingBy { it.date }.eachCount()
        return candidates.mapIndexed { i, c ->
            val saved = existing[c.date].orEmpty()
            val alreadySaved = saved.any { sameShift(c, it) }
            val conflict = !alreadySaved && saved.any { it.source == Source.MANUAL }
            val duplicate = (perDate[c.date] ?: 0) > 1
            val isFirst = firstOfDate.add(c.date)
            val default = !alreadySaved && !conflict && (!duplicate || isFirst)
            ReviewRow(c, includes?.getOrNull(i) ?: default, conflict, alreadySaved, duplicate)
        }
    }

    fun toggle(index: Int) {
        _rows.value = _rows.value.mapIndexed { i, r -> if (i == index) r.copy(include = !r.include) else r }
    }

    /** Replaces one candidate (the user checked it, so it is no longer a low-confidence guess); the include switch stays as it was. */
    fun edit(index: Int, candidate: Candidate) {
        val current = _rows.value
        if (index !in current.indices) return
        val candidates = current.mapIndexed { i, r -> if (i == index) candidate.copy(confidence = Confidence.HIGH) else r.candidate }
        _rows.value = annotate(candidates, current.map { it.include })
    }

    private val _saving = MutableStateFlow(false)

    /** True while a save runs; the Save button is disabled so a double tap can't save twice. */
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _saveError = MutableStateFlow<String?>(null)
    val saveError: StateFlow<String?> = _saveError.asStateFlow()

    /** Saves in the ViewModel's scope, so rotating the screen can't cancel it half way. */
    fun saveAsync() {
        viewModelScope.launch {
            try {
                save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "Couldn't save those shifts"
            }
        }
    }

    /** Saves the included rows as IMPORT overrides in one go and returns how many days were saved (0 if one is already running). */
    suspend fun save(): Int {
        if (_saving.value) return 0
        _saving.value = true
        _saveError.value = null
        try {
            val items = _rows.value.filter { it.include }.map { toOverride(it.candidate) }
            repo.saveImport(items)
            _state.value = ImportUi.Saved(items.size)
            return items.size
        } finally {
            _saving.value = false
        }
    }

    private fun toOverride(c: Candidate) = DayOverride(
        date = c.date,
        kind = c.kind,
        shiftTypeId = c.shiftTypeId,
        customStart = if (c.shiftTypeId == null && c.kind in WORKING_KINDS) c.start else null,
        customEnd = if (c.shiftTypeId == null && c.kind in WORKING_KINDS) c.end else null,
        note = c.raw.trim().take(MAX_NOTE).ifEmpty { null },
        source = Source.IMPORT,
    )

    /** Back to the start (also used to cancel a load). */
    fun reset() {
        job?.cancel()
        pages = emptyList()
        _matchedName.value = null
        _saveError.value = null
        _rows.value = emptyList()
        _notice.value = null
        _state.value = ImportUi.Idle
    }

    override fun onCleared() {
        release()
    }

    companion object {
        private val WORKING_KINDS = setOf(OverrideKind.SWAP, OverrideKind.OVERTIME)

        fun factory(graph: AppGraph): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ImportViewModel(
                    graph.repository, graph.importSources::forUri, graph.columnMaps, graph.clock, graph.zone,
                    graph.importSources::close,
                    rosterName = { graph.settings.getString(PREF_ROSTER_NAME, "").orEmpty() },
                    setRosterName = { graph.settings.edit().putString(PREF_ROSTER_NAME, it).apply() },
                )
            }
        }
    }
}

enum class ColumnRole { DATE, START, END, LABEL }

/** Best guess at the columns from the header row's words; Date falls back to the first column. */
internal fun guessColumns(header: List<String>, columnCount: Int): ColumnDraft {
    fun find(vararg words: String) = header.indexOfFirst { h -> words.any { h.lowercase().contains(it) } }.takeIf { it >= 0 }
    val date = find("date", "day") ?: 0.takeIf { columnCount > 0 }
    return ColumnDraft(
        date = date,
        start = find("start", "from", "begin"),
        end = find("end", "finish", "until"),
        label = find("shift", "label", "type", "code", "duty"),
    )
}
