package uk.wardy.shiftwake.importer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/** Which spreadsheet columns hold what. Date is always needed, plus Start and End or a Label. */
data class ColumnDraft(val date: Int? = null, val start: Int? = null, val end: Int? = null, val label: Int? = null) {
    val valid: Boolean get() = date != null && ((start != null && end != null) || label != null)

    fun encode() = listOf(date, start, end, label).joinToString(",") { (it ?: -1).toString() }

    companion object {
        fun decode(s: String): ColumnDraft? {
            val p = s.split(",").map { it.toIntOrNull()?.takeIf { n -> n >= 0 } }
            return if (p.size == 4) ColumnDraft(p[0], p[1], p[2], p[3]) else null
        }
    }
}

/** Remembers the chosen columns per spreadsheet layout, keyed by the header row's text. */
interface ColumnMapStore {
    suspend fun get(headerKey: String): ColumnDraft?
    suspend fun put(headerKey: String, draft: ColumnDraft)
}

class DataStoreColumnMaps(private val store: DataStore<Preferences>) : ColumnMapStore {
    private fun key(header: String) = stringPreferencesKey("columns:$header")

    override suspend fun get(headerKey: String): ColumnDraft? =
        store.data.first()[key(headerKey)]?.let { ColumnDraft.decode(it) }

    override suspend fun put(headerKey: String, draft: ColumnDraft) {
        store.edit { it[key(headerKey)] = draft.encode() }
    }
}
