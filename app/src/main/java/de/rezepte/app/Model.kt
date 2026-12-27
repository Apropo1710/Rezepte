package de.rezepte.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Etwas, das einen Zeitstempel und eine Löschmarkierung trägt, damit der Abgleich pro Eintrag funktioniert. */
interface Syncable {
    val id: String
    val updatedAt: Long
    val deleted: Boolean
}

/** Kategorie oder Zubereitungsart. Beides ist frei erweiterbar. */
data class Label(
    override val id: String,
    val name: String,
    val emoji: String = "",
    override val updatedAt: Long = 0,
    override val deleted: Boolean = false
) : Syncable

/**
 * Eine Zutat oder, mit heading = true, eine Zwischenüberschrift wie "Für den Teig". Ältere App-Versionen kennen
 * das Feld nicht und zeigen die Überschrift als Zutat ohne Menge.
 */
data class Ingredient(val amount: Double?, val unit: String, val name: String, val heading: Boolean = false) {
    fun scaled(factor: Double) = if (amount == null) this else copy(amount = amount * factor)
}

/** Ein Arbeitsschritt. Zeit, Temperatur, Stufe und Linkslauf sind optional, etwa für Monsieur Cuisine. */
data class Step(
    val text: String,
    val seconds: Int = 0,
    val tempC: Int = 0,
    val level: String = "",
    val reverse: Boolean = false
) {
    val hasDevice get() = seconds > 0 || tempC > 0 || level.isNotBlank() || reverse

    /** Kurzform wie "5 Min. · 100 °C · Stufe 2 · Linkslauf", leer ohne Geräteangaben. */
    fun deviceLine(): String = listOfNotNull(
        durationText(seconds).ifBlank { null },
        if (tempC > 0) "$tempC °C" else null,
        level.trim().ifBlank { null }?.let { if (it.firstOrNull()?.isDigit() == true) "Stufe $it" else it },
        if (reverse) "Linkslauf" else null
    ).joinToString(" · ")

    companion object {
        fun durationText(sec: Int): String = when {
            sec <= 0 -> ""
            sec < 60 -> "$sec Sek."
            sec % 60 == 0 -> "${sec / 60} Min."
            else -> "${sec / 60} Min. ${sec % 60} Sek."
        }
    }
}

data class Recipe(
    override val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val categoryIds: List<String> = emptyList(),
    val methodIds: List<String> = emptyList(),
    val mealIds: List<String> = emptyList(),
    val ingredients: List<Ingredient> = emptyList(),
    val steps: List<Step> = emptyList(),
    val minutes: Int = 0,
    val tempC: Int = 0,
    val portions: Int = 2,
    val favorite: Boolean = false,
    val note: String = "",
    val source: String = "",
    /** Id des Titelbilds (siehe Photos), leer ohne Foto. Ältere App-Versionen kennen nur dieses Bild. */
    val photo: String = "",
    /** Weitere Bilder, die in der Rezeptansicht gezeigt werden. Das Titelbild steht nicht doppelt hier. */
    val photos: List<String> = emptyList(),
    override val updatedAt: Long = 0,
    override val deleted: Boolean = false
) : Syncable {
    /** Titelbild zuerst, dann die weiteren Bilder. */
    val allPhotoIds: List<String> get() = (listOf(photo) + photos).filter { it.isNotBlank() }.distinct()
}

data class Db(
    val recipes: List<Recipe> = emptyList(),
    val categories: List<Label> = emptyList(),
    val methods: List<Label> = emptyList(),
    val meals: List<Label> = emptyList()
) {
    fun live() = copy(
        recipes = recipes.filter { !it.deleted },
        categories = categories.filter { !it.deleted },
        methods = methods.filter { !it.deleted },
        meals = meals.filter { !it.deleted }
    )
}

object DbJson {
    const val VERSION = 1

    fun toJson(db: Db): JSONObject = JSONObject()
        .put("v", VERSION)
        .put("recipes", JSONArray(db.recipes.map { recipe(it) }))
        .put("categories", JSONArray(db.categories.map { label(it) }))
        .put("methods", JSONArray(db.methods.map { label(it) }))
        .put("meals", JSONArray(db.meals.map { label(it) }))

    fun fromJson(o: JSONObject): Db = Db(
        recipes = o.optJSONArray("recipes").objs().map { recipe(it) },
        categories = o.optJSONArray("categories").objs().map { label(it) },
        methods = o.optJSONArray("methods").objs().map { label(it) },
        meals = o.optJSONArray("meals").objs().map { label(it) }
    )

    private fun JSONArray?.objs(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { optString(it) }

    private fun label(l: Label) = JSONObject().put("id", l.id).put("name", l.name).put("emoji", l.emoji)
        .put("updatedAt", l.updatedAt).put("deleted", l.deleted)

    private fun label(o: JSONObject) = Label(
        o.getString("id"), o.optString("name"), o.optString("emoji"),
        o.optLong("updatedAt"), o.optBoolean("deleted")
    )

    fun recipeToJson(r: Recipe): JSONObject = recipe(r)
    fun recipeFromJson(o: JSONObject): Recipe = recipe(o)

    private fun recipe(r: Recipe) = JSONObject()
        .put("id", r.id).put("title", r.title)
        .put("categoryIds", JSONArray(r.categoryIds)).put("methodIds", JSONArray(r.methodIds)).put("mealIds", JSONArray(r.mealIds))
        .put("ingredients", JSONArray(r.ingredients.map {
            JSONObject().put("amount", it.amount ?: JSONObject.NULL).put("unit", it.unit).put("name", it.name)
                .also { o -> if (it.heading) o.put("heading", true) }
        }))
        .put("steps", JSONArray(r.steps.map {
            JSONObject().put("text", it.text).put("seconds", it.seconds).put("tempC", it.tempC)
                .put("level", it.level).put("reverse", it.reverse)
        }))
        .put("minutes", r.minutes).put("tempC", r.tempC).put("portions", r.portions)
        .put("favorite", r.favorite).put("note", r.note).put("source", r.source).put("photo", r.photo).put("photos", JSONArray(r.photos))
        .put("updatedAt", r.updatedAt).put("deleted", r.deleted)

    private fun recipe(o: JSONObject) = Recipe(
        id = o.getString("id"),
        title = o.optString("title"),
        categoryIds = o.optJSONArray("categoryIds").strings(),
        methodIds = o.optJSONArray("methodIds").strings(),
        mealIds = o.optJSONArray("mealIds").strings(),
        ingredients = o.optJSONArray("ingredients").objs().map {
            Ingredient(if (it.isNull("amount")) null else it.optDouble("amount"), it.optString("unit"), it.optString("name"), it.optBoolean("heading"))
        },
        steps = o.optJSONArray("steps").let { a ->
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
                when (val e = a.opt(i)) {
                    is JSONObject -> Step(e.optString("text"), e.optInt("seconds"), e.optInt("tempC"), e.optString("level"), e.optBoolean("reverse"))
                    is String -> Step(e)
                    else -> null
                }
            }
        },
        minutes = o.optInt("minutes"), tempC = o.optInt("tempC"), portions = o.optInt("portions", 2),
        favorite = o.optBoolean("favorite"), note = o.optString("note"), source = o.optString("source"), photo = o.optString("photo"), photos = o.optJSONArray("photos").strings(),
        updatedAt = o.optLong("updatedAt"), deleted = o.optBoolean("deleted")
    )
}

object Defaults {
    private fun l(id: String, name: String, emoji: String) = Label(id, name, emoji, 1)

    fun db() = Db(
        categories = listOf(
            l("c_fleisch", "Fleisch", "🥩"), l("c_fisch", "Fisch", "🐟"), l("c_pasta", "Pasta", "🍝"),
            l("c_veggie", "Vegetarisch", "🥗"), l("c_suppe", "Suppe", "🥣"), l("c_salat", "Salat", "🥬"),
            l("c_brot", "Brot und Gebäck", "🥖")
        ),
        meals = listOf(
            l("t_fruehstueck", "Frühstück", "🌅"), l("t_haupt", "Hauptmahlzeit", "🍽️"), l("t_vor", "Vorspeise", "🥗"),
            l("t_beilage", "Beilage", "🥔"), l("t_nachtisch", "Nachtisch", "🍰"), l("t_snack", "Snack", "🥨"),
            l("t_getraenk", "Getränk", "🥤")
        ),
        methods = listOf(
            l("m_grill", "Grill", "🔥"), l("m_ofen", "Backofen", "♨️"), l("m_herd", "Herd", "🍳"),
            l("m_airfryer", "Airfryer", "🌀"), l("m_slow", "Slow Cooker", "🍲"),
            l("m_mc", "Monsieur Cuisine", "🤖"), l("m_mikro", "Mikrowelle", "📡"), l("m_sousvide", "Sous-vide", "💧"), l("m_kalt", "Ohne Kochen", "🧊")
        )
    )
}
