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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFB9A7FF), background = Color(0xFF0E0D13))) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.systemBarsPadding()) { App() }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); load() }
}

@Composable
fun App() {
    var full by remember { mutableStateOf(false) }
    var eq by remember { mutableStateOf(false) }
    when {
        eq -> { BackHandler { eq = false }; EqScreen { eq = false } }
        full && Player.current != null -> { BackHandler { full = false }; NowPlaying({ full = false }, { eq = true }) }
        else -> Library({ full = true }, { eq = true })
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
fun Library(openPlayer: () -> Unit, openEq: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val list = Player.songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
            IconButton(openEq) { Icon(Icons.Filled.Tune, "Sound settings") }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Search songs or artists") }, singleLine = true)
        if (list.isEmpty()) Text("No FLAC or WAV files found. Add music and allow audio access.", Modifier.padding(16.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.id }) { song ->
                SongRow(song, Modifier.clickable { Player.play(song, list) })
            }
        }
        Player.current?.let { song ->
            Surface(tonalElevation = 6.dp, shape = RoundedCornerShape(18.dp), modifier = Modifier.padding(8.dp)) {
                Row(Modifier.clickable(onClick = openPlayer), verticalAlignment = Alignment.CenterVertically) {
                    SongRow(song, Modifier.weight(1f))
                    PlayButton()
                }
            }
        }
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
fun NowPlaying(close: () -> Unit, openEq: () -> Unit) {
    val song = Player.current ?: return
    var position by remember { mutableStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(song.id) { while (true) { position = Player.positionMs; delay(250) } }
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            IconButton(close) { Icon(Icons.Filled.KeyboardArrowDown, "Close") }
            IconButton(openEq) { Icon(Icons.Filled.Tune, "Sound settings") }
        }
        Cover(song, Modifier.weight(1f, fill = false).aspectRatio(1f))
        Spacer(Modifier.height(20.dp))
        Text(song.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2)
        Text(song.artist, color = Color.Gray)
        Text(Player.status, color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
        val length = song.durationMs.coerceAtLeast(1)
        Slider(drag ?: (position.toFloat() / length).coerceIn(0f, 1f), { drag = it },
            onValueChangeFinished = { drag?.let { Player.seek((it * length).toLong()) }; drag = null })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(time(position)); Text(time(song.durationMs)) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            IconButton({ Player.skip(-1) }) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp)) }
            PlayButton()
            IconButton({ Player.skip(1) }) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp)) }
        }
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
