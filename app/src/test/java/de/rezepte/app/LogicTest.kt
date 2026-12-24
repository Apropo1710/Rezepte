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
            steps = listOf("a", "b"), methodIds = listOf("m_grill"))))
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
        assertEquals(listOf("Reis kochen.", "Lachs braten."), r.steps); assertEquals(2, r.ingredients.size)
        assertNull(SchemaOrg.parse("<html></html>"))
    }

    @Test fun textMitUeberschriften() {
        val r = TextImport.parse("Pfannkuchen\nZutaten:\n- 250 g Mehl\n- 2 Eier\nZubereitung\n1. Teig rühren.\n2. Ausbacken.")
        assertEquals("Pfannkuchen", r.title)
        assertEquals(listOf("Mehl", "Eier"), r.ingredients.map { it.name })
        assertEquals(listOf("Teig rühren.", "Ausbacken."), r.steps)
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
}
