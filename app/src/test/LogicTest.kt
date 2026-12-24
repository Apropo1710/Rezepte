import de.rezepte.app.*
fun check(c: Boolean, m: String) { if (!c) throw AssertionError(m); println("ok  $m") }
fun main() {
    // Merge
    val a = Recipe(id="1", title="Alt", updatedAt=10); val a2 = a.copy(title="Neu", updatedAt=20)
    val b = Recipe(id="2", title="B", updatedAt=5)
    val m1 = Merge.db(Db(listOf(a, b)), Db(listOf(a2)))
    val m2 = Merge.db(Db(listOf(a2)), Db(listOf(a, b)))
    check(m1 == m2, "Merge ist reihenfolgeunabhaengig")
    check(m1.recipes.first { it.id=="1" }.title == "Neu", "Neuerer Stand gewinnt")
    check(m1.recipes.size == 2, "Rezept von nur einem Handy bleibt erhalten")
    val del = a.copy(updatedAt=20, deleted=true)
    check(Merge.db(Db(listOf(a2)), Db(listOf(del))).recipes.first().deleted, "Loeschen gewinnt bei Gleichstand")
    check(Merge.prune(Db(listOf(del)), 20 + 91L*24*3600*1000).recipes.isEmpty(), "Alte Loeschmarkierung wird entfernt")
    // JSON Roundtrip
    val db = Defaults.db().copy(recipes = listOf(Recipe(id="x", title="Ä Test", ingredients=listOf(Ingredient(1.5,"kg","Mehl"), Ingredient(null,"","Salz")), steps=listOf("a","b"), methodIds=listOf("m_grill"))))
    check(DbJson.fromJson(DbJson.toJson(db)) == db, "JSON Roundtrip")
    // Suche
    val s = db.copy(recipes = db.recipes + Recipe(id="y", title="Hähnchen", methodIds=listOf("m_airfryer"), ingredients=listOf(Ingredient(8.0,"Stück","Hähnchenschenkel"))))
    check(Search.filter(s, "hahnchen").size == 1, "Suche ignoriert Umlaute")
    check(Search.filter(s, "mehl").single().id == "x", "Suche in Zutaten")
    check(Search.filter(s, "airfryer").single().id == "y", "Suche nach Zubereitungsname")
    check(Search.filter(s, methodId="m_grill").single().id == "x", "Filter Zubereitung")
    // Zutaten
    check(SchemaOrg.parseIngredient("2 EL Öl") == Ingredient(2.0,"EL","Öl"), "2 EL Öl")
    check(SchemaOrg.parseIngredient("1/2 TL Salz") == Ingredient(0.5,"TL","Salz"), "1/2 TL")
    check(SchemaOrg.parseIngredient("1,5 kg Mehl") == Ingredient(1.5,"kg","Mehl"), "1,5 kg")
    check(SchemaOrg.parseIngredient("½ Bund Petersilie") == Ingredient(0.5,"Bund","Petersilie"), "½ Bund")
    check(SchemaOrg.parseIngredient("Salz") == Ingredient(null,"","Salz"), "ohne Menge")
    check(SchemaOrg.parseIngredient("3 Eier") == Ingredient(3.0,"","Eier"), "3 Eier")
    // Webseite
    val html = """<html><script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"WebSite"},{"@type":["Recipe"],"name":"Lachs &amp; Reis","recipeYield":["4","4 Portionen"],"totalTime":"PT1H15M","recipeIngredient":["200 g Reis","2 Filets Lachs"],"recipeInstructions":[{"@type":"HowToSection","itemListElement":[{"@type":"HowToStep","text":"Reis kochen."}]},{"@type":"HowToStep","text":"Lachs braten."}]}]}</script></html>"""
    val r = SchemaOrg.parse(html, "https://x.de/r")!!
    check(r.title == "Lachs & Reis" && r.minutes == 75 && r.portions == 4, "Schema.org Kopfdaten")
    check(r.steps == listOf("Reis kochen.", "Lachs braten.") && r.ingredients.size == 2, "Schema.org Schritte und Zutaten")
    check(SchemaOrg.parse("<html></html>") == null, "Seite ohne Rezept")
}
