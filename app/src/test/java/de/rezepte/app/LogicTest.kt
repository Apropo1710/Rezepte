package de.rezepte.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun mergeIstReihenfolgeUnabhaengig() {
        val a = Recipe(id = "1", title = "Alt", updatedAt = 10)
        val a2 = a.copy(title = "Neu", updatedAt = 20)
        val b = Recipe(id = "2", title = "B", updatedAt = 5)
        val m1 = Merge.db(Db(listOf(a, b)), Db(listOf(a2)))
        assertEquals(m1, Merge.db(Db(listOf(a2)), Db(listOf(a, b))))
        assertEquals("Neu", m1.recipes.first { it.id == "1" }.title)
        assertEquals(2, m1.recipes.size)
    }

    @Test fun loeschenGewinntBeiGleichstand() {
        val a = Recipe(id = "1", updatedAt = 20)
        assertTrue(Merge.db(Db(listOf(a)), Db(listOf(a.copy(deleted = true)))).recipes.first().deleted)
        assertTrue(Merge.prune(Db(listOf(a.copy(deleted = true))), 20 + 91L * 24 * 3600 * 1000).recipes.isEmpty())
    }

    @Test fun jsonRoundtrip() {
        val db = Defaults.db().copy(recipes = listOf(Recipe(id = "x", title = "Ä Test",
            ingredients = listOf(Ingredient(1.5, "kg", "Mehl"), Ingredient(null, "", "Salz")),
            steps = listOf(Step("a"), Step("b", 90, 100, "2", true)), methodIds = listOf("m_grill"))))
        assertEquals(db, DbJson.fromJson(DbJson.toJson(db)))
    }

    @Test fun suche() {
        val db = Defaults.db().copy(recipes = listOf(
            Recipe(id = "x", title = "Brot", methodIds = listOf("m_grill"), mealIds = listOf("t_snack"), minutes = 20, ingredients = listOf(Ingredient(1.0, "kg", "Mehl"))),
            Recipe(id = "y", title = "Hähnchen", methodIds = listOf("m_airfryer"), mealIds = listOf("t_haupt"), minutes = 60, favorite = true)))
        assertEquals(1, Search.filter(db, Filters(query = "hahnchen")).size)
        assertEquals("x", Search.filter(db, Filters(query = "mehl")).single().id)
        assertEquals("y", Search.filter(db, Filters(query = "airfryer")).single().id)
        assertEquals("x", Search.filter(db, Filters(methodIds = setOf("m_grill"))).single().id)
        assertEquals(2, Search.filter(db, Filters(mealIds = setOf("t_snack", "t_haupt"))).size)
        assertEquals(0, Search.filter(db, Filters(mealIds = setOf("t_snack"), methodIds = setOf("m_airfryer"))).size)
        assertEquals("x", Search.filter(db, Filters(maxMinutes = 30)).single().id)
        assertEquals("y", Search.filter(db, Filters(onlyFavorites = true)).single().id)
        assertEquals(listOf("x", "y"), Search.filter(db, Filters(sort = SortBy.SHORTEST)).map { it.id })
        assertEquals(3, Filters(mealIds = setOf("a", "b"), onlyFavorites = true, query = "zz").count)
    }

    @Test fun zutaten() {
        assertEquals(Ingredient(2.0, "EL", "Öl"), SchemaOrg.parseIngredient("2 EL Öl"))
        assertEquals(Ingredient(0.5, "TL", "Salz"), SchemaOrg.parseIngredient("1/2 TL Salz"))
        assertEquals(Ingredient(1.5, "kg", "Mehl"), SchemaOrg.parseIngredient("1,5 kg Mehl"))
        assertEquals(Ingredient(0.5, "Bund", "Petersilie"), SchemaOrg.parseIngredient("½ Bund Petersilie"))
        assertEquals(Ingredient(null, "", "Salz"), SchemaOrg.parseIngredient("Salz"))
        assertEquals(Ingredient(3.0, "", "Eier"), SchemaOrg.parseIngredient("3 Eier"))
    }

    @Test fun webseite() {
        val html = """<html><script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"WebSite"},{"@type":["Recipe"],"name":"Lachs &amp; Reis","recipeYield":["4","4 Portionen"],"totalTime":"PT1H15M","recipeIngredient":["200 g Reis","2 Filets Lachs"],"recipeInstructions":[{"@type":"HowToSection","itemListElement":[{"@type":"HowToStep","text":"Reis kochen."}]},{"@type":"HowToStep","text":"Lachs braten."}]}]}</script></html>"""
        val r = SchemaOrg.parse(html, "https://x.de/r")!!
        assertEquals("Lachs & Reis", r.title); assertEquals(75, r.minutes); assertEquals(4, r.portions)
        assertEquals(listOf("Reis kochen.", "Lachs braten."), r.steps.map { it.text }); assertEquals(2, r.ingredients.size)
        assertNull(SchemaOrg.parse("<html></html>"))
    }

    @Test fun textMitUeberschriften() {
        val r = TextImport.parse("Pfannkuchen\nZutaten:\n- 250 g Mehl\n- 2 Eier\nZubereitung\n1. Teig rühren.\n2. Ausbacken.")
        assertEquals("Pfannkuchen", r.title)
        assertEquals(listOf("Mehl", "Eier"), r.ingredients.map { it.name })
        assertEquals(listOf("Teig rühren.", "Ausbacken."), r.steps.map { it.text })
    }

    @Test fun textOhneUeberschriften() {
        val r = TextImport.parse("Rührei\n3 Eier\n1 EL Butter\nEier verquirlen und stocken lassen.")
        assertEquals(2, r.ingredients.size); assertEquals(1, r.steps.size)
        assertNotNull(r.title)
    }

    @Test fun kiAntwortMitTextDrumherum() {
        val antwort = """Klar, hier sind deine Rezepte:
```json
{"recipes":[
 {"title":"Lachs vom Grill","meals":["Hauptmahlzeit"],"categories":["Fisch"],"methods":["grill","Räuchern"],"minutes":30,"tempC":180,"portions":2,
  "ingredients":[{"amount":2,"unit":"Filets","name":"Lachs"},{"amount":null,"unit":"","name":"Salz"},"1 EL Öl"],"steps":["Grill heizen.","Lachs grillen."],"note":"mit {Zitrone}"},
 {"title":"Salat","ingredients":[],"steps":[]}
]}
```
Guten Appetit!"""
        val d = AiImport.parse(antwort)
        assertEquals(2, d.size)
        assertEquals("Lachs vom Grill", d[0].recipe.title)
        assertEquals(3, d[0].recipe.ingredients.size)
        assertEquals(Ingredient(1.0, "EL", "Öl"), d[0].recipe.ingredients[2])
        assertEquals("mit {Zitrone}", d[0].recipe.note)
        val db = Defaults.db().copy(recipes = listOf(Recipe(id = "q", title = "salat")))
        assertTrue(AiImport.isDuplicate(db, d[1])); assertTrue(!AiImport.isDuplicate(db, d[0]))
        val x = AiImport.resolve(db, d[0])
        assertEquals(listOf("c_fisch"), x.recipe.categoryIds)
        assertEquals("m_grill", x.recipe.methodIds[0]); assertEquals(1, x.newMethods.size); assertEquals("Räuchern", x.newMethods[0].name); assertEquals(0, x.newCategories.size)
        assertEquals(listOf("t_haupt"), x.recipe.mealIds)
    }

    @Test fun kiAntwortOhneJson() {
        assertTrue(AiImport.parse("Hier ist leider kein Rezept.").isEmpty())
        assertEquals(1, AiImport.parse("""[{"title":"A"}]""").size)
        assertTrue(AiImport.parse(AiImport.prompt(Defaults.db())).isEmpty())
    }

    @Test fun schrittMitGeraeteangaben() {
        assertEquals("5 Min. · 100 °C · Stufe 2 · Linkslauf", Step("x", 300, 100, "2", true).deviceLine())
        assertEquals("1 Min. 30 Sek. · Rühren", Step("x", 90, 0, "Rühren").deviceLine())
        assertEquals("", Step("x").deviceLine())
        val antwort = """{"recipes":[{"title":"Risotto","methods":["Monsieur Cuisine"],"steps":[
            {"text":"Zwiebeln hacken","minutes":0,"seconds":5,"tempC":0,"level":"5","reverse":false},
            {"text":"Reis anbraten","minutes":3,"seconds":0,"tempC":120,"level":"1","reverse":true},"Servieren"]}]}"""
        val d = AiImport.parse(antwort).single()
        assertEquals(listOf("Zwiebeln hacken", "Reis anbraten", "Servieren"), d.recipe.steps.map { it.text })
        assertEquals(Step("Reis anbraten", 180, 120, "1", true), d.recipe.steps[1])
        assertEquals(Step("Servieren"), d.recipe.steps[2])
        val x = AiImport.resolve(Defaults.db(), d)
        assertEquals(listOf("m_mc"), x.recipe.methodIds)
        // alte Daten mit Schritten als Text bleiben lesbar
        val alt = org.json.JSONObject("""{"recipes":[{"id":"1","title":"Alt","steps":["a","b"]}]}""")
        assertEquals(listOf(Step("a"), Step("b")), DbJson.fromJson(alt).recipes[0].steps)
    }

    @Test fun bildAdresseAusRezeptseite() {
        fun page(img: String) = """<script type="application/ld+json">{"@type":"Recipe","name":"A","image":$img}</script>"""
        assertEquals("https://x.de/a.jpg", SchemaOrg.imageUrl(page("\"https://x.de/a.jpg\"")))
        assertEquals("https://x.de/b.jpg", SchemaOrg.imageUrl(page("[\"https://x.de/b.jpg\",\"https://x.de/c.jpg\"]")))
        assertEquals("https://x.de/c.jpg", SchemaOrg.imageUrl(page("{\"@type\":\"ImageObject\",\"url\":\"https://x.de/c.jpg\"}")))
        assertEquals("https://x.de/img/d.jpg", SchemaOrg.imageUrl(page("\"/img/d.jpg\""), "https://x.de/rezept/1"))
        assertNull(SchemaOrg.imageUrl("<html></html>"))
    }

    @Test fun fotoIdBleibtImJson() {
        val db = Db(listOf(Recipe(id = "1", title = "A", photo = "abc")))
        assertEquals("abc", DbJson.fromJson(DbJson.toJson(db)).recipes[0].photo)
    }

    @Test fun kommasInZutatenBleibenZusammen() {
        val z = SchemaOrg.parseIngredient("25 Scheibe Bacon (Frühstücksspeck, ca. 250 g)")
        assertEquals(Ingredient(25.0, "Scheibe", "Bacon (Frühstücksspeck, ca. 250 g)"), z)
        assertEquals(Ingredient(1.5, "l", "Milch"), SchemaOrg.parseIngredient("1,5 l Milch"))
        assertEquals(Ingredient(0.5, "l", "Brühe, heiß"), SchemaOrg.parseIngredient("0,5 l Brühe, heiß"))
        assertEquals(Ingredient(2.5, "kg", "Mehl"), SchemaOrg.parseIngredient("2,5 kg Mehl"))
    }

    @Test fun zerrisseneZutatWirdRepariert() {
        val kaputt = listOf("200 g Schmand", "25 Scheibe Bacon (Frühstücksspeck", "ca. 250 g)", "1 Prise Pfeffer")
        assertEquals(listOf("200 g Schmand", "25 Scheibe Bacon (Frühstücksspeck, ca. 250 g)", "1 Prise Pfeffer"), SchemaOrg.mergeBroken(kaputt))
        assertEquals(listOf("a (b,", "c)"), listOf("a (b,", "c)")) // Kontrolle
        assertEquals(listOf("a (b, c)"), SchemaOrg.mergeBroken(listOf("a (b,", "c)")))
        // Intakte Listen bleiben unverändert, auch mit Klammern
        val ok = listOf("100 g Käse (z. B. Parmesan oder Emmentaler)", "1 Stiel Petersilie (optional)")
        assertEquals(ok, SchemaOrg.mergeBroken(ok))
    }

    @Test fun webseiteMitZerrissenerZutat() {
        val html = """<script type="application/ld+json">{"@type":"Recipe","name":"Bacon Bomb","recipeIngredient":["200 g Schmand","25 Scheibe Bacon (Frühstücksspeck","ca. 250 g)"]}</script>"""
        val r = SchemaOrg.parse(html)!!
        assertEquals(2, r.ingredients.size)
        assertEquals("Bacon (Frühstücksspeck, ca. 250 g)", r.ingredients[1].name)
    }

    @Test fun textImportRepariertUmbruchInKlammer() {
        val r = TextImport.parse("Bacon Bomb\nZutaten\n200 g Schmand\n25 Scheibe Bacon (Frühstücksspeck,\nca. 250 g)\nZubereitung\nMischen.")
        assertEquals(2, r.ingredients.size)
        assertEquals("Bacon (Frühstücksspeck, ca. 250 g)", r.ingredients[1].name)
    }

    @Test fun mengeUndNameInGetrenntenZeilen() {
        val r = TextImport.parse("Bacon Bomb\nZutaten\n200 g Schmand\n25 Scheiben\nBacon (Frühstücksspeck, ca. 250 g)\n1 Prise\nPfeffer\nZubereitung\nMischen.")
        assertEquals(3, r.ingredients.size)
        assertEquals(Ingredient(25.0, "Scheiben", "Bacon (Frühstücksspeck, ca. 250 g)"), r.ingredients[1])
        assertEquals(Ingredient(1.0, "Prise", "Pfeffer"), r.ingredients[2])
    }

    @Test fun zutatenGruppenRoundtripUndKi() {
        val r = Recipe(id = "g", title = "Kuchen", ingredients = listOf(Ingredient(null, "", "Für den Teig", true), Ingredient(200.0, "g", "Mehl")))
        assertEquals(r, DbJson.fromJson(DbJson.toJson(Db(listOf(r)))).recipes.single())
        // Ältere Daten ohne Feld bleiben lesbar
        assertTrue(!DbJson.fromJson(DbJson.toJson(Db(listOf(r.copy(ingredients = listOf(Ingredient(1.0, "", "x"))))))).recipes.single().ingredients.single().heading)
        val ai = AiImport.parse("""```json
{"recipes":[{"title":"Muffins","portions":12,"ingredients":[{"heading":"Für den Teig:"},{"amount":250,"unit":"g","name":"Mehl"},{"group":"Außerdem"},{"amount":1,"unit":"Stück","name":"Ei"}],
"steps":[{"text":"Milch erhitzen.","minutes":7,"level":"3","tempC":90}]}]}
```""").single().recipe
        assertEquals(12, ai.portions)
        assertEquals(listOf(true, false, true, false), ai.ingredients.map { it.heading })
        assertEquals("Für den Teig", ai.ingredients[0].name)
        assertEquals(Step("Milch erhitzen.", 420, 90, "3", false), ai.steps.single())
    }

    @Test fun entwuerfeUeberstehenNeustart() {
        val d = Draft(Recipe(title = "Muffins", portions = 12, minutes = 30, tempC = 180, note = "n",
            ingredients = listOf(Ingredient(null, "", "Für den Teig", true), Ingredient(250.0, "g", "Mehl"), Ingredient(null, "", "Salz")),
            steps = listOf(Step("Milch erhitzen.", 420, 90, "3", true), Step("Backen."))), listOf("Kuchen"), listOf("Backofen"), listOf("Nachtisch"))
        val back = AiImport.parse(AiImport.toJson(listOf(d)))
        assertEquals(listOf(d.copy(recipe = d.recipe.copy(id = back[0].recipe.id))), back)
        val r = DbJson.recipeFromJson(DbJson.recipeToJson(d.recipe))
        assertEquals(d.recipe, r)
    }

    @Test fun mehrereBilder() {
        val r = Recipe(id = "p", title = "Bilder", photo = "a", photos = listOf("b", "c", "a"))
        assertEquals(listOf("a", "b", "c"), r.allPhotoIds)
        assertEquals(r, DbJson.fromJson(DbJson.toJson(Db(listOf(r)))).recipes.single())
        // Ältere Daten ohne photos bleiben lesbar
        val old = org.json.JSONObject(DbJson.recipeToJson(Recipe(id = "q", photo = "x")).toString()).also { it.remove("photos") }
        assertEquals(listOf("x"), DbJson.recipeFromJson(old).allPhotoIds)
    }
}
