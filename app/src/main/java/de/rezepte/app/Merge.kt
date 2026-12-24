package de.rezepte.app

/**
 * Abgleich pro Eintrag: Je Id gewinnt der Eintrag mit dem neueren updatedAt.
 * Bei gleichem Zeitstempel gewinnt der gelöschte Eintrag, damit ein Löschen sich überall durchsetzt.
 * Das Ergebnis ist unabhängig von der Reihenfolge (a merge b == b merge a), so konvergieren alle Handys.
 */
object Merge {
    fun <T : Syncable> items(a: List<T>, b: List<T>): List<T> {
        val out = LinkedHashMap<String, T>()
        for (x in a + b) {
            val cur = out[x.id]
            out[x.id] = if (cur == null || wins(x, cur)) x else cur
        }
        return out.values.sortedBy { it.id }
    }

    private fun <T : Syncable> wins(x: T, cur: T) =
        x.updatedAt > cur.updatedAt || (x.updatedAt == cur.updatedAt && x.deleted && !cur.deleted)

    fun db(a: Db, b: Db) = Db(items(a.recipes, b.recipes), items(a.categories, b.categories), items(a.methods, b.methods), items(a.meals, b.meals))

    /** Entfernt alte Löschmarkierungen, damit der Datenpunkt klein bleibt (nach 90 Tagen). */
    fun prune(db: Db, now: Long, keepMs: Long = 90L * 24 * 3600 * 1000) = Db(
        db.recipes.filter { !it.deleted || now - it.updatedAt < keepMs },
        db.categories.filter { !it.deleted || now - it.updatedAt < keepMs },
        db.methods.filter { !it.deleted || now - it.updatedAt < keepMs },
        db.meals.filter { !it.deleted || now - it.updatedAt < keepMs }
    )
}
