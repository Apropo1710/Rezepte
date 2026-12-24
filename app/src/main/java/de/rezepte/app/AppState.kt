package de.rezepte.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Zentraler Zustand. Jede Änderung wird gespeichert und, wenn Sync an ist, zu ioBroker geschickt. */
object AppState {
    var db by mutableStateOf(Db())
        private set
    private var ctx: Context? = null

    fun init(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        db = Store.loadDb(c)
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

    fun saveLabel(isCategory: Boolean, l: Label) {
        val stamped = l.copy(updatedAt = now(), deleted = false)
        commit(if (isCategory) db.copy(categories = Merge.items(db.categories, listOf(stamped)))
        else db.copy(methods = Merge.items(db.methods, listOf(stamped))))
    }

    fun deleteLabel(isCategory: Boolean, l: Label) {
        val gone = l.copy(deleted = true, updatedAt = now())
        commit(if (isCategory) db.copy(categories = Merge.items(db.categories, listOf(gone)))
        else db.copy(methods = Merge.items(db.methods, listOf(gone))))
    }

    /** Übernimmt geprüfte Rezepte aus einer KI-Antwort in einem Schritt. */
    fun importDrafts(drafts: List<Draft>) {
        var cur = db
        val t = now()
        for (d in drafts) {
            val (r, cats, meths) = AiImport.resolve(cur, d)
            cur = cur.copy(
                categories = Merge.items(cur.categories, cats.map { it.copy(updatedAt = t) }),
                methods = Merge.items(cur.methods, meths.map { it.copy(updatedAt = t) }),
                recipes = Merge.items(cur.recipes, listOf(r.copy(updatedAt = t)))
            )
        }
        commit(cur)
    }
}
