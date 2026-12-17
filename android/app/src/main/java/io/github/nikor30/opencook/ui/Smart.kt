package io.github.nikor30.opencook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.nikor30.opencook.driver.SPEED_LEVELS
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * A smart programme ("AI-Cooking"): Bimbi writes the recipe itself and then cooks it guided like any
 * other, with the scale, the rings and the weight ledger. [weigh]: what goes on the scale first; the
 * recipe is then written for that weight. Times and temperatures are starting values, not yet
 * cooked on the real pot.
 */
class Program(val name: String, val sub: String, val picture: String, val weigh: String? = null, val build: (Int) -> JSONObject)

// [level]: the cooker's level (1–10); hot runs are capped by the driver anyway.
private fun run(text: String, seconds: Int, temp: Int?, level: Int?, reverse: Boolean = false) = JSONObject()
    .put("kind", "machine").put("text", text)
    .put(
        "machine",
        JSONObject().put("duration_s", seconds).put("temp_c", temp ?: JSONObject.NULL).put(
            "speed",
            if (level == null) JSONObject.NULL else JSONObject().put("level", level * 2).put("of", SPEED_LEVELS).put("direction", if (reverse) "reverse" else "forward"),
        ),
    )

private fun hand(text: String) = JSONObject().put("kind", "user").put("text", text)
private fun g(name: String, grams: Int) = JSONObject().put("name", name).put("amount", maxOf(1, grams)).put("unit", "g")
private fun recipe(id: String, title: String, servings: Int?, items: List<JSONObject>, steps: List<JSONObject>) = JSONObject().put(
    "recipe",
    JSONObject().put("id", "ai-$id").put("title", title).put("servings", servings ?: JSONObject.NULL)
        .put("ingredients", JSONArray(items)).put("steps", JSONArray(steps)),
)
private fun part(w: Int, f: Double) = (w * f).roundToInt()

private fun dough(name: String, picture: String, water: Double, salt: Double, yeast: Double, oil: Double) =
    Program(name, "Mehl wiegen, Bimbi rechnet den Rest", picture, "Mehl") { flour ->
        recipe(
            name.lowercase(), name, null,
            listOfNotNull(g("lauwarmes Wasser", part(flour, water)), g("frische Hefe", part(flour, yeast)), g("Salz", part(flour, salt)), if (oil > 0) g("Olivenöl", part(flour, oil)) else null),
            listOf(
                run("Wasser, Hefe, Salz" + (if (oil > 0) " und Olivenöl" else "") + " zugeben, 3 Min./Teig-Modus kneten.", 180, null, null),
                run("Nach Belieben: Teig im geschlossenen Topf 45 Min./35°C gehen lassen.", 2700, 35, null),
            ),
        )
    }

private fun sousVide(what: String, picture: String, temp: Int, minutes: Int) = Program("Sous-vide $what", "$temp °C · $minutes Min.", picture) { _ ->
    recipe(
        "sv-${what.lowercase()}", "Sous-vide $what", null, listOf(g("Wasser", 1500)),
        listOf(
            run("Klingenschutz einsetzen, Wasser einfüllen und 10 Min./$temp°C/Linkslauf/Stufe 1 vorwärmen.", 600, temp, 1, true),
            run("$what vakuumiert ins Wasser legen, mit Klingenschutz $minutes Min./$temp°C/Linkslauf/Stufe 1 garen.", minutes * 60, temp, 1, true),
            hand("Herausnehmen, trocken tupfen und nach Belieben kurz scharf anbraten."),
        ),
    )
}

val PROGRAMS = listOf(
    Program("Vorspülen", "Topf nach dem Kochen säubern", "rinse") { _ ->
        recipe(
            "rinse", "Vorspülen", null, listOf(g("Wasser", 500)),
            listOf(run("Wasser und einen Spritzer Spülmittel einfüllen, 2 Min./60°C/Stufe 5 spülen.", 120, 60, 5), hand("Spülwasser ausgießen und den Topf klar ausspülen.")),
        )
    },
    Program("Nudeln", "Wasser und Salz passend zur Menge", "pasta") { _ ->
        recipe(
            "pasta", "Nudeln", 2, listOf(g("Wasser", 1200), g("Salz", 12), g("Nudeln", 200)),
            listOf(
                run("Wasser und Salz einfüllen, 10 Min./100°C/Stufe 1 aufkochen.", 600, 100, 1),
                run("Nudeln zugeben und 10 Min./100°C/Linkslauf/Stufe 1 garen.", 600, 100, 1, true),
                hand("Nudeln abgießen."),
            ),
        )
    },
    Program("Reis", "im Garkorb, locker und körnig", "rice") { _ ->
        recipe(
            "rice", "Reis", 2, listOf(g("Wasser", 1000), g("Salz", 5), g("Reis", 150)),
            listOf(
                run("Wasser und Salz einfüllen, Garkorb einsetzen und den Reis hineinwiegen, 20 Min./100°C/Stufe 3 garen.", 1200, 100, 3),
                hand("Garkorb mit dem Spatel herausnehmen und den Reis 2 Min. ruhen lassen."),
            ),
        )
    },
    Program("Quinoa", "wiegen, Bimbi gibt das Wasser dazu", "quinoa", "Quinoa (gewaschen)") { w ->
        recipe(
            "quinoa", "Quinoa", null, listOf(g("Wasser", part(w, 2.0)), g("Salz", part(w, 0.01))),
            listOf(run("Wasser und Salz zugeben, 15 Min./100°C/Linkslauf/Stufe 1 köcheln.", 900, 100, 1, true), hand("Im geschlossenen Topf 5 Min. quellen lassen.")),
        )
    },
    Program("Milchreis", "wiegen, Bimbi gibt Milch und Zucker dazu", "rice-pudding", "Milchreis") { w ->
        recipe(
            "ricepudding", "Milchreis", null, listOf(g("Milch", part(w, 4.0)), g("Zucker", part(w, 0.2))),
            listOf(run("Milch und Zucker zugeben, 35 Min./90°C/Linkslauf/Stufe 1 garen.", 2100, 90, 1, true), hand("Nach Belieben mit Zimt und Zucker servieren.")),
        )
    },
    Program("Polenta", "wiegen, Bimbi gibt das Wasser dazu", "corn", "Polenta (Maisgrieß)") { w ->
        recipe(
            "polenta", "Polenta", null, listOf(g("Wasser", part(w, 4.0)), g("Salz", part(w, 0.03))),
            listOf(run("Wasser und Salz zugeben, 12 Min./100°C/Linkslauf/Stufe 2 köcheln.", 720, 100, 2, true), hand("Nach Belieben Butter und Parmesan unterrühren.")),
        )
    },
    dough("Pizzateig", "pizza", 0.62, 0.025, 0.01, 0.02),
    dough("Brotteig", "bread", 0.68, 0.02, 0.02, 0.0),
    dough("Brötchenteig", "rolls", 0.58, 0.02, 0.03, 0.03),
    Program("Teig gehen lassen", "45 Min. bei 35 °C", "rise") { _ ->
        recipe("rise", "Teig gehen lassen", null, emptyList(), listOf(run("Teig in den Topf geben, im geschlossenen Topf 45 Min./35°C gehen lassen.", 2700, 35, null)))
    },
    Program("Joghurt", "8 Std. bei 42 °C", "yogurt") { _ ->
        recipe(
            "yogurt", "Joghurt", null, listOf(g("H-Milch", 1000), g("Naturjoghurt", 150)),
            listOf(
                run("Milch und Naturjoghurt einfüllen, 3 Min./42°C/Stufe 2 verrühren.", 180, 42, 2),
                run("Deckel zu lassen, 8 Std./42°C fermentieren lassen (ohne Rühren).", 8 * 3600, 42, null),
                hand("In Gläser füllen und mindestens 4 Std. kalt stellen."),
            ),
        )
    },
    Program("Schokolade temperieren", "Kuvertüre glänzend und knackig", "chocolate") { _ ->
        recipe(
            "chocolate", "Schokolade temperieren", null, listOf(g("Kuvertüre", 300)),
            listOf(
                run("Kuvertüre in Stücken zugeben, 10 Sek./Stufe 8 zerkleinern.", 10, null, 8),
                hand("Ein Drittel (100 g) herausnehmen und beiseitestellen."),
                run("4 Min./50°C/Stufe 2 schmelzen.", 240, 50, 2),
                run("Die beiseitegestellte Kuvertüre zugeben, 3 Min./37°C/Stufe 2 temperieren.", 180, 37, 2),
            ),
        )
    },
    sousVide("Lachs", "fish", 50, 25),
    sousVide("Hähnchenbrust", "chicken", 63, 90),
    sousVide("Rinderfilet", "steak", 56, 120),
    sousVide("Eier", "egg", 63, 45),
)

/** How the sheet sorts them: what one looks for first. */
val GROUPS: List<Pair<String, List<Program>>> = listOf(
    "Beilagen" to listOf("Nudeln", "Reis", "Quinoa", "Polenta"),
    "Teige" to listOf("Pizzateig", "Brotteig", "Brötchenteig", "Teig gehen lassen"),
    "Süßes" to listOf("Milchreis", "Joghurt", "Schokolade temperieren"),
    "Sous-vide" to listOf("Sous-vide Lachs", "Sous-vide Hähnchenbrust", "Sous-vide Rinderfilet", "Sous-vide Eier"),
    "Pflege" to listOf("Vorspülen"),
).map { (group, names) -> group to names.map { n -> PROGRAMS.first { it.name == n } } }

/** The smart programmes: pick one; the ones that weigh first show the scale before the recipe. */
@Composable
fun ColumnScope.SmartSheet(panel: Panel, grab: Modifier) {
    val weighing = panel.smartWeigh
    Header(weighing?.name ?: "AI-Cooking", "close-tool", grab) { panel.open(null) }
    if (weighing != null) {
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
            Picture(weighing.picture, Modifier.padding(bottom = 16.dp), size = 120.dp)
            Label("${weighing.weigh} in den Topf geben", 28, weight = FontWeight.SemiBold, align = TextAlign.Center, lines = 2)
            Label("${number(panel.weight)} g", 96, weight = FontWeight.SemiBold)
            Label("Bimbi schreibt das Rezept für genau diese Menge.", 20, color = C.dim, align = TextAlign.Center, lines = 2)
        }
        Row(Modifier.fillMaxWidth().height(96.dp).padding(bottom = 28.dp), Arrangement.spacedBy(12.dp)) {
            Action("smart-back", "Zurück", C.raised, C.text, Modifier.weight(1f).fillMaxHeight()) { panel.smartChoose(null) }
            Action("smart-go", "Weiter mit ${number(panel.weight)} g", C.ok, C.ink, Modifier.weight(1.8f).fillMaxHeight(), enabled = panel.weight >= 20, onClick = panel::smartGo)
        }
        return
    }
    Label("Bimbi schreibt das Rezept selbst und führt dich durch. Zeiten sind Startwerte.", 18, Modifier.padding(bottom = 12.dp), C.dim, lines = 2)
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        for ((group, programs) in GROUPS) {
            Label(group, 20, Modifier.padding(top = 8.dp, start = 4.dp), C.dim, weight = FontWeight.SemiBold)
            programs.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().height(116.dp), Arrangement.spacedBy(12.dp)) {
                    pair.forEach { p ->
                        Target("smart:${PROGRAMS.indexOf(p)}", { panel.smartChoose(p) }, Modifier.weight(1f).fillMaxHeight(), align = Alignment.CenterStart) {
                            Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                                Picture(p.picture, size = 64.dp)
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Label(p.name.removePrefix("$group "), 20, weight = FontWeight.Medium, lines = 1)
                                    Label(p.sub, 14, color = C.dim, lines = 2)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}

/** Asks for the parents' PIN: what a child may not start alone, and changes to the lock itself. */
@Composable
fun PinPad(panel: Panel) {
    val why = panel.pinAsk ?: return
    Column(Modifier.fillMaxWidth().padding(28.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Icon("lock", color = C.accent, size = 40.dp)
        Label(why, 26, weight = FontWeight.SemiBold, align = TextAlign.Center, lines = 3)
        Label(if (panel.pinWrong) "Falsche PIN" else "PIN der Eltern", 20, color = if (panel.pinWrong) C.danger else C.dim)
        Label("● ".repeat(panel.pinTyped.length).ifEmpty { " " }, 36)
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("×", "0", "⌫")).forEach { keys ->
            Row(Modifier.fillMaxWidth().height(84.dp), Arrangement.spacedBy(12.dp)) {
                keys.forEach { k ->
                    Target("pin-$k", { panel.pinKey(k) }, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(24.dp)) { Label(k, 32) }
                }
            }
        }
    }
}
