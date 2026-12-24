package de.rezepte.app

import java.text.Normalizer

enum class SortBy(val label: String) { TITLE("Titel"), NEWEST("Neueste"), SHORTEST("Kürzeste Zeit") }

/** Filter: innerhalb einer Gruppe gilt "oder", zwischen Gruppen "und". */
data class Filters(
    val query: String = "",
    val categoryIds: Set<String> = emptySet(),
    val methodIds: Set<String> = emptySet(),
    val mealIds: Set<String> = emptySet(),
    val onlyFavorites: Boolean = false,
    val maxMinutes: Int = 0,
    val sort: SortBy = SortBy.TITLE
) {
    /** Zahl der aktiven Filter ohne Suche und Sortierung, für das Zeichen am Filterknopf. */
    val count get() = categoryIds.size + methodIds.size + mealIds.size + (if (onlyFavorites) 1 else 0) + (if (maxMinutes > 0) 1 else 0)
}

/** Suche über Titel, Zutaten, Schritte, Notiz und Namen der Gruppen. Ignoriert Groß/Klein und Umlaute. */
object Search {
    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase().replace("ß", "ss"), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    fun filter(db: Db, f: Filters): List<Recipe> {
        val words = norm(f.query).split(Regex("\\s+")).filter { it.isNotBlank() }
        val names = (db.categories + db.methods + db.meals).associate { it.id to it.name }
        fun any(sel: Set<String>, ids: List<String>) = sel.isEmpty() || ids.any { it in sel }
        val out = db.recipes.filter { r ->
            !r.deleted &&
                any(f.categoryIds, r.categoryIds) && any(f.methodIds, r.methodIds) && any(f.mealIds, r.mealIds) &&
                (!f.onlyFavorites || r.favorite) &&
                (f.maxMinutes <= 0 || (r.minutes in 1..f.maxMinutes)) &&
                words.all { w -> haystack(r, names).contains(w) }
        }
        return when (f.sort) {
            SortBy.TITLE -> out.sortedBy { norm(it.title) }
            SortBy.NEWEST -> out.sortedByDescending { it.updatedAt }
            SortBy.SHORTEST -> out.sortedWith(compareBy({ if (it.minutes <= 0) Int.MAX_VALUE else it.minutes }, { norm(it.title) }))
        }
    }

    private fun haystack(r: Recipe, names: Map<String, String>): String = norm(
        listOf(r.title, r.note, r.source).joinToString(" ") + " " +
            r.ingredients.joinToString(" ") { it.name } + " " + r.steps.joinToString(" ") { it.text } + " " +
            (r.categoryIds + r.methodIds + r.mealIds).mapNotNull { names[it] }.joinToString(" ")
    )
}
