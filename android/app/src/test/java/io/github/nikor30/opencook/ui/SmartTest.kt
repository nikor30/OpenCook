package io.github.nikor30.opencook.ui

import io.github.nikor30.opencook.Guide
import io.github.nikor30.opencook.driver.Dough
import io.github.nikor30.opencook.driver.MAX_DURATION_S
import io.github.nikor30.opencook.driver.checkClamps
import io.github.nikor30.opencook.driver.checkInsert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartTest {
    @Test
    fun everyProgrammeCooksWithinTheDriversLimits() {
        for (p in PROGRAMS) {
            val g = Guide.parse(p.build(if (p.weigh != null) if (p.max < POT_MAX_G) p.max else 250 else 0))
            assertTrue(p.name, g.stages.any { it.job != null })
            assertTrue("${p.name} fits the bowl", g.potG <= POT_MAX_G)
            for (job in g.stages.mapNotNull { it.job }) {
                assertTrue("${p.name}: ${job.durationS} s", job.durationS in 1..MAX_DURATION_S)
                checkInsert(job.mode, job.speedLevel)
                if (job.mode != "knead") checkClamps(job.tempC, job.speedLevel)
            }
        }
    }

    @Test
    fun weighedProgrammesAreWrittenForTheWeight() {
        val quinoa = PROGRAMS.first { it.name == "Quinoa" }
        assertEquals(listOf(400, 2), Guide.parse(quinoa.build(200)).stages[0].items.map { it.grams })
        val pizza = Guide.parse(PROGRAMS.first { it.name == "Pizzateig" }.build(500))
        assertEquals("knead", pizza.stages[0].job!!.mode)
        assertEquals(listOf(310, 5, 13, 10), pizza.stages[0].items.map { it.grams }) // 62 % water, 1 % yeast, 2.5 % salt, 2 % oil
        assertEquals(Dough.FIRM, pizza.stages[0].job!!.dough)
        assertTrue(pizza.stages[1].optional && pizza.stages[2].optional) // kneading on and letting it rise are up to the cook
    }

    @Test
    fun breadIsKneadedByItsFlour() {
        fun bread(name: String) = Guide.parse(PROGRAMS.first { it.name == name }.build(500))
        val wheat = bread("Weizenbrot")
        assertEquals(listOf("manual", null, "knead", "knead", "manual"), wheat.stages.map { it.job?.mode })
        assertEquals(listOf("Wasser"), wheat.stages[0].items.map { it.name }) // yeast and salt only after the rest
        assertEquals(listOf("frische Hefe", "Salz"), wheat.stages[2].items.map { it.name })
        assertEquals(90, wheat.stages[2].job!!.let { it.dough.net(it.durationS) })
        assertEquals(Dough.SPELT, bread("Dinkelbrot").stages[2].job!!.dough)
        val rye = bread("Roggenmischbrot")
        assertEquals(Dough.RYE, rye.stages[0].job!!.dough)
        assertEquals(4, rye.stages[0].items.size)
        assertEquals(1, rye.finish.size)
    }

    @Test
    fun theWaterMakesUpForTheFriction() {
        assertEquals(listOf(20, 18, 23, 30), listOf(waterTemp(Dough.WHEAT, 0.68), waterTemp(Dough.FIRM, 0.62), waterTemp(Dough.SPELT, 0.62), waterTemp(Dough.RYE, 0.72)))
    }

    @Test
    fun cleaningProgrammesRunInTheCleaningMode() {
        val dough = Guide.parse(PROGRAMS.first { it.name == "Teigreste lösen" }.build(0))
        assertEquals(listOf("clean", "clean"), dough.stages.mapNotNull { it.job?.mode })
        assertTrue(dough.stages[1].auto)
        assertEquals("Spülen", dough.stages[1].title)
    }

    @Test
    fun sousVideRunsGentlyWithTheBladeCover() {
        val g = Guide.parse(PROGRAMS.first { it.name == "Sous-vide Lachs" }.build(0))
        assertEquals(listOf("gentle", "gentle"), g.stages.mapNotNull { it.job?.mode })
        assertFalse(g.stages[1].auto) // the fish goes in by hand
    }

    @Test
    fun everyProgrammeHasOneGroupAndAPicture() {
        assertEquals(PROGRAMS.map { it.name }.sorted(), GROUPS.flatMap { (_, ps) -> ps.map { it.name } }.sorted())
        for (p in PROGRAMS) assertTrue(p.picture, PICTURES[p.picture].orEmpty().isNotEmpty())
    }
}
