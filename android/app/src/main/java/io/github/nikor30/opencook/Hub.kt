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

/** One extra of the dishwasher that can be switched on for the next run. */
class DishOption(val id: String, val name: String, val on: Boolean, val available: Boolean)

/** Something the dishwasher uses up, e.g. salt. [text]: how much is left; [ok] is false when it wants a refill. */
class DishSupply(val name: String, val text: String, val ok: Boolean)

/**
 * How the dishwasher has been used. [starts] is the machine's own count; the rest is what the core
 * has watched: runs and minutes of the last 30 days, the program run most, average forecasts in
 * percent, the last run, and the tabs left in the box (null: nobody has counted a pack in).
 */
class DishStats(
    val starts: Int?,
    val monthRuns: Int,
    val monthMin: Int,
    val favourite: String?,
    val energy: Int?,
    val water: Int?,
    val lastStart: Long?, // epoch milliseconds
    val lastMin: Int?,
    val tabsLeft: Int?,
    val tabsPack: Int?,
)

/** "3:58 h" or "12 min". */
fun span(minutes: Int) = if (minutes >= 60) "%d:%02d h".format(minutes / 60, minutes % 60) else "$minutes min"

/** The dishwasher as the core reads it from Home Assistant. [state]: Home Connect's word, e.g. "run" or "finished". */
class Dish(
    val state: String,
    val text: String,
    val program: String?,
    val phase: String?,
    val remainingMin: Int?,
    val progress: Float?, // 0–1
    val doorOpen: Boolean?,
    val power: Boolean?,
    val canStart: Boolean,
    val canAbort: Boolean,
    val selected: String?,
    val programs: List<Pair<String, String>>, // id to name; empty while nothing can be chosen
    val options: List<DishOption>,
    val notes: List<String>, // what the machine asks for, e.g. "Filter reinigen"
    val supplies: List<DishSupply>,
    val energy: Int?, // percent on the machine's own scale, forecast for the program
    val water: Int?,
    val careIn: Int?, // runs until it asks for its care program
    val brand: String?,
    val model: String?,
    val startIn: Int?, // seconds the next start waits; null: cannot be set
    val stats: DishStats?,
) {
    val running get() = state == "run" || state == "pause"

    /** It does something or wants something: more than "ready" or "off". */
    val busy get() = state != "ready" && state != "inactive"

    val left get() = remainingMin?.let(::span)
}

/** One line of the fridge's diagnosis; [level]: ok, hint or bad. */
class FridgeCheck(val name: String, val text: String, val level: String)

/** When the fridge's coils want cleaning: [dueIn] of [total] days are left, null while the timer is not set; [cleaned]: the last time, if known. */
class Coils(val months: Int, val cleaned: String?, val due: String?, val dueIn: Int?, val total: Int?)

/** What the fridge has used: today, and per day on average over [days] full days. */
class FridgeStats(val todayWh: Int, val todayOpenings: Int, val todayOpenS: Int, val days: Int, val dayWh: Int?, val dayOpenings: Int?)

/** The fridge as the core reads it from Home Assistant. The temperatures are what is set: it does not tell what it measures. */
class Fridge(
    val fridge: Int?,
    val freezer: Int?,
    val fridgeRange: IntRange,
    val freezerRange: IntRange,
    val switches: Map<String, Boolean>, // express_cool, express_freeze, learner; only those it reports
    val locked: Boolean, // its own buttons; can only be changed there
    val air: String?, // the air filter's mode; null while the learner runs it
    val airModes: List<String>,
    val doorOpen: Boolean,
    val doors: List<String>, // which ones: fridge, freezer
    val openSince: Long?,
    val checked: String?, // when it last answered a question
    val checks: List<FridgeCheck>,
    val coils: Coils?,
    val stats: FridgeStats?,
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
    val dish: Dish? = null,
    val fridge: Fridge? = null,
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

    private fun dish(d: JSONObject): Dish {
        fun flag(key: String) = if (d.isNull(key)) null else d.optBoolean(key)
        val programs = d.optJSONArray("programs")
        val options = d.optJSONArray("options")
        val notes = d.optJSONArray("notes")
        val supplies = d.optJSONArray("supplies")
        fun count(key: String) = if (d.isNull(key)) null else d.optInt(key)
        return Dish(
            state = d.optString("state"),
            text = d.optString("text"),
            program = d.text("program"),
            phase = d.text("phase"),
            remainingMin = if (d.isNull("remaining_min")) null else d.optInt("remaining_min"),
            progress = if (d.isNull("progress")) null else d.optDouble("progress").toFloat(),
            doorOpen = flag("door_open"),
            power = flag("power"),
            canStart = d.optBoolean("can_start"),
            canAbort = d.optBoolean("can_abort"),
            selected = d.text("selected"),
            programs = (0 until (programs?.length() ?: 0)).map { programs!!.getJSONObject(it).run { getString("id") to optString("name") } },
            options = (0 until (options?.length() ?: 0)).map {
                options!!.getJSONObject(it).run { DishOption(getString("id"), optString("name"), optBoolean("on"), optBoolean("available")) }
            },
            notes = (0 until (notes?.length() ?: 0)).map { notes!!.getString(it) },
            supplies = (0 until (supplies?.length() ?: 0)).map {
                supplies!!.getJSONObject(it).run { DishSupply(optString("name"), optString("text"), optBoolean("ok")) }
            },
            energy = count("energy"),
            water = count("water"),
            careIn = count("care_in"),
            brand = d.text("brand"),
            model = d.text("model"),
            startIn = count("start_in_s"),
            stats = d.optJSONObject("stats")?.run {
                fun whole(key: String) = if (isNull(key)) null else optInt(key)
                DishStats(
                    starts = whole("starts"),
                    monthRuns = optInt("month_runs"),
                    monthMin = optInt("month_min"),
                    favourite = text("favourite"),
                    energy = whole("energy"),
                    water = whole("water"),
                    lastStart = text("last_start")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() },
                    lastMin = whole("last_min"),
                    tabsLeft = whole("tabs_left"),
                    tabsPack = whole("tabs_pack"),
                )
            },
        )
    }

    private fun fridge(f: JSONObject): Fridge {
        fun JSONObject.whole(key: String) = if (isNull(key)) null else optInt(key)
        fun JSONObject.list(key: String) = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        fun range(key: String) = f.getJSONArray(key).let { it.getInt(0)..it.getInt(1) }
        val switches = f.optJSONObject("switches") ?: JSONObject()
        val checks = f.optJSONArray("checks") ?: JSONArray()
        return Fridge(
            fridge = f.whole("fridge"),
            freezer = f.whole("freezer"),
            fridgeRange = range("fridge_range"),
            freezerRange = range("freezer_range"),
            switches = switches.keys().asSequence().associateWith { switches.optBoolean(it) },
            locked = f.optBoolean("locked"),
            air = f.text("air"),
            airModes = f.list("air_modes"),
            doorOpen = f.optBoolean("door_open"),
            doors = f.list("doors"),
            openSince = f.text("open_since")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() },
            checked = f.text("checked"),
            checks = (0 until checks.length()).map { checks.getJSONObject(it).run { FridgeCheck(optString("name"), optString("text"), optString("level")) } },
            coils = f.optJSONObject("coils")?.run { Coils(optInt("months"), text("cleaned"), text("due"), whole("due_in"), whole("total")) },
            stats = f.optJSONObject("stats")?.run {
                FridgeStats(optInt("today_wh"), optInt("today_openings"), optInt("today_open_s"), optInt("days"), whole("day_wh"), whole("day_openings"))
            },
        )
    }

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
            dish = view.optJSONObject("dishwasher")?.let(::dish),
            fridge = view.optJSONObject("fridge")?.let(::fridge),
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

    /** [action]: start, abort, power, program (with its id) or option (with its id). */
    fun wash(action: String, value: String) {
        call("/api/home/dishwasher", "POST", JSONObject().put("action", action).put("value", value))
    }

    /** [action]: fridge or freezer (degrees), switch, air, diagnose, cleaned or months. */
    fun chill(action: String, value: String) {
        call("/api/home/fridge", "POST", JSONObject().put("action", action).put("value", value))
    }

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
