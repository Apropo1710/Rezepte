package de.rezepte.app

import java.text.Normalizer

/** Suche über Titel, Zutaten, Schritte, Notiz, Kategorie- und Zubereitungsnamen. Ignoriert Groß/Klein und Umlaute. */
object Search {
    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase().replace("ß", "ss"), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    fun filter(
        db: Db, query: String = "", categoryId: String? = null, methodId: String? = null, onlyFavorites: Boolean = false
    ): List<Recipe> {
        val words = norm(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        val names = (db.categories + db.methods).associate { it.id to it.name }
        return db.recipes.filter { r ->
            !r.deleted &&
                (categoryId == null || categoryId in r.categoryIds) &&
                (methodId == null || methodId in r.methodIds) &&
                (!onlyFavorites || r.favorite) &&
                words.all { w -> haystack(r, names).contains(w) }
        }.sortedBy { norm(it.title) }
    }

    private fun haystack(r: Recipe, names: Map<String, String>): String = norm(
        listOf(r.title, r.note, r.source).joinToString(" ") + " " +
            r.ingredients.joinToString(" ") { it.name } + " " + r.steps.joinToString(" ") + " " +
            (r.categoryIds + r.methodIds).mapNotNull { names[it] }.joinToString(" ")
    )
}
