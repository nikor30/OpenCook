package io.github.nikor30.opencook.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import io.github.nikor30.opencook.driver.HOT_TEMP_C
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nikor30.opencook.App
import io.github.nikor30.opencook.Radio
import io.github.nikor30.opencook.Station
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The cooker's own tiles, in the order the home screen shows them. */
private val OWN = listOf("scale" to "Waage", "hoto" to "Küchenwaage", "timer" to "Timer", "radio" to "Radio", "dish" to "Geschirrspüler", "fridge" to "Kühlschrank", "recipes" to "Rezepte", "smart" to "AI-Cooking", "door" to "Türkamera")
private val DAYS = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

@Composable
fun ColumnScope.SettingsSheet(panel: Panel, grab: Modifier) {
    var page by remember { mutableIntStateOf(0) }
    Header("Einstellungen", "close-settings", grab) { panel.settingsOpen = false }
    Segments(listOf("Kacheln", "Radio", "Wecker", "Anzeige", "Familie", "Gerät"), page, listOf("page-tiles", "page-radio", "page-wake", "page-show", "page-family", "page-device")) { page = it }
    when (page) {
        0 -> TilesPage(panel)
        1 -> StationsPage(panel)
        2 -> WakePage(panel)
        3 -> ShowPage(panel)
        4 -> FamilyPage(panel)
        else -> DevicePage(panel)
    }
}

@Composable
private fun ColumnScope.Page(content: @Composable () -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp).verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
        Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun Group(title: String) {
    Label(title, 14, Modifier.padding(top = 20.dp, bottom = 4.dp), C.dim, FontWeight.Medium)
}

/** A line that is on or off. */
@Composable
private fun Toggle(id: String, name: String, detail: String?, on: Boolean, onClick: () -> Unit) {
    Target(id, onClick, Modifier.fillMaxWidth().height(72.dp), color = if (on) C.high else C.low, shape = RoundedCornerShape(24.dp), align = Alignment.CenterStart) {
        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(name, 20, weight = FontWeight.Medium)
                if (detail != null) Label(detail, 14, color = C.faint)
            }
            Box(Modifier.size(32.dp).background(if (on) C.accent else C.raised, CircleShape), Alignment.Center) {
                if (on) Icon("check", color = C.ink, size = 20.dp)
            }
        }
    }
}

// ---------------------------------------------------------------- tiles

@Composable
private fun ColumnScope.TilesPage(panel: Panel) {
    LaunchedEffect(Unit) { if (panel.serverSet) panel.loadEntities() }
    var find by remember { mutableStateOf("") }
    Page {
        Group("Von diesem Gerät")
        OWN.forEach { (id, name) -> Toggle("own:$id", name, null, id !in panel.hidden) { panel.toggleOwn(id) } }
        if (!panel.serverSet) return@Page
        Group("Aus Home Assistant")
        panel.entityProblem?.let { Label(it, 16, color = C.text, lines = 2) }
        val all = panel.entities ?: return@Page Label("lädt …", 16, color = C.faint)
        val names = all.toMap()
        panel.shown.forEach { id -> Toggle("ha:$id", names[id] ?: id, id, true) { panel.toggleEntity(id) } }
        Field("Kachel hinzufügen", find, "z. B. Kühlschrank, Licht, Steckdose", "Name oder Entität aus Home Assistant", KeyboardType.Text) { find = it }
        val words = find.trim().lowercase()
        if (words.length >= 2) {
            all.filter { (id, name) -> id !in panel.shown && (words in name.lowercase() || words in id) }.take(30)
                .forEach { (id, name) -> Toggle("ha:$id", name, id, false) { panel.toggleEntity(id) } }
        }
    }
}

// ---------------------------------------------------------------- stations

@Composable
private fun ColumnScope.StationsPage(panel: Panel) {
    val radio = panel.radio
    var find by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Station>>(emptyList()) }
    var said by remember { mutableStateOf<String?>(null) }
    // Asks the directory once the hand has stopped typing.
    LaunchedEffect(find) {
        val name = find.trim()
        if (name.length < 3) {
            found = emptyList()
            said = null
            return@LaunchedEffect
        }
        delay(700)
        said = "sucht …"
        val answer = withContext(Dispatchers.IO) { runCatching { radio.search(name) } }
        found = answer.getOrDefault(emptyList())
        said = if (answer.isFailure) "Das Senderverzeichnis antwortet nicht" else if (found.isEmpty()) "Nichts gefunden" else null
    }
    Page {
        radio.speaker?.let { speaker ->
            Group("Das Radio spielt über")
            Toggle("output-bluetooth", speaker, "wird dafür eingeschaltet", radio.output == Radio.BLUETOOTH) { radio.outputTo(Radio.BLUETOOTH) }
            Toggle("output-local", "Lautsprecher im Gerät", "$speaker bleibt verbunden und steuerbar", radio.output == Radio.LOCAL) { radio.outputTo(Radio.LOCAL) }
        }
        Group("Deine Sender")
        val list = radio.stations
        list.forEachIndexed { i, station ->
            Row(Modifier.fillMaxWidth().height(72.dp), Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.weight(1f).fillMaxHeight().glass(C.low, RoundedCornerShape(24.dp)).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Art(radio.logos[station.name], Modifier.size(48.dp), 10.dp)
                    Label(station.name, 20, Modifier.weight(1f), weight = FontWeight.Medium)
                }
                Target("station-up:$i", { radio.move(station, -1) }, Modifier.size(72.dp), i > 0, shape = CircleShape) {
                    Icon("down", Modifier.rotate(180f), color = C.dim)
                }
                Target("station-out:$i", { radio.remove(station) }, Modifier.size(72.dp), shape = CircleShape) { Icon("minus", color = C.dim) }
            }
        }
        Field("Sender hinzufügen", find, "Name, z. B. Radio Zlín", "Aus dem freien Verzeichnis radio-browser.info", KeyboardType.Text) { find = it }
        said?.let { Label(it, 16, color = C.faint) }
        found.forEachIndexed { i, station ->
            val have = list.any { it.url == station.url }
            Toggle("station-add:$i", station.name, null, have) { if (!have) radio.add(station) }
        }
        Action("stations-reset", "Ursprüngliche Sender", C.raised, C.text, Modifier.padding(top = 20.dp).fillMaxWidth().height(76.dp), onClick = radio::reset)
    }
}

// ---------------------------------------------------------------- radio alarm

@Composable
private fun ColumnScope.WakePage(panel: Panel) {
    val on = panel.wakeOn
    val time = "%02d:%02d".format(panel.wakeAt / 60, panel.wakeAt % 60)
    val days = DAYS.filterIndexed { i, _ -> panel.wakeDays and (1 shl i) != 0 }.joinToString(" ").ifEmpty { "an keinem Tag" }
    Page {
        Toggle("wake-on", "Radiowecker", if (on) "$time  ·  $days" else "aus", on) { panel.setWake(on = !on) }
        Group("Uhrzeit")
        Row(Modifier.fillMaxWidth().height(112.dp).then(spot("wake-time")).glass(C.low, RoundedCornerShape(32.dp)).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Target("wake-hour-", { panel.setWake(at = panel.wakeAt - 60) }, Modifier.size(72.dp), shape = CircleShape) { Icon("minus") }
            Target("wake-hour+", { panel.setWake(at = panel.wakeAt + 60) }, Modifier.size(72.dp), shape = CircleShape) { Icon("plus") }
            Label(time, 56, Modifier.weight(1f), weight = FontWeight.Medium, align = TextAlign.Center)
            Target("wake-min-", { panel.setWake(at = panel.wakeAt - 5) }, Modifier.size(72.dp), shape = CircleShape) { Icon("minus") }
            Target("wake-min+", { panel.setWake(at = panel.wakeAt + 5) }, Modifier.size(72.dp), shape = CircleShape) { Icon("plus") }
        }
        Label("Links die Stunden, rechts die Minuten  ·  der Knopf stellt in 5-Minuten-Schritten", 14, color = C.faint, lines = 2)
        Group("Tage")
        Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(8.dp)) {
            DAYS.forEachIndexed { i, day ->
                val set = panel.wakeDays and (1 shl i) != 0
                Target("wake-day:$i", { panel.setWake(days = panel.wakeDays xor (1 shl i)) }, Modifier.weight(1f).fillMaxHeight(), color = if (set) C.high else C.low, shape = CircleShape) {
                    Label(day, 18, color = if (set) C.text else C.dim, weight = FontWeight.Medium)
                }
            }
        }
        Group("Sender")
        val chosen = panel.radio.stations.firstOrNull { it.name == panel.wakeStation } ?: panel.radio.stations.firstOrNull()
        panel.radio.stations.chunked(3).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().height(64.dp), Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { c, station ->
                    val set = station === chosen
                    Target("wake-station:${r * 3 + c}", { panel.setWake(station = station.name) }, Modifier.weight(1f).fillMaxHeight(), color = if (set) C.high else C.low, shape = RoundedCornerShape(20.dp)) {
                        Label(station.name, 16, color = if (set) C.text else C.dim, weight = FontWeight.Medium)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Label("Der Wecker spielt dort, wo das Radio spielt. Ein Bluetooth-Lautsprecher wird dafür geweckt; meldet er sich nicht, spielt das Gerät selbst.", 14, Modifier.padding(top = 12.dp), C.faint, lines = 3)
    }
}

// ---------------------------------------------------------------- the cooker

private val CAL_STEPS = listOf(
    "Topf abnehmen, nichts auf dem Gerät lassen" to "Leer – auf 0 stellen",
    "Leeren Topf ohne Deckel einsetzen" to "Topf steht",
    "Deckel aufsetzen und schließen" to "Deckel ist drauf",
    "Messbecher in den Deckel setzen" to "Messbecher ist drin",
)

/** Screen light, and the scale learning what pot, lid and measuring cup weigh. */
@Composable
private fun ColumnScope.ShowPage(panel: Panel) = Page {
    Group("Helligkeit")
    val floor = panel.lightFloor
    Row(Modifier.fillMaxWidth().height(72.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Target("light-down", { panel.setLight((floor ?: 0.5f) - 0.1f, panel.lightAuto) }, Modifier.size(72.dp), shape = CircleShape) { Label("−", 32) }
        Label(floor?.let { "${Math.round(it * 100)} %" } ?: "wie Android", 24, Modifier.weight(1f), weight = FontWeight.Medium, align = TextAlign.Center)
        Target("light-up", { panel.setLight((floor ?: 0.4f) + 0.1f, panel.lightAuto) }, Modifier.size(72.dp), shape = CircleShape) { Label("+", 32) }
    }
    val lux = panel.home?.lux
    Toggle(
        "light-auto", "Heller, wenn es in der Küche hell ist",
        if (lux != null) "Lichtsensor aus Home Assistant: ${Math.round(lux)} lx" else "Braucht einen Lichtsensor (ha_lux) am OpenCook-Server",
        panel.lightAuto,
    ) { panel.setLight(floor, !panel.lightAuto) }
    if (floor != null) Toggle("light-system", "Android regeln lassen", null, false) { panel.setLight(null, false) }

    Group("Jahreszeit")
    Toggle("seasons", "Feste und Jahreszeiten", "Farben und Bilder neben der Uhr, Schnee und Regen wie draußen", panel.seasons) { panel.changeSeasons(!panel.seasons) }

    Group("Waage einmessen")
    val parts = panel.scaleParts
    val step = panel.calStep
    if (step in 0..3) {
        val (what, done) = CAL_STEPS[step]
        Label("${step + 1}/4  $what", 22, Modifier.padding(vertical = 8.dp), lines = 2, weight = FontWeight.Medium)
        Label("Waage: ${panel.weight} g", 20, color = C.dim)
        Row(Modifier.fillMaxWidth().height(76.dp), Arrangement.spacedBy(12.dp)) {
            Action("cal-cancel", "Abbrechen", C.raised, C.text, Modifier.weight(1f).fillMaxHeight(), onClick = panel::calibrateCancel)
            Action("cal-next", done, C.accent, C.ink, Modifier.weight(1.6f).fillMaxHeight(), onClick = panel::calibrateNext)
        }
    } else {
        Label(
            parts?.let { (pot, lid, cup) -> "Topf $pot g  ·  Deckel $lid g  ·  Messbecher $cup g" } ?: "Noch nicht eingemessen. Danach weiß das geführte Kochen, wie viel wirklich im Topf ist.",
            20, Modifier.padding(vertical = 8.dp), lines = 3,
        )
        Action("cal-start", if (parts == null) "Waage einmessen" else "Neu einmessen", C.raised, C.text, Modifier.fillMaxWidth().height(76.dp), onClick = panel::calibrate)
    }
}

/** When dinner is, the phone, the child lock and what someone cannot eat. */
@Composable
private fun ColumnScope.FamilyPage(panel: Panel) = Page {
    var dinner by remember { mutableStateOf(panel.dinner) }
    Field("Abendessen um", dinner, "18:30", "Die Kachel „Heute“ sagt, wann du anfangen musst", KeyboardType.Text) {
        dinner = it
        panel.changeDinner(it.trim())
    }
    Group("Handy")
    Toggle("phone", "Aufs Handy, wenn niemand in der Küche ist", "Fertig, wartet, Timer, Wasser fast verkocht, Zeit zum Kochen", panel.phone) { panel.changePhone(!panel.phone) }

    Group("Kindersicherung")
    var pin by remember { mutableStateOf("") }
    Toggle(
        "kid-lock", "Kindersicherung",
        if (panel.pinSet || pin.length == 4) "Kinder allein: bis ${HOT_TEMP_C} °C und Stufe ${level(KID_MAX_SPEED)}, mehr nur mit PIN" else "Erst unten eine PIN mit 4 Ziffern eingeben",
        panel.kidLock,
    ) { panel.setKidLock(!panel.kidLock, pin = pin.takeIf { it.length == 4 }) }
    panel.profiles.forEach { p ->
        val child = p.user in panel.kids
        Toggle("kid-${p.user}", "${p.name} ist ein Kind", null, child) { panel.setKidLock(panel.kidLock, if (child) panel.kids - p.user else panel.kids + p.user) }
    }
    Field(if (panel.pinSet) "Neue PIN" else "PIN der Eltern", pin, "4 Ziffern", "Wird gefragt, wenn ein Kind mehr will; Ändern fragt die alte PIN", KeyboardType.NumberPassword) {
        pin = it.filter(Char::isDigit).take(4)
    }
    if (panel.pinSet && pin.length == 4) Action("pin-save", "PIN ändern", C.raised, C.text, Modifier.fillMaxWidth().height(64.dp)) { panel.setKidLock(panel.kidLock, pin = pin); pin = "" }

    Group("Verträgt nicht")
    panel.profiles.forEach { p ->
        var text by remember(p.user) { mutableStateOf(panel.avoids(p.user).joinToString(", ")) }
        Field(p.name, text, "Nüsse, Sellerie", "Rezepte mit diesen Zutaten zeigen eine Warnung", KeyboardType.Text) {
            text = it
            panel.setAvoids(p.user, it)
        }
    }
    if (panel.profiles.isEmpty()) Label("Die Familie kommt aus Mealie, sobald der OpenCook-Server erreichbar ist.", 18, color = C.dim, lines = 2)
}

@Composable
private fun ColumnScope.DevicePage(panel: Panel) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val focus = LocalFocusManager.current
    var core by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    LaunchedEffect(panel.settingsOpen) {
        core = app.core
        link = app.link
        focus.clearFocus() // puts the keyboard away with the sheet
    }
    val save = {
        app.configure(link, core)
        panel.refresh()
        panel.settingsOpen = false
    }
    Field("OpenCook-Server", core, "http://192.168.1.10:8080", "Bringt Rezepte und die Kacheln aus Home Assistant auf diesen Bildschirm") { core = it }
    Field("Anschluss zum Gerät", link, App.DEFAULT_LINK, "Die serielle Schnittstelle des Kochroboters") { link = it }
    Label(
        app.address()?.let { "Home Assistant erreicht den Kochroboter unter $it" } ?: "Kein Netzwerk",
        16, Modifier.padding(top = 24.dp), C.dim, lines = 2,
    )
    Action("save", "Speichern", C.accent, C.ink, Modifier.padding(top = 24.dp).fillMaxWidth().height(76.dp), onClick = save)
    Spacer(Modifier.weight(1f))
    Row(Modifier.padding(bottom = 28.dp).fillMaxWidth().height(64.dp), Arrangement.spacedBy(12.dp)) {
        val open = { intent: Intent -> runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        val small = Modifier.weight(1f).fillMaxHeight()
        // The way back: the maker's app, which takes over the serial port while it is in front.
        Target("stock", { open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(App.STOCK_APP)) }, small, color = C.raised) {
            Label("Original-App öffnen", 16, weight = FontWeight.Medium)
        }
        Target("system", { open(Intent(Settings.ACTION_SETTINGS)) }, small, color = C.raised) {
            Label("Android-Einstellungen", 16, weight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Field(label: String, value: String, example: String, help: String, type: KeyboardType = KeyboardType.Uri, onChange: (String) -> Unit) {
    Label(label, 14, Modifier.padding(top = 20.dp, bottom = 8.dp), C.dim, FontWeight.Medium)
    BasicTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().glass(C.low, RoundedCornerShape(24.dp)).padding(20.dp),
        textStyle = TextStyle(color = C.text, fontSize = 20.sp, fontFamily = Figtree),
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        singleLine = true,
        cursorBrush = SolidColor(C.accent),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Label(example, 20, color = C.faint)
                inner()
            }
        },
    )
    Label(help, 14, Modifier.padding(top = 8.dp), C.faint, lines = 2)
}
