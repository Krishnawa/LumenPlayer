package com.lumen.player

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val permission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load() }

    private fun load() {
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) Player.scan()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Player.init(this)
        val wanted = mutableListOf(permission)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        ask.launch(wanted.toTypedArray())
        setContent { Root() }
    }

    override fun onResume() { super.onResume(); load() }
}

@Composable
fun Root() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var theme by remember { mutableStateOf(prefs.getString("theme", "System")!!) }
    val dark = theme == "Dark" || theme == "AMOLED" || (theme == "System" && isSystemInDarkTheme())
    val night = darkColorScheme(
        primary = Color(0xFFA8D58A), onPrimary = Color(0xFF16380A),
        secondaryContainer = Color(0xFF3B4B33), onSecondaryContainer = Color(0xFFD7E8CA),
        background = Color(0xFF11140F), surface = Color(0xFF11140F),
        surfaceVariant = Color(0xFF2A2F26), surfaceContainer = Color(0xFF1D211A))
    val colors = when {
        theme == "AMOLED" -> night.copy(background = Color.Black, surface = Color.Black)
        dark -> night
        else -> lightColorScheme(primary = Color(0xFF3F6A2A), secondaryContainer = Color(0xFFD5E8C8),
            background = Color(0xFFF8FAF0), surface = Color(0xFFF8FAF0))
    }
    val view = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        val window = (view.context as android.app.Activity).window
        androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.decorView.setBackgroundColor(
            colors.background.toArgb())
    }
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Box(Modifier.systemBarsPadding()) {
                App(theme) { theme = it; prefs.edit().putString("theme", it).apply() }
            }
        }
    }
}

private enum class Overlay { None, Playing, Lyrics, Queue, Sound }

@Composable
fun App(theme: String, setTheme: (String) -> Unit) {
    var tab by remember { mutableStateOf(0) }
    var overlay by remember { mutableStateOf(Overlay.None) }
    // Kept here so the chosen library view survives opening the player.
    var section by remember { mutableStateOf(0) }
    var group by remember { mutableStateOf<String?>(null) }

    if (overlay != Overlay.None) {
        val back = {
            overlay = if (overlay == Overlay.Playing || Player.current == null) Overlay.None else Overlay.Playing
        }
        BackHandler(onBack = back)
        when (overlay) {
            Overlay.Playing -> NowPlaying(back) { overlay = it }
            Overlay.Lyrics -> LyricsScreen(back)
            Overlay.Queue -> QueueScreen(back)
            else -> EqScreen(back)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                0 -> Home()
                1 -> Library(section, { section = it; group = null }, group) { group = it }
                else -> SettingsScreen(theme, setTheme) { overlay = Overlay.Sound }
            }
        }
        Player.current?.let { MiniPlayer(it) { overlay = Overlay.Playing } }
        NavigationBar {
            listOf("Home" to Icons.Filled.Home, "Library" to Icons.Filled.LibraryMusic,
                "Settings" to Icons.Filled.Settings).forEachIndexed { i, (name, icon) ->
                NavigationBarItem(tab == i, { tab = i }, { Icon(icon, null) }, label = { Text(name) })
            }
        }
    }
}

@Composable
fun MiniPlayer(song: Song, open: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(20.dp),
        modifier = Modifier.padding(8.dp)) {
        Row(Modifier.clickable(onClick = open), verticalAlignment = Alignment.CenterVertically) {
            SongRow(song, Modifier.weight(1f))
            PlayButton()
            IconButton({ Player.skip(1) }) { Icon(Icons.Filled.SkipNext, "Next") }
        }
    }
}

@Composable
private fun Title(text: String) =
    Text(text, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(16.dp))

@Composable
private fun SongList(list: List<Song>) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.id }) { song -> SongRow(song, Modifier.fillMaxWidth().clickable { Player.play(song, list) }) }
    }
}

@Composable
fun Home() {
    var query by remember { mutableStateOf("") }
    // Higher MediaStore ids are newer additions.
    val list =
        if (query.isBlank()) Player.songs.sortedByDescending { it.id }.take(30)
        else Player.songs.filter { s ->
            listOf(s.title, s.artist, s.album).any { it.contains(query, true) }
        }
    Column {
        Title("Home")
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Search your music") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
            shape = RoundedCornerShape(28.dp), singleLine = true)
        Text(if (query.isBlank()) "Recently added" else "${list.size} results",
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
        if (Player.songs.isEmpty())
            Text("No FLAC or WAV files found. Add music and allow audio access.", Modifier.padding(horizontal = 16.dp))
        SongList(list)
    }
}

@Composable
fun Library(section: Int, setSection: (Int) -> Unit, group: String?, setGroup: (String?) -> Unit) {
    val names = listOf("Songs", "Albums", "Artists")
    val key: (Song) -> String = { if (section == 1) it.album else it.artist }
    Column {
        Title("Library")
        TabRow(section) { names.forEachIndexed { i, n -> Tab(section == i, { setSection(i) }, text = { Text(n) }) } }
        when {
            section == 0 -> SongList(Player.songs)
            group != null -> {
                BackHandler { setGroup(null) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ setGroup(null) }) { Icon(Icons.Filled.ArrowBack, "Back") }
                    Text(group, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
                SongList(Player.songs.filter { key(it) == group }.sortedBy { it.track })
            }
            else -> {
                val groups = Player.songs.groupBy(key).toList().sortedBy { it.first.lowercase() }
                LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize()) {
                    items(groups, key = { it.first }) { (name, songs) ->
                        Column(Modifier.clickable { setGroup(name) }.padding(10.dp)) {
                            Cover(songs.first(), Modifier.fillMaxWidth().aspectRatio(1f))
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${songs.size} songs", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(theme: String, setTheme: (String) -> Unit, openSound: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Title("Settings")
        Text("Appearance", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary)
        listOf("System", "Light", "Dark", "AMOLED").forEach { name ->
            Row(Modifier.fillMaxWidth().clickable { setTheme(name) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(theme == name, { setTheme(name) })
                Text(name)
            }
        }
        ListItem(headlineContent = { Text("Sound") },
            supportingContent = { Text(if (Player.bitPerfect) "Bit-perfect" else "EQ mode") },
            leadingContent = { Icon(Icons.Filled.Tune, null) }, modifier = Modifier.clickable(onClick = openSound))
        ListItem(headlineContent = { Text("Rescan library") },
            supportingContent = { Text("${Player.songs.size} songs") },
            leadingContent = { Icon(Icons.Filled.Refresh, null) },
            modifier = Modifier.clickable { runCatching { Player.scan() } })
    }
}

@Composable
fun Cover(song: Song, modifier: Modifier) {
    val context = LocalContext.current
    val art by produceState<Bitmap?>(null, song.id) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(song.uri, Size(800, 800), null) }.getOrNull()
        }
    }
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF26232F)), Alignment.Center) {
        val a = art
        if (a != null) Image(a.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Filled.MusicNote, null, tint = Color.Gray)
    }
}

@Composable
fun SongRow(song: Song, modifier: Modifier) {
    Row(modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(song, Modifier.size(48.dp))
        Column(Modifier.padding(start = 12.dp)) {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, maxLines = 1, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun PlayButton() {
    IconButton({ Player.toggle() }) {
        Icon(if (Player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", Modifier.size(36.dp))
    }
}

private fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
private fun NowPlaying(close: () -> Unit, open: (Overlay) -> Unit) {
    val song = Player.current ?: return
    var position by remember { mutableStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var sleepMenu by remember { mutableStateOf(false) }
    LaunchedEffect(song.id) { while (true) { position = Player.positionMs; delay(250) } }
    val accent = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            IconButton(close) { Icon(Icons.Filled.KeyboardArrowDown, "Close") }
            IconButton({ open(Overlay.Sound) }) { Icon(Icons.Filled.Tune, "Sound settings") }
        }
        Box(Modifier.weight(1f), Alignment.Center) { Cover(song, Modifier.aspectRatio(1f)) }
        Text(song.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp))
        Text(song.artist, color = Color.Gray, maxLines = 1, modifier = Modifier.fillMaxWidth())
        // Quality chip: file info plus what the output is really doing.
        if (Player.status.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(50), modifier = Modifier.padding(top = 10.dp)) {
            Text(Player.status, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
        val length = song.durationMs.coerceAtLeast(1)
        Slider(drag ?: (position.toFloat() / length).coerceIn(0f, 1f), { drag = it },
            onValueChangeFinished = { drag?.let { Player.seek((it * length).toLong()) }; drag = null })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(time(position)); Text(time(song.durationMs)) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            IconButton({ Player.shuffle() }) { Icon(Icons.Filled.Shuffle, "Shuffle upcoming songs") }
            IconButton({ Player.skip(-1) }) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp)) }
            FilledTonalIconButton({ Player.toggle() }, Modifier.size(72.dp)) {
                Icon(if (Player.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause", Modifier.size(40.dp))
            }
            IconButton({ Player.skip(1) }) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp)) }
            IconButton({ Player.repeatOne = !Player.repeatOne }) {
                Icon(Icons.Filled.RepeatOne, "Repeat one", tint = if (Player.repeatOne) accent else Color.Gray)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceEvenly) {
            TextButton({ open(Overlay.Lyrics) }) { Text("Lyrics") }
            TextButton({ open(Overlay.Queue) }) { Text("Queue") }
            Box {
                TextButton({ sleepMenu = true }) {
                    Text(if (Player.sleepMinutes > 0) "Sleep: ${Player.sleepMinutes}m" else "Sleep")
                }
                DropdownMenu(sleepMenu, { sleepMenu = false }) {
                    listOf(0, 15, 30, 60).forEach { m ->
                        DropdownMenuItem({ Text(if (m == 0) "Off" else "$m minutes") },
                            { Player.sleepAfter(m); sleepMenu = false })
                    }
                }
            }
        }
    }
}

@Composable
fun QueueScreen(close: () -> Unit) {
    Column {
        IconButton(close) { Icon(Icons.Filled.Close, "Close") }
        Title("Queue")
        val queue = Player.queue
        LazyColumn {
            items(queue, key = { it.id }) { song ->
                val playing = song.id == Player.current?.id
                SongRow(song, Modifier.fillMaxWidth()
                    .background(if (playing) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { Player.play(song, queue) })
            }
        }
    }
}

@Composable
fun LyricsScreen(close: () -> Unit) {
    val song = Player.current ?: return
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("lyrics", Context.MODE_PRIVATE) }
    var saved by remember(song.id) { mutableStateOf(prefs.getString(song.id.toString(), null)) }
    var target by remember { mutableStateOf(song.id) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.edit().putString(target.toString(), uri.toString()).apply()
            saved = prefs.getString(song.id.toString(), null)
        }
    }
    val lines by produceState(emptyList<Line>(), saved) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(Uri.parse(saved))!!.bufferedReader().use { parseLrc(it.readText()) }
            }.getOrDefault(emptyList())
        }
    }
    var position by remember { mutableStateOf(0L) }
    LaunchedEffect(song.id) { while (true) { position = Player.positionMs; delay(200) } }
    val active = lines.indexOfLast { it.timeMs <= position }
    val state = rememberLazyListState()
    LaunchedEffect(active) { if (active >= 0) state.animateScrollToItem(maxOf(0, active - 3)) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            IconButton(close) { Icon(Icons.Filled.Close, "Close") }
            TextButton({ target = song.id; pick.launch(arrayOf("*/*")) }) { Text("Choose .lrc file") }
        }
        if (lines.isEmpty()) Text("No synced lyrics for this song. Choose an .lrc file.", Modifier.padding(16.dp))
        LazyColumn(state = state, modifier = Modifier.weight(1f)) {
            itemsIndexed(lines) { i, line ->
                Text(line.text.ifEmpty { "♪" }, style = MaterialTheme.typography.headlineSmall,
                    color = if (i == active) MaterialTheme.colorScheme.primary else Color.Gray,
                    modifier = Modifier.fillMaxWidth().clickable { Player.seek(line.timeMs) }.padding(16.dp, 8.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.Center) { PlayButton() }
    }
}

@Composable
fun EqScreen(close: () -> Unit) {
    var gains by remember { mutableStateOf(EqSettings.gains) }
    var bass by remember { mutableStateOf(EqSettings.bass) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        IconButton(close) { Icon(Icons.Filled.Close, "Close") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(Player.bitPerfect, { Player.changeMode(true) }, { Text("Bit-perfect") })
            FilterChip(!Player.bitPerfect, { Player.changeMode(false) }, { Text("EQ") })
        }
        Text("Changing mode pauses playback. Turn the volume down before you resume.",
            style = MaterialTheme.typography.bodySmall)
        if (!Player.bitPerfect) {
            EqSettings.freqs.forEachIndexed { i, f ->
                Text("${f.toInt()} Hz   %+.1f dB".format(gains[i]))
                Slider(gains[i], { v ->
                    gains = gains.copyOf().also { it[i] = v }
                    EqSettings.gains = gains
                }, valueRange = -12f..12f)
            }
            Text("Bass boost   %.1f dB".format(bass))
            Slider(bass, { bass = it; EqSettings.bass = it }, valueRange = 0f..9f)
        }
    }
}
