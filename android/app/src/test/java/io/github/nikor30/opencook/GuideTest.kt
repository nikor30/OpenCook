package io.github.nikor30.opencook

import io.github.nikor30.opencook.driver.Dough
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    private fun ingredient(name: String, amount: Double?, unit: String?) =
        JSONObject().put("name", name).put("amount", amount ?: JSONObject.NULL).put("unit", unit ?: JSONObject.NULL)

    private fun machine(text: String, seconds: Int, level: Int?, temp: Int? = null, reverse: Boolean = false) = JSONObject()
        .put("kind", "machine").put("text", text)
        .put(
            "machine",
            JSONObject().put("duration_s", seconds).put("temp_c", temp ?: JSONObject.NULL)
                .put("speed", if (level == null) JSONObject.NULL else JSONObject().put("level", level).put("of", 20).put("direction", if (reverse) "reverse" else "forward")),
        )

    private fun user(text: String) = JSONObject().put("kind", "user").put("text", text)

    private fun recipe(ingredients: List<JSONObject>, steps: List<JSONObject>, people: Int? = null) = Guide.parse(
        JSONObject().put("recipe", JSONObject().put("id", "r").put("title", "Test").put("servings", 4).put("ingredients", JSONArray(ingredients)).put("steps", JSONArray(steps))),
        people,
    )

    @Test
    fun portionsScaleWhatIsWeighedAndWhatTheStepsSay() {
        val ingredients = listOf(ingredient("Zwiebel", 1.0, null), ingredient("Wasser", 800.0, "g"), ingredient("Brühe", 1.0, "l"))
        val steps = listOf(
            machine("Zwiebel in den Topf geben, 5 Sek./Stufe 5 zerkleinern.", 5, 10),
            machine("500 g Wasser zugeben, 10 Min./100°C/Stufe 1 kochen.", 600, 2, 100),
            machine("Die restlichen 300 g Wasser und die Brühe zugeben und 5 Min./100°C/Stufe 1 kochen.", 300, 2, 100),
            user("Suppe umfüllen."),
        )
        val four = recipe(ingredients, steps)
        assertEquals(4, four.people)
        assertEquals(1800, four.potG) // 500 + 300 + 1000, the onion has no grams
        val two = recipe(ingredients, steps, people = 2)
        assertEquals(2, two.people)
        assertEquals("½", two.stages[0].items.single().amount)
        assertEquals("250 g Wasser zugeben, 10 Min./100°C/Stufe 1 kochen.", two.stages[1].text)
        assertEquals(250, two.stages[1].items.single().grams)
        assertEquals(listOf(150, 500), two.stages[2].items.map { it.grams })
        assertEquals(900, two.potG)
        assertEquals(600, two.stages[1].job!!.durationS) // times stay
    }

    @Test
    fun tomatoSauceBecomesScreensWithItsIngredients() {
        val g = recipe(
            listOf(
                ingredient("Zwiebel, halbiert", 1.0, null), ingredient("Knoblauchzehen", 2.0, null), ingredient("Olivenöl", 20.0, "g"),
                ingredient("stückige Tomaten (2 Dosen)", 800.0, "g"), ingredient("Salz (1 TL)", 6.0, "g"), ingredient("Zucker", 0.5, "TL"), ingredient("Pfeffer", 1.0, "Prise"),
            ),
            listOf(
                machine("Zwiebel und Knoblauch in den Topf geben, 5 Sek./Stufe 5 zerkleinern und mit dem Spatel nach unten schieben.", 5, 10),
                machine("Olivenöl zugeben und 3 Min./120°C/Stufe 1 dünsten.", 180, 2, 120),
                machine("Tomaten, Salz, Zucker und Pfeffer zugeben und 15 Min./100°C/Linkslauf/Stufe 1 ohne Messbecher köcheln lassen.", 900, 2, 100, reverse = true),
                machine("Nach Belieben 20 Sek./Stufe 6 pürieren, dabei langsam hochdrehen.", 20, 12),
                user("Abschmecken und servieren."),
            ),
        )
        assertEquals(listOf("Zerkleinern", "Handgriff", "Dünsten", "Köcheln", "Pürieren"), g.stages.map { it.title })
        assertEquals("Zwiebel und Knoblauch in den Topf geben, 5 Sek./Stufe 5 zerkleinern.", g.stages[0].text)
        assertEquals(listOf("Zwiebel", "Knoblauchzehen"), g.stages[0].items.map { it.name })
        assertTrue(g.stages[1].skippable)
        assertEquals(20, g.stages[2].items.single().grams)
        val sauce = g.stages[3].items
        assertEquals(listOf("stückige Tomaten", "Salz", "Zucker", "Pfeffer"), sauce.map { it.name })
        assertEquals(listOf(800, 6, 2, null), sauce.map { it.grams }) // ½ TL sugar is weighed too, a pinch is not
        assertEquals("1 TL", sauce[1].note) // grams to weigh, the spoon beside
        assertEquals("2 g", sauce[2].amount)
        assertEquals("½ TL", sauce[2].note) // the spoon stays beside the grams
        assertTrue(g.stages[3].job!!.reverse)
        assertEquals(100, g.stages[3].job!!.tempC)
        assertTrue(g.stages[4].optional)
        assertTrue(g.stages.none { it.auto }) // every run here needs a hand first
        assertEquals(listOf("Abschmecken und servieren."), g.finish)
        assertEquals(listOf("Messbecher", "Spatel"), g.accessories)
    }

    @Test
    fun runsWithNothingToDoInBetweenFollowOnTheirOwn() {
        val g = recipe(
            listOf(ingredient("Champignons", 150.0, "g"), ingredient("Hähnchenbrustfilet", 600.0, "g"), ingredient("Mehl", 35.0, "g"), ingredient("Butter", 50.0, "g")),
            listOf(
                machine("Champignons im Dampfgaraufsatz verteilen, aufsetzen und 25 Min./Varoma/Linkslauf/Stufe 2 garen.", 1500, 4, 120, reverse = true),
                user("Währenddessen das Hähnchen in Streifen schneiden und in einer Pfanne braten."),
                user("Dampfgaraufsatz abnehmen und die Champignons warm stellen."),
                machine("Mehl in den Topf geben und 10 Sek./Stufe 6 verrühren.", 10, 12),
                machine("3 Min./100°C/Stufe 2 aufkochen.", 180, 4, 100),
                machine("Kalte Butter zugeben und 20 Sek./Linkslauf/Stufe 1 unterrühren.", 20, 2, reverse = true),
            ),
        )
        assertEquals(listOf("Garen", "Handgriff", "Verrühren", "Aufkochen", "Unterrühren"), g.stages.map { it.title })
        assertEquals(listOf("Dampfgaraufsatz"), g.stages[0].puts)
        assertEquals(listOf("Dampfgaraufsatz"), g.stages[0].inUse)
        assertTrue(g.stages[0].meanwhile!!.startsWith("Währenddessen das Hähnchen"))
        assertEquals(listOf("Dampfgaraufsatz"), g.stages[1].takes)
        assertTrue(g.stages[1].inUse.isEmpty())
        assertFalse(g.stages[2].auto)
        assertTrue(g.stages[3].auto)
        assertFalse(g.stages[4].auto) // butter goes in first
        assertEquals(listOf("Dampfgaraufsatz", "Messbecher"), g.accessories)
        assertEquals(listOf("Pfanne"), g.extras)
    }

    @Test
    fun aPartOfAnIngredientIsWeighedWhereTheStepSaysSo() {
        val g = recipe(
            listOf(ingredient("Wasser", 470.0, "g"), ingredient("Hefe (42 g)", 1.0, "Würfel"), ingredient("Roggenmehl", 250.0, "g"), ingredient("Dinkelmehl", 400.0, "g")),
            listOf(
                machine("170 g Wasser und die Hefe in den Topf geben und 1 Min./37°C/Stufe 1 auflösen.", 60, 2, 37),
                machine("Dinkelmehl und die restlichen 300 g Wasser zugeben und 30 Sek./Knetstufe kurz unterheben.", 30, 4),
                machine("Roggenmehl zugeben und 5 Min./Knetstufe kneten.", 300, 4),
                user("Den Teig in eine Form geben und im Backofen backen."),
            ),
        )
        assertEquals(listOf(170, 42), g.stages[0].items.map { it.grams })
        assertEquals(listOf("Wasser", "Dinkelmehl"), g.stages[1].items.map { it.name }.sorted().reversed())
        assertEquals(300, g.stages[1].items.first { it.name == "Wasser" }.grams)
        assertEquals("knead", g.stages[2].job!!.mode)
        assertEquals("Unterheben", g.stages[1].title)
        assertNull(g.stages[2].job!!.speedLevel)
        assertEquals(listOf("Form", "Backofen"), g.extras)
    }

    @Test
    fun theFlourDecidesHowItIsKneaded() {
        fun dough(vararg items: Pair<String, Int>) = Guide.dough(items.map { Item(it.first, it.second, "", "") })
        assertEquals(Dough.WHEAT, dough("Mehl" to 500, "Wasser" to 340, "Hefe" to 10))
        assertEquals(Dough.FIRM, dough("Mehl" to 440, "Milch" to 250, "Butter" to 35, "Hefe" to 20))
        assertEquals(Dough.RICH, dough("Mehl" to 500, "Milch" to 250, "Butter" to 80, "frische Hefe" to 20))
        assertEquals(Dough.FIRM, dough("Mehl" to 250, "Butter" to 125)) // shortcrust
        assertEquals(Dough.SPELT, dough("Dinkelmehl Type 630" to 300, "Mehl" to 100, "Wasser" to 260))
        assertEquals(Dough.RYE, dough("Roggenmehl" to 200, "Weizenmehl" to 250, "Buttermilch" to 320))
        assertEquals(Dough.WHEAT, dough("Kartoffeln" to 500))
        // What was decanted before is not in the dough.
        val g = recipe(
            listOf(ingredient("Butter", 200.0, "g"), ingredient("Mehl", 500.0, "g"), ingredient("Wasser", 340.0, "g"), ingredient("Hefe", 10.0, "g")),
            listOf(machine("Butter zugeben, 1 Min./50°C/Stufe 2 schmelzen und umfüllen.", 60, 4, 50), machine("Mehl, Wasser und Hefe zugeben, 3 Min./Teig-Modus kneten.", 180, null)),
        )
        assertEquals(Dough.WHEAT, g.stages.last { it.job != null }.job!!.dough)
    }

    @Test
    fun aSpatulaBeforeTheRunComesFirst() {
        val g = recipe(
            listOf(ingredient("Zwiebel", 1.0, null)),
            listOf(
                machine("Zwiebel in den Topf geben und 3 Sek./Stufe 5 zerkleinern.", 3, 10),
                machine("Mit dem Spatel nach unten schieben und 3 Min./120°C/Stufe 1 andünsten.", 180, 2, 120),
            ),
        )
        assertEquals(listOf("Zerkleinern", "Handgriff", "Andünsten"), g.stages.map { it.title })
        assertEquals("3 Min./120°C/Stufe 1 andünsten.", g.stages[2].text)
    }

    @Test
    fun theVerbNamesTheStep() {
        assertEquals("Köcheln", Guide.title("Tomaten zugeben und 15 Min./100°C/Linkslauf/Stufe 1 ohne Messbecher köcheln lassen."))
        assertEquals("Kochen", Guide.title("Eier einhängen und 14 Min./Varoma/Stufe 1 hart kochen."))
        assertEquals("Am Gerät", Guide.title("Ohne Einstellung."))
    }

    @Test
    fun spoonsCupsAndOuncesBecomeGrams() {
        assertEquals(15.0, Guide.toGrams("Wasser", 1.0, "EL")!!, 0.01)
        assertEquals(132.0, Guide.toGrams("Weizenmehl Type 405", 1.0, "cup")!!, 0.01)
        assertEquals(7.5, Guide.toGrams("Puderzucker", 1.0, "EL")!!, 0.01) // not the density of sugar (12,75 g)
        assertEquals(226.8, Guide.toGrams("Butter", 8.0, "oz")!!, 0.1)
        assertNull(Guide.toGrams("Petersilie", 2.0, "EL")) // unknown: stays a spoon
        assertNull(Guide.toGrams("Pfeffer", 1.0, "Prise"))
    }

    @Test
    fun anInsertStaysOnTheBladesUntilItComesOff() {
        val g = recipe(
            listOf(ingredient("Sahne", 400.0, "g")),
            listOf(
                machine("Schneebesen einsetzen, Sahne zugeben, 2 Min./Stufe 3 schlagen.", 120, 6),
                machine("1 Min./Stufe 4 weiterschlagen.", 60, 8),
                machine("10 Sek./Stufe 8 mixen.", 10, 16),
            ),
        )
        assertEquals(listOf("whisk", "whisk", "manual"), g.stages.map { it.job!!.mode })
        assertEquals(listOf("Schneebesen"), g.stages[2].takes) // too fast for it: the screen asks to take it off …
        assertFalse(g.stages[2].auto) // … and waits for a hand
    }
}
