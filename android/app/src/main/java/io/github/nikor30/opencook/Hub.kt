package io.github.nikor30.opencook

import io.github.nikor30.opencook.driver.Job
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime

/** A Home Assistant entity as the OpenCook core prepares it for the standby screen. */
class Tile(
    val id: String,
    val domain: String,
    val icon: String,
    val name: String,
    val value: String,
    val detail: String?,
    val active: Boolean,
    val pressable: Boolean,
    val available: Boolean,
    val untilMs: Long?, // running timers: when it ends
    val volume: Float? = null, // media players: 0–1
)

/** The camera at the door, and whether the bell rang a moment ago. */
class Door(val name: String, val ringing: Boolean, val rung: String?)

/**
 * [present]: a sensor says someone is in the kitchen; null when no sensor can tell.
 * [alerts]: what has been left open for a while, e.g. "Kühlschrank: Tür offen". [shopping]: a shopping list is set up.
 */
class HomeData(
    val weather: Tile?,
    val tiles: List<Tile>,
    val door: Door? = null,
    val present: Boolean? = null,
    val alerts: List<String> = emptyList(),
    val shopping: Boolean = false,
    val lux: Float? = null, // light in the kitchen, when a sensor is chosen
)

/** A recipe as the list shows it. */
/** Someone in the household (a Mealie user). [favorites]: recipe ids, null when the core may not read them. */
class Profile(val user: String, val name: String, val favorites: Set<String>?)

class RecipeCard(
    val id: String,
    val title: String,
    val steps: Int,
    val minutes: Int,
    val servings: Int?,
    val image: Boolean,
    val categories: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
)

/** Today in the household's meal plan; [recipeId] is null for a note like "Reste". */
class Planned(val recipeId: String?, val title: String, val meal: String)

/** A recipe to read through before cooking; [problems]: why this cooker cannot cook it. */
class RecipeDetail(val card: RecipeCard, val ingredients: List<String>, val steps: List<String>, val problems: List<String>)

/** The current step of the recipe that the core's cook mode is walking through. */
class RecipeStep(
    val recipe: String,
    val index: Int,
    val count: Int,
    val kind: String, // machine | user | weigh | wait
    val title: String,
    val text: String,
    val phase: String, // ready | running | stopped | done
    val finished: Boolean,
    val job: Job?, // what a machine step wants set
    val waitRemainingS: Int?,
    val targetG: Int?, // weigh steps
)

/**
 * The optional OpenCook core on the network: it keeps the recipes and the Home Assistant token.
 * The cooker cooks without it; with it the standby screen shows tiles and the current recipe step.
 */
class Hub(private val base: () -> String) {
    val configured get() = base().isNotBlank()

    private fun call(path: String, method: String = "GET", body: JSONObject? = null) = String(bytes(path, method, body))

    private fun bytes(path: String, method: String = "GET", body: JSONObject? = null): ByteArray {
        val connection = URL(base().trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 3000
            connection.readTimeout = 5000
            connection.requestMethod = method
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (connection.responseCode >= 400) {
                // The server says in plain words what is wrong; show that instead of a number.
                val said = runCatching { JSONObject(String(connection.errorStream.readBytes())).optString("detail") }.getOrNull()
                error(said?.takeIf { it.isNotBlank() && !it.startsWith("[") } ?: "HTTP ${connection.responseCode}")
            }
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) null else optString(key)

    private fun tile(t: JSONObject) = Tile(
        id = t.getString("entity_id"),
        domain = t.optString("domain"),
        icon = t.optString("icon"),
        name = t.optString("name"),
        value = t.optString("value"),
        detail = t.text("detail"),
        active = t.optBoolean("active"),
        pressable = t.optBoolean("pressable"),
        available = t.optBoolean("available", true),
        untilMs = t.text("until")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() },
        volume = if (t.isNull("volume")) null else t.optDouble("volume").toFloat(),
    )

    fun home(): HomeData {
        val view = JSONObject(call("/api/home"))
        val tiles = view.optJSONArray("tiles")
        return HomeData(
            weather = view.optJSONObject("weather")?.let(::tile),
            tiles = (0 until (tiles?.length() ?: 0)).map { tile(tiles!!.getJSONObject(it)) },
            door = view.optJSONObject("door")?.let { Door(it.optString("name"), it.optBoolean("ringing"), it.text("rung")) },
            present = if (view.isNull("present")) null else view.optBoolean("present"),
            alerts = view.optJSONArray("alerts")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            shopping = view.optBoolean("shopping"),
            lux = if (view.isNull("lux")) null else view.optDouble("lux").toFloat(),
        )
    }

    /** Puts these on the household's shopping list in Home Assistant. */
    fun shop(items: List<String>) {
        call("/api/home/shopping", "POST", JSONObject().put("items", JSONArray(items)))
    }

    /** Everything Home Assistant could show as a tile: entity id to name. */
    fun entities(): List<Pair<String, String>> {
        val list = JSONArray(call("/api/home/entities"))
        return (0 until list.length()).map { list.getJSONObject(it).run { getString("entity_id") to optString("name") } }
    }

    /** The entities the standby screen shows, in their order. */
    fun shown(): List<String> {
        val list = JSONObject(call("/api/settings")).optJSONArray("ha_entities") ?: return emptyList()
        return (0 until list.length()).map { list.getString(it) }
    }

    fun show(ids: List<String>) {
        call("/api/settings", "PUT", JSONObject().put("ha_entities", JSONArray(ids)))
    }

    /** [action]: play_pause, next, previous, or volume with a [volume] of 0–1. */
    fun media(entityId: String, action: String, volume: Float?) {
        val body = JSONObject().put("entity_id", entityId).put("action", action)
        if (volume != null) body.put("volume", volume.toDouble())
        call("/api/home/media", "POST", body)
    }

    /** The current picture of the camera at the door (JPEG or PNG). */
    fun doorImage(): ByteArray = bytes("/api/home/door/image")

    fun press(entityId: String) {
        call("/api/home/press", "POST", JSONObject().put("entity_id", entityId))
    }

    fun recipes(): List<RecipeCard> {
        val list = JSONArray(call("/api/recipes"))
        return (0 until list.length()).map { card(list.getJSONObject(it)) }
    }

    private fun card(r: JSONObject, steps: Int = r.optInt("steps"), seconds: Int = r.optInt("duration_s"), image: Boolean = r.optBoolean("image")) = RecipeCard(
        id = r.getString("id"),
        title = r.optString("title"),
        steps = steps,
        minutes = (seconds + 59) / 60,
        servings = if (r.isNull("servings")) null else r.optInt("servings"),
        image = image,
        categories = strings(r.optJSONArray("categories")),
        tags = strings(r.optJSONArray("tags")),
    )

    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }

    fun today(): List<Planned> {
        val list = JSONArray(call("/api/today"))
        return (0 until list.length()).map { i ->
            val p = list.getJSONObject(i)
            Planned(p.text("recipe_id"), p.optString("title"), p.optString("meal"))
        }
    }

    /** A message to [user]'s phone through Home Assistant. */
    fun notify(user: String, message: String) {
        call("/api/home/notify", "POST", JSONObject().put("user", user).put("message", message))
    }

    fun recipe(from: RecipeCard): RecipeDetail {
        val out = JSONObject(call("/api/recipes/${from.id}"))
        val recipe = out.getJSONObject("recipe")
        val ingredients = recipe.optJSONArray("ingredients")
        val steps = recipe.getJSONArray("steps")
        val problems = out.optJSONArray("problems")
        return RecipeDetail(
            card = from,
            ingredients = (0 until (ingredients?.length() ?: 0)).map { ingredient(ingredients!!.getJSONObject(it)) },
            steps = (0 until steps.length()).map { i ->
                val step = steps.getJSONObject(i)
                fill(step.text("text") ?: "", recipe).ifBlank { step.text("title")?.takeIf { it.isNotBlank() } ?: KINDS[step.optString("kind")] ?: "Schritt" }
            },
            problems = (0 until (problems?.length() ?: 0)).map { problems!!.getString(it) },
        )
    }

    fun recipeImage(id: String) = bytes("/api/recipes/$id/image")

    /** The recipe made ready for guided cooking on this cooker. */
    fun guide(id: String): Guide = Guide.parse(JSONObject(call("/api/recipes/$id")))

    fun profiles(): List<Profile> {
        val list = JSONArray(call("/api/profiles"))
        return (0 until list.length()).map { i ->
            val p = list.getJSONObject(i)
            val fav = p.optJSONArray("favorites")
            Profile(p.getString("user"), p.optString("name"), fav?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
        }
    }

    fun favorite(user: String, recipeId: String, on: Boolean) {
        call("/api/profiles/$user/favorites/$recipeId", "PUT", JSONObject().put("on", on))
    }

    /** Tells Mealie that [user] cooked this recipe. */
    fun cooked(user: String, recipeId: String) {
        call("/api/profiles/$user/cooked/$recipeId", "POST")
    }

    /** Starts the cook mode with this recipe; the home screen then walks through its steps. */
    fun cook(id: String) {
        call("/api/cook", "POST", JSONObject().put("recipe_id", id))
    }

    fun endCook() {
        call("/api/cook", "DELETE")
    }

    fun step(): RecipeStep? {
        val text = call("/api/cook")
        if (text.isBlank() || text.trim() == "null") return null
        val view = JSONObject(text)
        val run = view.getJSONObject("run")
        val recipe = run.getJSONObject("recipe")
        val steps = recipe.getJSONArray("steps")
        val index = run.getInt("step_index").coerceIn(0, steps.length() - 1)
        val step = steps.getJSONObject(index)
        val settings = view.optJSONObject("settings")
        val title = step.text("title")?.takeIf { it.isNotBlank() }
        return RecipeStep(
            recipe = recipe.optString("title"),
            index = index,
            count = steps.length(),
            kind = step.optString("kind"),
            title = title ?: KINDS[step.optString("kind")] ?: "Schritt",
            text = fill(step.text("text") ?: "", recipe),
            phase = run.optString("phase"),
            finished = run.optBoolean("finished"),
            job = settings?.let {
                Job(
                    durationS = it.getInt("duration_s"),
                    tempC = if (it.isNull("temp_c")) null else it.getInt("temp_c"),
                    speedLevel = if (it.isNull("speed_level")) null else it.getInt("speed_level"),
                    reverse = it.optBoolean("reverse"),
                    name = (title ?: recipe.optString("title")).take(80),
                )
            },
            waitRemainingS = if (view.isNull("wait_remaining_s")) null else view.getInt("wait_remaining_s"),
            targetG = if (step.isNull("target_g")) null else step.getInt("target_g"),
        )
    }

    fun next() {
        call("/api/cook/next", "POST")
    }

    private fun ingredient(item: JSONObject): String {
        val amount = if (item.isNull("amount")) "" else item.get("amount").toString().removeSuffix(".0").replace('.', ',')
        val unit = item.text("unit")?.takeIf { it != "pcs" }?.let { " $it" } ?: ""
        return "$amount$unit ${item.optString("name")}".trim()
    }

    // "{i1}" in a step text stands for an ingredient: "20 g Butter".
    private fun fill(text: String, recipe: JSONObject): String {
        val list = recipe.optJSONArray("ingredients") ?: return text
        var out = text
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            out = out.replace("{${item.optString("id")}}", ingredient(item))
        }
        return out
    }

    companion object {
        private val KINDS = mapOf("machine" to "Maschine", "user" to "Handgriff", "weigh" to "Abwiegen", "wait" to "Warten")
    }
}
