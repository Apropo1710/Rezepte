package de.rezepte.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Zentraler Zustand. Jede Änderung wird gespeichert und, wenn Sync an ist, zu ioBroker geschickt. */
enum class LabelKind { CATEGORY, METHOD, MEAL }

object AppState {
    var db by mutableStateOf(Db())
        private set

    /** Schriftgröße der App (ohne Kochmodus), nur auf diesem Handy gespeichert. */
    var textScale by mutableStateOf(1f)
        private set

    /** Startseite als Kacheln (false) oder als Liste (true), nur auf diesem Handy gespeichert. */
    var listView by mutableStateOf(false)
        private set

    /** Gewählte Sortierung der Startseite, nur auf diesem Handy gespeichert. */
    var sortBy by mutableStateOf(SortBy.TITLE)
        private set

    fun changeSort(v: SortBy) {
        sortBy = v
        ctx?.let { Store.putString(it, "home_sort", v.name) }
    }

    fun changeListView(v: Boolean) {
        listView = v
        ctx?.let { Store.putString(it, "home_list_view", v.toString()) }
    }

    fun changeTextScale(v: Float) {
        textScale = v
        ctx?.let { Store.putString(it, "text_scale", v.toString()) }
    }
    private var ctx: Context? = null
    val context: Context? get() = ctx

    fun init(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        db = Store.loadDb(c)
        textScale = Store.getString(c, "text_scale", "1.0").toFloatOrNull()?.coerceIn(1f, 1.6f) ?: 1f
        listView = Store.getString(c, "home_list_view", "false") == "true"
        sortBy = SortBy.values().firstOrNull { it.name == Store.getString(c, "home_sort") } ?: SortBy.TITLE
        Photos.cleanup(c, db)
        restartSync()
    }

    fun restartSync() {
        val c = ctx ?: return
        Sync.start(c, { db }, { merged -> db = merged; Store.saveDb(c, merged) })
    }

    private fun commit(next: Db) {
        db = next
        ctx?.let { Store.saveDb(it, next) }
        Sync.push(next)
        Sync.syncPhotos(next)
    }

    private fun now() = System.currentTimeMillis()

    fun saveRecipe(r: Recipe) {
        val stamped = r.copy(updatedAt = now(), deleted = false)
        commit(db.copy(recipes = Merge.items(db.recipes, listOf(stamped))))
    }

    fun deleteRecipe(id: String) {
        val r = db.recipes.firstOrNull { it.id == id } ?: return
        commit(db.copy(recipes = Merge.items(db.recipes, listOf(r.copy(deleted = true, updatedAt = now())))))
    }

    fun toggleFavorite(r: Recipe) = saveRecipe(r.copy(favorite = !r.favorite))

    private fun withLabel(kind: LabelKind, l: Label): Db = when (kind) {
        LabelKind.CATEGORY -> db.copy(categories = Merge.items(db.categories, listOf(l)))
        LabelKind.METHOD -> db.copy(methods = Merge.items(db.methods, listOf(l)))
        LabelKind.MEAL -> db.copy(meals = Merge.items(db.meals, listOf(l)))
    }

    fun saveLabel(kind: LabelKind, l: Label) = commit(withLabel(kind, l.copy(updatedAt = now(), deleted = false)))

    fun deleteLabel(kind: LabelKind, l: Label) = commit(withLabel(kind, l.copy(deleted = true, updatedAt = now())))

    /** Legt fehlende Kategorien, Zubereitungen und Mahlzeiten an und gibt das Rezept zur Prüfung im Editor zurück. Das Rezept selbst wird erst beim Speichern angelegt. */
    fun prepareDraft(d: Draft): Recipe {
        val x = AiImport.resolve(db, d)
        val t = now()
        if (x.newCategories.isNotEmpty() || x.newMethods.isNotEmpty() || x.newMeals.isNotEmpty()) {
            commit(db.copy(
                categories = Merge.items(db.categories, x.newCategories.map { it.copy(updatedAt = t) }),
                methods = Merge.items(db.methods, x.newMethods.map { it.copy(updatedAt = t) }),
                meals = Merge.items(db.meals, x.newMeals.map { it.copy(updatedAt = t) })
            ))
        }
        return x.recipe
    }

    /** Übernimmt geprüfte Rezepte aus einer KI-Antwort in einem Schritt. */
    fun importDrafts(drafts: List<Draft>) {
        var cur = db
        val t = now()
        for (d in drafts) {
            val x = AiImport.resolve(cur, d)
            cur = cur.copy(
                categories = Merge.items(cur.categories, x.newCategories.map { it.copy(updatedAt = t) }),
                methods = Merge.items(cur.methods, x.newMethods.map { it.copy(updatedAt = t) }),
                meals = Merge.items(cur.meals, x.newMeals.map { it.copy(updatedAt = t) }),
                recipes = Merge.items(cur.recipes, listOf(x.recipe.copy(updatedAt = t)))
            )
        }
        commit(cur)
    }
}
