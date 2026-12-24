package de.rezepte.app

/**
 * Macht aus losem Text (Texterkennung, Diktat, Einfügen aus einer anderen App) ein Rezept-Gerüst.
 * Regeln: erste nichtleere Zeile ist der Titel. Nach einer Überschrift "Zutaten" folgen Zutaten,
 * nach "Zubereitung", "Anleitung" oder "Schritte" die Schritte. Ohne Überschriften werden Zeilen,
 * die mit einer Menge beginnen, als Zutaten gelesen, alle übrigen als Schritte.
 * Das Ergebnis ist ein Vorschlag, der vor dem Speichern im Editor geprüft wird.
 */
object TextImport {
    private val ingHeads = setOf("zutaten", "zutat", "du brauchst", "einkaufsliste")
    private val stepHeads = setOf("zubereitung", "anleitung", "schritte", "so geht's", "so geht es", "und so geht's")

    private fun head(line: String) = line.trim().trimEnd(':').lowercase()

    fun parse(text: String): Recipe {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return Recipe()
        val title = lines.first()
        val rest = lines.drop(1)
        val ings = mutableListOf<String>()
        val steps = mutableListOf<String>()
        var mode = 0 // 0 offen, 1 Zutaten, 2 Schritte
        val hasHeads = rest.any { head(it) in ingHeads || head(it) in stepHeads }
        for (l in rest) {
            val h = head(l)
            when {
                h in ingHeads -> mode = 1
                h in stepHeads -> mode = 2
                else -> {
                    val clean = l.trimStart('-', '•', '*', '·', ' ').replace(Regex("^\\d+[.)]\\s+(?=\\D)"), "")
                    when {
                        mode == 1 -> ings += clean
                        mode == 2 -> steps += clean
                        !hasHeads && SchemaOrg.parseIngredient(clean).amount != null && clean.length < 60 -> ings += clean
                        else -> steps += clean
                    }
                }
            }
        }
        return Recipe(
            title = title,
            ingredients = SchemaOrg.mergeBroken(SchemaOrg.mergeAmountOnly(ings)).map { SchemaOrg.parseIngredient(it) }.filter { it.name.isNotBlank() },
            steps = steps.map { Step(it) }
        )
    }
}
