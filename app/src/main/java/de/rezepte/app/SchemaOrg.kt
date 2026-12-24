package de.rezepte.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * Liest ein Rezept aus dem HTML einer Webseite. Die meisten Rezeptseiten liefern es als
 * schema.org-Recipe in einem <script type="application/ld+json">-Block. Kein Netzwerk, keine KI.
 */
object SchemaOrg {
    private val ldBlock = Regex(
        "<script[^>]*type\\s*=\\s*[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    fun parse(html: String, sourceUrl: String = ""): Recipe? {
        for (m in ldBlock.findAll(html)) {
            val json = runCatching { parseAny(m.groupValues[1].trim()) }.getOrNull() ?: continue
            val node = findRecipe(json) ?: continue
            return toRecipe(node, sourceUrl)
        }
        return null
    }

    /** Bild-Adresse des Rezepts aus dem eingebetteten Rezeptformat, falls vorhanden. */
    fun imageUrl(html: String, pageUrl: String = ""): String? {
        for (m in ldBlock.findAll(html)) {
            val json = runCatching { parseAny(m.groupValues[1].trim()) }.getOrNull() ?: continue
            val node = findRecipe(json) ?: continue
            val raw = firstImage(node.opt("image")) ?: continue
            return runCatching {
                when {
                    raw.startsWith("//") -> "https:$raw"
                    raw.startsWith("http") -> raw
                    pageUrl.isNotBlank() -> java.net.URI(pageUrl).resolve(raw).toString()
                    else -> null
                }
            }.getOrNull()
        }
        return null
    }

    private fun firstImage(n: Any?): String? = when (n) {
        is String -> n.takeIf { it.isNotBlank() }
        is JSONArray -> (0 until n.length()).firstNotNullOfOrNull { firstImage(n.opt(it)) }
        is JSONObject -> firstImage(n.opt("url") ?: n.opt("contentUrl"))
        else -> null
    }

    private fun parseAny(s: String): Any = if (s.startsWith("[")) JSONArray(s) else JSONObject(s)

    private fun isRecipe(o: JSONObject): Boolean {
        val t = o.opt("@type")
        return when (t) {
            is String -> t.equals("Recipe", true)
            is JSONArray -> (0 until t.length()).any { t.optString(it).equals("Recipe", true) }
            else -> false
        }
    }

    private fun findRecipe(n: Any?): JSONObject? = when (n) {
        is JSONObject -> if (isRecipe(n)) n else (n.optJSONArray("@graph")?.let { findRecipe(it) })
        is JSONArray -> (0 until n.length()).firstNotNullOfOrNull { findRecipe(n.opt(it)) }
        else -> null
    }

    private fun toRecipe(o: JSONObject, url: String): Recipe {
        val ings = o.optJSONArray("recipeIngredient")
        val ingredients = if (ings == null) emptyList() else mergeBroken((0 until ings.length()).map { clean(ings.optString(it)) }).map { parseIngredient(it) }
        return Recipe(
            title = clean(o.optString("name")),
            ingredients = ingredients.filter { it.name.isNotBlank() },
            steps = steps(o.opt("recipeInstructions")).map { Step(it) },
            minutes = minutes(o.optString("totalTime").ifBlank { o.optString("cookTime") }),
            portions = yield(o.opt("recipeYield")),
            note = clean(o.optString("description")),
            source = url
        )
    }

    private fun steps(n: Any?): List<String> = when (n) {
        is String -> n.split(Regex("\\r?\\n+")).map { clean(it) }.filter { it.isNotBlank() }
        is JSONArray -> (0 until n.length()).flatMap { steps(n.opt(it)) }
        is JSONObject -> if (n.has("itemListElement")) steps(n.opt("itemListElement")) else steps(n.optString("text").ifBlank { n.optString("name") })
        else -> emptyList()
    }

    /** ISO-8601-Dauer wie PT1H30M oder P0DT45M. */
    fun minutes(iso: String): Int {
        val m = Regex("^P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?)?$", RegexOption.IGNORE_CASE).find(iso.trim()) ?: return 0
        val (d, h, mi) = m.destructured
        return (d.toIntOrNull() ?: 0) * 1440 + (h.toIntOrNull() ?: 0) * 60 + (mi.toIntOrNull() ?: 0)
    }

    private fun yield(n: Any?): Int {
        val s = when (n) { is JSONArray -> n.optString(0); null -> ""; else -> n.toString() }
        return Regex("\\d+").find(s)?.value?.toIntOrNull()?.coerceAtLeast(1) ?: 2
    }

    private val fractions = mapOf('½' to 0.5, '¼' to 0.25, '¾' to 0.75, '⅓' to 1.0 / 3, '⅔' to 2.0 / 3)
    private val units = setOf(
        "g", "kg", "mg", "ml", "l", "cl", "dl", "el", "tl", "msp", "prise", "prisen", "pck", "pck.", "päckchen", "bund",
        "dose", "dosen", "stück", "stk", "stk.", "zehe", "zehen", "scheibe", "scheiben", "tasse", "tassen", "becher", "glas",
        "zweig", "zweige", "handvoll", "schuss", "tbsp", "tsp", "cup", "cups", "oz", "lb"
    )

    /**
     * Beim Kopieren aus Tabellen stehen Menge und Name oft in getrennten Zeilen ("25 Scheiben" und darunter "Bacon").
     * Eine Zeile, die nur aus Menge und Einheit besteht, wird mit der nächsten Zeile verbunden.
     */
    fun mergeAmountOnly(lines: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i].trim()
            val i2 = parseIngredient(l)
            if (i2.amount != null && i2.name.isBlank() && i + 1 < lines.size && parseIngredient(lines[i + 1].trim()).amount == null) {
                out += "$l ${lines[i + 1].trim()}"; i += 2
            } else { out += l; i++ }
        }
        return out
    }

    /**
     * Setzt Zutaten wieder zusammen, die eine Quelle mitten in einer Klammer getrennt hat, etwa
     * "25 Scheibe Bacon (Frühstücksspeck" und "ca. 250 g)". Solange eine Klammer offen ist, wird die
     * nächste Zeile angehängt. Sonst bleibt jede Zeile für sich.
     */
    fun mergeBroken(lines: List<String>): List<String> {
        val out = mutableListOf<String>()
        var open = false
        for (raw in lines) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            if (open && out.isNotEmpty()) {
                val prev = out.removeAt(out.lastIndex)
                out += if (prev.endsWith(",")) "$prev $l" else "$prev, $l"
            } else out += l
            open = out.last().count { it == '(' } > out.last().count { it == ')' }
        }
        return out
    }

    /** "2 EL Öl", "1/2 TL Salz", "1,5 kg Mehl", "½ Bund Petersilie", "Salz". */
    fun parseIngredient(line: String): Ingredient {
        var s = line.trim()
        val num = Regex("^(\\d+)?\\s*([½¼¾⅓⅔])|^(\\d+)\\s*/\\s*(\\d+)|^(\\d+(?:[.,]\\d+)?)(?:\\s*[-–]\\s*\\d+(?:[.,]\\d+)?)?").find(s)
            ?: return Ingredient(null, "", s)
        val amount: Double = when {
            num.groups[2] != null -> (num.groups[1]?.value?.toDouble() ?: 0.0) + fractions.getValue(num.groups[2]!!.value[0])
            num.groups[3] != null -> num.groups[3]!!.value.toDouble() / num.groups[4]!!.value.toDouble()
            else -> num.groups[5]!!.value.replace(',', '.').toDouble()
        }
        s = s.substring(num.value.length).trim()
        val first = s.substringBefore(' ')
        var unit = ""
        if (first.lowercase() in units) { unit = first; s = s.substringAfter(' ', "").trim() }
        else {
            // Einheit direkt an der Zahl, etwa "200g Mehl"
            val glued = Regex("^([a-zA-Zäöü.]+)\\s+(.*)$").find(s)
            if (glued == null && s.lowercase() in units) { unit = s; s = "" }
        }
        return Ingredient(amount, unit, s)
    }

    private fun clean(s: String): String = s
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("\\s+"), " ").trim()
}
