package de.rezepte.app

import org.json.JSONArray
import org.json.JSONObject

/** Ein Rezept aus einer KI-Antwort, noch mit Namen statt Ids. Wird in der Vorschau geprüft. */
data class Draft(val recipe: Recipe, val categories: List<String>, val methods: List<String>, val meals: List<String> = emptyList())

/**
 * Brücke zu ChatGPT, Claude und Co.: Die App erzeugt eine Anweisung mit festem Format,
 * die Antwort der KI kommt per Einfügen oder Teilen zurück. Es läuft keine KI in der App
 * und es entstehen keine Kosten. Die Antwort darf Text drumherum haben und mehrere Rezepte enthalten.
 */
data class Resolved(val recipe: Recipe, val newCategories: List<Label>, val newMethods: List<Label>, val newMeals: List<Label>)

object AiImport {
    fun prompt(db: Db): String {
        val cats = db.live().categories.joinToString(", ") { it.name }
        val meths = db.live().methods.joinToString(", ") { it.name }
        val meals = db.live().meals.joinToString(", ") { it.name }
        return """
Wandle das Rezept oder die Rezepte, die ich dir gebe (Bilder, Screenshots, Link oder Text), in dieses JSON-Format um.
Antworte nur mit einem JSON-Codeblock und ohne weiteren Text. Mehrere Rezepte kommen in die Liste "recipes".

{"recipes":[{
  "title":"Name des Rezepts",
  "meals":["..."],
  "categories":["..."],
  "methods":["..."],
  "minutes":0,
  "tempC":0,
  "portions":2,
  "ingredients":[{"heading":"Für den Teig"},{"amount":2,"unit":"EL","name":"Öl"}],
  "steps":[{"text":"Erster Schritt.","minutes":0,"seconds":0,"tempC":0,"level":"","reverse":false}],
  "note":""
}]}

Regeln:
- Lies alle Bilder sorgfältig. Mehrere Bilder in Reihenfolge gehören meist zu einem Rezept, füge sie zusammen. Behalte den Wortlaut, korrigiere nur offensichtliche Lesefehler.
- Alle Texte auf Deutsch, Mengen als Zahl (Brüche als Dezimalzahl, ohne Menge: null), Einheit kurz (g, ml, EL, TL, Stück, Prise).
- Zutatengruppen wie "Für den Teig", "Für den Pudding", "Außerdem": als eigenen Eintrag {"heading":"Für den Teig"} direkt vor den zugehörigen Zutaten in "ingredients". Sie sind nie ein Schritt.
- Steht dort "Zutaten für 12 Stück" oder "für 4 Personen", ist das die Zahl in portions (hier 12 oder 4).
- minutes ist die Gesamtzeit in Minuten, tempC die wichtigste Temperatur in °C (0, wenn keine genannt ist). Nichts erfinden.
- meals (Mahlzeit): wähle passende aus dieser Liste, bei Bedarf eine neue: $meals
- categories: wähle passende aus dieser Liste, bei Bedarf eine neue: $cats
- methods (Zubereitung): wähle passende aus dieser Liste, bei Bedarf eine neue: $meths
- Jeder Schritt ein eigener Eintrag, ohne Nummerierung. Überschriften wie "Zubereitung" sind keine Schritte.
- Angaben zu Zeit, Temperatur und Stufe nicht im Text des Schritts lassen, sondern in die Felder übernehmen. Beispiel: "7 Min. | Stufe 3 | 90 °C" wird minutes 7, level "3", tempC 90. Linkslauf: reverse true. Fehlt eine Angabe: 0, "" und false. Der text bleibt die Handlung, etwa "Zucker und Milch erhitzen."
- Nährwerte (kcal, Eiweiß, Fett, Kohlenhydrate) und Werbetexte sind kein Schritt. Lass sie weg oder schreibe sie kurz in "note".
- Ist ein Rezept für die Monsieur Cuisine oder den Thermomix, nimm bei methods "Monsieur Cuisine".
""".trim()
    }

    /** Gegenstück zu parse: schreibt Entwürfe im selben Format, damit sie einen Neustart der App überstehen. */
    fun toJson(drafts: List<Draft>): String = JSONObject().put("recipes", JSONArray(drafts.map { d ->
        val r = d.recipe
        JSONObject().put("title", r.title).put("meals", JSONArray(d.meals)).put("categories", JSONArray(d.categories)).put("methods", JSONArray(d.methods))
            .put("minutes", r.minutes).put("tempC", r.tempC).put("portions", r.portions).put("note", r.note)
            .put("ingredients", JSONArray(r.ingredients.map {
                if (it.heading) JSONObject().put("heading", it.name)
                else JSONObject().put("amount", it.amount ?: JSONObject.NULL).put("unit", it.unit).put("name", it.name)
            }))
            .put("steps", JSONArray(r.steps.map {
                JSONObject().put("text", it.text).put("seconds", it.seconds).put("tempC", it.tempC).put("level", it.level).put("reverse", it.reverse)
            }))
    })).toString()

    /** Findet alle Rezepte in der Antwort. Leere Liste, wenn keine JSON-Struktur mit Rezepten gefunden wurde. */
    fun parse(text: String): List<Draft> {
        for (candidate in candidates(text)) {
            val any = runCatching { if (candidate.startsWith("[")) JSONArray(candidate) else JSONObject(candidate) }.getOrNull() ?: continue
            val arr = when (any) {
                is JSONArray -> any
                is JSONObject -> any.optJSONArray("recipes") ?: any.optJSONArray("rezepte") ?: if (any.has("title")) JSONArray().put(any) else null
                else -> null
            } ?: continue
            val out = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::draft) }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    private fun draft(o: JSONObject): Draft? {
        val title = (o.optString("title").ifBlank { o.optString("titel") }).trim()
        if (title.isEmpty() || title == "Name des Rezepts") return null
        val ings = o.optJSONArray("ingredients") ?: o.optJSONArray("zutaten")
        val ingredients = if (ings == null) emptyList() else (0 until ings.length()).mapNotNull { i ->
            when (val e = ings.opt(i)) {
                is JSONObject -> if (e.optString("heading").ifBlank { e.optString("group") }.isNotBlank()) {
                    Ingredient(null, "", e.optString("heading").ifBlank { e.optString("group") }.trim().trimEnd(':'), heading = true)
                } else Ingredient(
                    if (e.isNull("amount") || !e.has("amount")) null else e.optString("amount").replace(',', '.').toDoubleOrNull(),
                    e.optString("unit").trim(), e.optString("name").trim()
                ).takeIf { it.name.isNotEmpty() }
                is String -> SchemaOrg.parseIngredient(e).takeIf { it.name.isNotBlank() }
                else -> null
            }
        }
        val sa = o.optJSONArray("steps") ?: o.optJSONArray("schritte")
        val steps = if (sa == null) emptyList() else (0 until sa.length()).mapNotNull { i ->
            when (val e = sa.opt(i)) {
                is String -> e.trim().takeIf { it.isNotEmpty() }?.let { Step(it) }
                is JSONObject -> {
                    val text = e.optString("text").ifBlank { e.optString("name") }.trim()
                    val sec = e.optInt("seconds") + e.optInt("minutes") * 60
                    if (text.isEmpty()) null else Step(text, sec, e.optInt("tempC"), e.optString("level").trim(), e.optBoolean("reverse"))
                }
                else -> null
            }
        }
        val r = Recipe(
            title = title, ingredients = ingredients, steps = steps,
            minutes = o.optInt("minutes"), tempC = o.optInt("tempC"),
            portions = o.optInt("portions", 2).coerceAtLeast(1), note = o.optString("note").trim()
        )
        return Draft(r, strings(o.optJSONArray("categories") ?: o.optJSONArray("kategorien")), strings(o.optJSONArray("methods") ?: o.optJSONArray("zubereitung")),
            strings(o.optJSONArray("meals") ?: o.optJSONArray("mahlzeiten")))
    }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotEmpty() }

    /** Codeblöcke zuerst, danach jede ausgewogene {…}- oder […]-Stelle im Text. */
    private fun candidates(text: String): List<String> {
        val out = mutableListOf<String>()
        Regex("```[a-zA-Z]*\\s*(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { out += it.groupValues[1].trim() }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '{' || c == '[') {
                val end = balancedEnd(text, i)
                if (end > i) { out += text.substring(i, end + 1); i = end + 1; continue }
            }
            i++
        }
        return out.distinct()
    }

    private fun balancedEnd(s: String, start: Int): Int {
        var depth = 0; var inStr = false; var esc = false
        for (i in start until s.length) {
            val c = s[i]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> { depth--; if (depth == 0) return i }
            }
        }
        return -1
    }

    /** Ist schon ein Rezept mit gleichem Titel vorhanden? */
    fun isDuplicate(db: Db, d: Draft) = db.recipes.any { !it.deleted && Search.norm(it.title.trim()) == Search.norm(d.recipe.title) }

    /** Ordnet Namen den vorhandenen Einträgen zu und legt fehlende neu an. Gibt das fertige Rezept und die neuen Einträge zurück. */
    fun resolve(db: Db, d: Draft): Resolved {
        val newCats = mutableListOf<Label>(); val newMeths = mutableListOf<Label>(); val newMeals = mutableListOf<Label>()
        fun ids(names: List<String>, existing: List<Label>, fresh: MutableList<Label>, prefix: String): List<String> = names.map { n ->
            val key = Search.norm(n)
            (existing + fresh).firstOrNull { !it.deleted && Search.norm(it.name) == key }?.id
                ?: Label(prefix + java.util.UUID.randomUUID(), n).also { fresh += it }.id
        }.distinct()
        val c = ids(d.categories, db.categories, newCats, "c_")
        val m = ids(d.methods, db.methods, newMeths, "m_")
        val t = ids(d.meals, db.meals, newMeals, "t_")
        return Resolved(d.recipe.copy(categoryIds = c, methodIds = m, mealIds = t), newCats, newMeths, newMeals)
    }
}
