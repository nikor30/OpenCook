package io.github.nikor30.opencook

import io.github.nikor30.opencook.driver.Dough
import io.github.nikor30.opencook.driver.INSERT_MAX_SPEED
import io.github.nikor30.opencook.driver.Job
import io.github.nikor30.opencook.driver.SPEED_LEVELS
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Something to put in: weighed when [grams] is known, otherwise ticked off. [note]: "1 TL", "halbiert". */
class Item(val name: String, val grams: Int?, val amount: String, val note: String)

/**
 * One screen of the guided cooking. With a [job] it ends in a run of the cooker; without one it
 * is a hand step that ends with a tap.
 */
class Stage(
    val title: String,
    val text: String,
    val items: List<Item>,
    val job: Job?,
    val optional: Boolean, // "nach Belieben": may be skipped
    val auto: Boolean, // follows a run with nothing to do in between: may start on its own
    val skippable: Boolean,
    val puts: List<String>, // accessories that go on for this stage
    val takes: List<String>, // accessories that come off
    val inUse: List<String>, // what sits on the blades while it runs
) {
    var meanwhile: String? = null // "Währenddessen …": done by hand while this runs
}

/** A recipe made ready to be cooked step by step on this cooker. */
class Guide(
    val view: JSONObject, // the recipe as the core sent it: parsed again for other portions
    val id: String,
    val title: String,
    val servings: Int?, // what the recipe is written for
    val people: Int?, // what the amounts below are for
    val potG: Int, // the most that is in the pot at one time, from the weighed ingredients
    val minutes: Int,
    val ingredients: List<Item>,
    val stages: List<Stage>,
    val finish: List<String>, // hand steps after the last run: shown on the last screen
    val accessories: List<String>, // on the cooker, in the order they are needed
    val extras: List<String>, // pan, sieve … that are needed besides
) {
    companion object {
        private val GERMAN = Locale.GERMAN
        private val OPTIONAL = Regex("nach Belieben|optional|wer mag", RegexOption.IGNORE_CASE)
        private val SPATULA = Regex(",?\\s*(und\\s+)?mit dem Spatel nach unten schieben\\.?", RegexOption.IGNORE_CASE)
        private val DECANT = Regex("\\s+und\\s+umfüllen(?=\\.|$)", RegexOption.IGNORE_CASE)
        private val HANDS = Regex("zugeb|geben|einsetz|aufsetz|einhäng|abnehm|herausnehm|messbecher|spatel|einwieg|verteil|umfüll|einfüll|einleg|legen", RegexOption.IGNORE_CASE)
        private val GRAMS_BEFORE = Regex("(\\d+)\\s*(g|ml)\\s+(?:\\p{L}+\\s+)?$")
        private val PAREN = Regex("\\(([^)]*)\\)")
        private val STOP = setOf(
            "frisch", "gewürfelt", "halbiert", "scheiben", "stücken", "stücke", "kalt", "warm", "nur", "die", "der", "das", "blätter",
            "gehäufter", "gestrichene", "gestrichener", "packung", "würfel", "stängel", "mehligkochend", "festkochend", "grobe",
            "für", "oder", "und", "pulver", "paste", "nach", "geschmack", "zum", "braten", "getrocknete", "getrocknet", "gehackt",
        )
        private val VERB_SKIP = setOf("stufe", "ohne", "messbecher", "kurz", "langsam", "linkslauf", "sanftrührstufe", "knetstufe", "varoma", "teig-modus", "und", "dabei", "lassen", "weiter", "hart", "weich", "fein", "grob", "glatt")

        // On the cooker; the blades are always in.
        private val TOOLS = listOf(
            "Garkorb" to Regex("garkorb", RegexOption.IGNORE_CASE),
            "Dampfgaraufsatz" to Regex("dampfgaraufsatz|(?<!/)varoma(?!/)", RegexOption.IGNORE_CASE), // not the setting "Min./Varoma/"
            "Schneebesen" to Regex("schneebesen", RegexOption.IGNORE_CASE),
            "Klingenschutz" to Regex("klingenschutz|mixerklingenabdeckung", RegexOption.IGNORE_CASE),
        )
        private val EXTRAS = listOf("Pfanne", "Sieb", "Schüssel", "Form", "Backofen", "Blech")
        private val OFF = Regex("herausnehm|abnehm|entfern", RegexOption.IGNORE_CASE)

        // Spoons and cups to grams, so everything can be weighed (the spoon stays beside it).
        private val VOLUME_ML = mapOf(
            "tl" to 5.0, "teelöffel" to 5.0, "tsp" to 5.0, "el" to 15.0, "esslöffel" to 15.0, "tbsp" to 15.0,
            "tasse" to 240.0, "tassen" to 240.0, "cup" to 240.0, "cups" to 240.0, "becher" to 200.0,
        )
        private val MASS_G = mapOf("oz" to 28.35, "lb" to 453.6, "pfund" to 500.0)
        // g per ml; the longer word first, "Puderzucker" before "Zucker". Unknown things stay unweighed.
        private val DENSITY = listOf(
            "puderzucker" to 0.5, "zucker" to 0.85, "mehl" to 0.55, "stärke" to 0.6, "salz" to 1.2, "öl" to 0.92,
            "butter" to 0.95, "wasser" to 1.0, "milch" to 1.03, "sahne" to 1.0, "joghurt" to 1.05, "honig" to 1.4,
            "sirup" to 1.35, "essig" to 1.0, "brühe" to 1.0, "senf" to 1.1, "kakao" to 0.45, "haferflocken" to 0.4,
            "reis" to 0.85, "backpulver" to 0.9, "natron" to 1.0, "hefe" to 0.6, "paprikapulver" to 0.45,
            "zimt" to 0.5, "curry" to 0.45, "pfeffer" to 0.5, "flour" to 0.55, "sugar" to 0.85, "salt" to 1.2,
            "oil" to 0.92, "water" to 1.0, "milk" to 1.03,
        )

        /** Grams for an amount in spoons, cups, ounces or pounds; null when it cannot be weighed. */
        fun toGrams(name: String, amount: Double, unit: String): Double? {
            val u = unit.lowercase(GERMAN).removeSuffix(".")
            MASS_G[u]?.let { return amount * it }
            val ml = VOLUME_ML[u] ?: return null
            val lower = name.lowercase(GERMAN)
            val density = DENSITY.firstOrNull { lower.contains(it.first) }?.second ?: return null
            return amount * ml * density
        }

        private val GRAMS_IN_TEXT = Regex("(\\d+)(\\s*(?:g|ml)\\b)")
        private val STEAMER = Regex("dampfgaraufsatz|einlegeboden|(?<!/)varoma(?!/)", RegexOption.IGNORE_CASE)

        /** [people]: scales the amounts from what the recipe is written for (needs its servings). */
        fun parse(view: JSONObject, people: Int? = null): Guide {
            val recipe = view.optJSONObject("recipe") ?: view
            val servings = if (recipe.isNull("servings")) null else recipe.optInt("servings").takeIf { it > 0 }
            val factor = if (servings != null && people != null) people / servings.toDouble() else 1.0
            val raw = recipe.optJSONArray("ingredients") ?: JSONArray()
            val ingredients = (0 until raw.length()).map { item(raw.getJSONObject(it), factor) }
            val keys = ingredients.map(::keywords)
            val claimed = BooleanArray(ingredients.size)
            val steps = recipe.getJSONArray("steps")
            val stages = ArrayList<Stage>()
            var inUse = listOf<String>()
            var lastRun = false
            var seconds = 0
            val bowl = ArrayList<Item>() // in the pot by now: tells which dough is kneaded
            val named = Dough.entries.firstOrNull { it.name == recipe.optString("dough") }
            for (s in 0 until steps.length()) {
                val step = steps.getJSONObject(s)
                var text = GRAMS_IN_TEXT.replace(step.optString("text").trim()) { "${Math.round(it.groupValues[1].toInt() * factor)}${it.groupValues[2]}" }
                val machine = step.optJSONObject("machine")?.takeIf { step.optString("kind") == "machine" }
                // A hand step at the end of a machine step gets its own screen after the run.
                val after = ArrayList<String>()
                if (machine != null) {
                    val spatula = SPATULA.find(text)
                    if (spatula != null && spatula.range.first == 0) {
                        stages += hand("Mit dem Spatel nach unten schieben", inUse) // first push down, then run
                        lastRun = false
                    } else if (spatula != null) {
                        after += "Mit dem Spatel nach unten schieben"
                    }
                    if (DECANT.containsMatchIn(text)) after += "Umfüllen"
                    text = DECANT.replace(SPATULA.replace(text, "."), "").replace(Regex("\\.\\.+"), ".").trim().removePrefix(".").trim().replace(Regex("^und\\s+", RegexOption.IGNORE_CASE), "")
                    text = text.replaceFirstChar { it.titlecase(GERMAN) }
                }
                val items = claim(text, ingredients, keys, claimed)
                bowl += items
                val puts = TOOLS.filter { it.second.containsMatchIn(text) && !OFF.containsMatchIn(text) }.map { it.first }
                // An insert the recipe never says to take off, but this run is too fast for, has to come off now.
                val level = machine?.optJSONObject("speed")?.let(::level) ?: 0
                val takes = TOOLS.filter { it.second.containsMatchIn(text) && OFF.containsMatchIn(text) }.map { it.first } +
                    inUse.filter { it !in puts && level > (INSERT_MAX_SPEED[INSERT_MODES[it]] ?: SPEED_LEVELS) }
                inUse = (inUse - takes.toSet() + puts).distinct()
                if (machine == null && text.startsWith("Währenddessen") && stages.lastOrNull()?.job != null) {
                    stages.last().meanwhile = text
                    continue
                }
                val optional = OPTIONAL.containsMatchIn(text)
                val job = machine?.let { job(it, text, title(text), inUse, named ?: dough(bowl)) }
                if (job != null) seconds += job.durationS
                stages += Stage(
                    title = if (job != null) title(text) else "Handgriff",
                    text = text,
                    items = items,
                    job = job,
                    optional = optional,
                    auto = job != null && lastRun && !optional && items.isEmpty() && puts.isEmpty() && takes.isEmpty() && !HANDS.containsMatchIn(text),
                    skippable = optional || job == null && text.contains("Spatel", true),
                    puts = puts,
                    takes = takes,
                    inUse = inUse,
                )
                lastRun = job != null
                if (text.contains("umfüllen", true) || "Umfüllen" in after) bowl.clear()
                after.forEach {
                    stages += hand(it, inUse)
                    lastRun = false
                }
            }
            // Hand steps after the last run belong to serving: the last screen lists them.
            val lastJob = stages.indexOfLast { it.job != null }
            val tail = stages.drop(lastJob + 1)
            val moved = lastJob >= 0 && tail.none { st -> st.items.any { it.grams != null } }
            val all = (recipe.optJSONArray("steps")?.let { a -> (0 until a.length()).joinToString(" ") { a.getJSONObject(it).optString("text") } } ?: "")
            // What goes into the pot adds up until something is decanted; the steamer on top does not count.
            // shortcut: evaporation and what is taken out by hand are not subtracted, so this is the upper bound.
            var pot = 0
            var most = 0
            for (st in stages) {
                if (st.text.contains("umfüllen", true)) pot = 0
                if (!STEAMER.containsMatchIn(st.text)) pot += st.items.sumOf { it.grams ?: 0 }
                most = maxOf(most, pot)
            }
            return Guide(
                view = view,
                id = recipe.optString("id"),
                title = recipe.optString("title"),
                servings = servings,
                people = if (servings != null) people ?: servings else null,
                potG = most,
                minutes = (seconds + 59) / 60,
                ingredients = ingredients,
                stages = if (moved) stages.take(lastJob + 1) else stages,
                finish = if (moved) tail.map { it.text } else emptyList(),
                accessories = TOOLS.filter { it.second.containsMatchIn(all) }.map { it.first } + "Messbecher" +
                    (if (all.contains("Spatel", true)) listOf("Spatel") else emptyList()),
                extras = EXTRAS.filter { Regex("\\b$it", RegexOption.IGNORE_CASE).containsMatchIn(all) },
            )
        }

        private fun hand(text: String, inUse: List<String>) =
            Stage("Handgriff", text, emptyList(), null, false, false, true, emptyList(), emptyList(), inUse)

        private val INSERT_MODES = mapOf("Schneebesen" to "whisk", "Klingenschutz" to "gentle")

        private fun level(speed: JSONObject): Int {
            val of = speed.optInt("of", SPEED_LEVELS).takeIf { it > 0 } ?: SPEED_LEVELS
            return Math.round(speed.optInt("level") * SPEED_LEVELS / of.toFloat())
        }

        /** [inUse]: what is on the blades, from this step or an earlier one; its limit holds until it comes off. */
        private fun job(m: JSONObject, text: String, name: String, inUse: List<String>, dough: Dough): Job {
            val speed = m.optJSONObject("speed")
            val level = speed?.let(::level)?.takeIf { it > 0 }
            val temp = if (m.isNull("temp_c")) null else m.optInt("temp_c").takeIf { it > 0 }
            val reverse = speed?.optString("direction") == "reverse"
            val duration = m.optInt("duration_s")
            val mode = when {
                Regex("knetstufe|kneten|teig-modus", RegexOption.IGNORE_CASE).containsMatchIn(text) && temp == null -> "knead"
                text.contains("Reinigungs-Modus", true) -> "clean"
                else -> inUse.firstNotNullOfOrNull { INSERT_MODES[it] } ?: "manual"
            }
            return if (mode == "knead") Job("knead", duration, name = name, dough = dough) else Job(mode, duration, temp, level, reverse && level != null, name)
        }

        /** Which dough lies in the pot, from what was weighed: flour, liquid and fat decide how it wants to be kneaded. */
        fun dough(items: List<Item>): Dough {
            fun sum(vararg words: String) = items.filter { i -> words.any { i.name.contains(it, true) } }.sumOf { it.grams ?: 0 }.toDouble()
            val flour = sum("mehl")
            if (flour == 0.0) return Dough.WHEAT
            val milk = sum("buttermilch")
            val fat = sum("butter", "margarine", "schmalz", "öl") - milk
            val liquid = sum("wasser", "milch", "bier", "joghurt", "quark")
            return when {
                sum("roggenmehl", "roggenvollkornmehl") >= 0.4 * flour -> Dough.RYE
                sum("dinkelmehl", "dinkelvollkornmehl") >= 0.5 * flour -> Dough.SPELT
                fat >= 0.1 * flour && items.any { it.name.contains("hefe", true) } -> Dough.RICH
                fat >= 0.3 * flour || liquid > 0 && liquid < 0.6 * flour -> Dough.FIRM // shortcrust, rolls
                else -> Dough.WHEAT
            }
        }

        /** The verb after the settings: "15 Min./100°C/Linkslauf/Stufe 1 ohne Messbecher köcheln lassen" → "Köcheln". */
        fun title(text: String): String {
            val tail = text.substringAfterLast('/', "")
            val verb = tail.split(Regex("[^\\p{L}-]+")).firstOrNull { it.length > 2 && it.lowercase(GERMAN) !in VERB_SKIP }
            return verb?.replaceFirstChar { it.titlecase(GERMAN) } ?: "Am Gerät"
        }

        private fun number(x: Double): String = when (x) {
            0.5 -> "½"
            0.25 -> "¼"
            0.75 -> "¾"
            1.5 -> "1½"
            else -> x.toString().removeSuffix(".0").replace('.', ',')
        }

        private fun item(i: JSONObject, factor: Double): Item {
            val raw = i.optString("name").trim()
            val paren = PAREN.find(raw)?.groupValues?.get(1)?.trim().orEmpty()
            val parts = PAREN.replace(raw, "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val name = parts.firstOrNull() ?: raw
            val note = (parts.drop(1) + paren).filter { it.isNotEmpty() }.joinToString(" · ")
            // Pieces in quarters ("1½ Zwiebeln"), never less than a quarter.
            val amount = if (i.isNull("amount")) null else (i.optDouble("amount") * factor).let { if (factor == 1.0) it else maxOf(0.25, Math.round(it * 4) / 4.0) }
            val unit = if (i.isNull("unit")) "" else i.optString("unit").trim()
            val grams = when {
                amount == null -> null
                unit.equals("g", true) || unit.equals("ml", true) -> amount
                unit.equals("kg", true) || unit.equals("l", true) -> amount * 1000
                else -> Regex("^(\\d+)\\s*g$").find(paren)?.groupValues?.get(1)?.toDouble()?.times(factor) // "Würfel Hefe (42 g)"
                    ?: toGrams(name, amount, unit)
            }?.let { maxOf(1, Math.round(it).toInt()) }
            val shown = listOfNotNull(amount?.let(::number), unit.takeIf { it.isNotEmpty() && it != "pcs" }).joinToString(" ")
            val spoon = shown.takeIf { grams != null && unit.isNotEmpty() && !unit.equals("g", true) && !unit.equals("kg", true) && !unit.equals("ml", true) && !unit.equals("l", true) && note.isEmpty() }
            return Item(name, grams, if (grams != null) "$grams g" else shown, spoon ?: note)
        }

        private fun words(text: String) = text.lowercase(GERMAN).split(Regex("[^\\p{L}]+")).filter { it.length >= 2 }

        // The main word of an ingredient and its other telling words.
        private fun keywords(item: Item): List<String> {
            val list = words(item.name)
            val main = list.lastOrNull { it !in STOP }
            return list.filter { it !in STOP && (it.length >= 4 || it == main) }
        }

        private fun same(text: String, key: String): Boolean {
            if (text == key) return true
            val shorter = minOf(text.length, key.length)
            if (shorter < 4) return false
            if (text.commonPrefixWith(key).length >= minOf(shorter, 5)) return true
            return shorter >= 5 && (text.endsWith(key) || key.endsWith(text)) // "Sellerie" ↔ "Knollensellerie"
        }

        private fun claim(text: String, all: List<Item>, keys: List<List<String>>, claimed: BooleanArray): List<Item> {
            val lower = text.lowercase(GERMAN)
            val said = words(text)
            val out = ArrayList<Item>()
            val taken = HashSet<String>() // one "Salz" per step, the second one belongs to a later step
            for ((n, item) in all.withIndex()) {
                val key = keys[n].firstOrNull { k -> said.any { same(it, k) } } ?: continue
                val word = said.first { same(it, key) }
                // "die restlichen 300 g Wasser": this step takes a part, the ingredient stays open.
                val before = GRAMS_BEFORE.find(lower.substring(0, maxOf(0, lower.indexOf(word))))
                if (before != null) {
                    if (key in taken) continue
                    taken += key
                    out += Item(item.name, before.groupValues[1].toInt(), "${before.groupValues[1]} g", item.note)
                    continue
                }
                if (claimed[n] || key in taken) continue
                claimed[n] = true
                taken += key
                out += item
            }
            return out
        }
    }
}
