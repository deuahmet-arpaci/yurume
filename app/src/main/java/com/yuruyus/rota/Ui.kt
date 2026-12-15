package com.yuruyus.rota

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun RotaApp(vm: AppVm) {
    if (vm.user == null) { LoginScreen(vm); return }
    Scaffold(bottomBar = {
        NavigationBar {
            listOf("Harita" to Icons.Default.Map, "Geçmiş" to Icons.Default.History, "Profil" to Icons.Default.Person)
                .forEachIndexed { i, (t, ic) ->
                    NavigationBarItem(selected = vm.tab == i, onClick = { vm.tab = i },
                        icon = { Icon(ic, t) }, label = { Text(t) })
                }
        }
    }) { pad ->
        Box(Modifier.padding(pad)) {
            when (vm.tab) { 0 -> MapScreen(vm); 1 -> HistoryScreen(vm); else -> ProfileScreen(vm) }
        }
    }
    vm.pending?.let { RateDialog(vm, it) }
    vm.feedbackAt?.let { FeedbackDialog(vm, it) }
}

@Composable
fun LoginScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Yürüyüş Rotam", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text("Eğim, güvenlik, sessizlik ve kalori hedefine göre kişiselleştirilmiş, topluluk puanlı yürüyüş rotaları",
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(32.dp))
        Button(enabled = !loading, onClick = {
            loading = true; err = null
            scope.launch {
                GoogleAuth.signIn(ctx).onSuccess { vm.onSignedIn(it) }.onFailure { err = it.message ?: it.toString() }
                loading = false
            }
        }) { Text(if (loading) "Bekleyin…" else "Google hesabıyla giriş yap") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(enabled = !loading, onClick = {
            loading = true; err = null
            scope.launch {
                GoogleAuth.signInGuest().onSuccess { vm.onSignedIn(it) }.onFailure { err = it.message ?: it.toString() }
                loading = false
            }
        }) { Text("Hesapsız devam et (misafir)") }
        err?.let { Spacer(Modifier.height(12.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

private fun line(m: MapView, pts: List<GeoPoint>, color: Int) = Polyline(m).apply {
    setPoints(pts); outlinePaint.color = color; outlinePaint.strokeWidth = 12f
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var showSettings by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf<GeoPoint?>(null) }
    var addPoiAt by remember { mutableStateOf<GeoPoint?>(null) }
    var selPoi by remember { mutableStateOf<Poi?>(null) }

    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.any { v -> v }) vm.refreshLocation()
    }
    LaunchedEffect(Unit) {
        val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (ok) vm.refreshLocation()
        else perm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = ctx.packageName
            osmdroidBasePath = ctx.cacheDir
            osmdroidTileCache = File(ctx.cacheDir, "tiles")
        }
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(vm.mapZoom)
            controller.setCenter(vm.myLoc ?: vm.mapCenter)
            overlays.add(MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint?) = false
                override fun longPressHelper(p: GeoPoint?): Boolean { pressed = p; return true }
            }))
        }
    }
    DisposableEffect(lifecycle) {
        val ob = LifecycleEventObserver { _, e ->
            when (e) { Lifecycle.Event.ON_RESUME -> map.onResume(); Lifecycle.Event.ON_PAUSE -> map.onPause(); else -> {} }
        }
        lifecycle.addObserver(ob)
        onDispose {
            lifecycle.removeObserver(ob)
            vm.mapCenter = GeoPoint(map.mapCenter.latitude, map.mapCenter.longitude)
            vm.mapZoom = map.zoomLevelDouble
            map.onDetach()
        }
    }
    LaunchedEffect(vm.myLoc != null) {
        vm.myLoc?.let {
            if (!vm.centeredOnce) { vm.centeredOnce = true; map.controller.setZoom(16.0); map.controller.animateTo(it) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { map }, modifier = Modifier.fillMaxSize(), update = { m ->
            m.overlays.removeAll { it !is MapEventsOverlay }
            vm.shownTrack?.let { m.overlays.add(line(m, it, 0xFFAD1457.toInt())) }
            vm.route?.let { r -> m.overlays.add(line(m, r.points.map { GeoPoint(it.first, it.second) }, 0xFF1565C0.toInt())) }
            if (vm.track.size > 1) m.overlays.add(line(m, vm.track.toList(), 0xFF2E7D32.toInt()))
            vm.destination?.let { d -> m.overlays.add(Marker(m).apply { position = d; title = "Hedef" }) }
            vm.myLoc?.let { d -> m.overlays.add(Marker(m).apply { position = d; title = "Konumum" }) }
            vm.pois.forEach { p ->
                m.overlays.add(Marker(m).apply {
                    position = GeoPoint(p.lat, p.lon); title = p.category
                    setOnMarkerClickListener { _, _ -> selPoi = p; true }
                })
            }
            m.invalidate()
        })

        vm.status?.let { s ->
            Surface(Modifier.align(Alignment.TopCenter).padding(12.dp), shape = RoundedCornerShape(12.dp), tonalElevation = 6.dp, shadowElevation = 4.dp) {
                Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (vm.busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(s, Modifier.weight(1f, fill = false))
                    IconButton({ vm.status = null }) { Icon(Icons.Default.Close, "Kapat") }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.route?.let { r ->
                Card {
                    Column(Modifier.padding(12.dp)) {
                        Text("%.2f km • %.0f kcal • ↑%.0f m ↓%.0f m".format(r.distance / 1000, r.kcal, r.ascent, r.descent),
                            style = MaterialTheme.typography.titleMedium)
                        val dev = if (vm.loopMode) "  •  hedefe sapma %+.0f%%".format((r.kcal - vm.targetKcal) / vm.targetKcal * 100) else ""
                        Text("Ortalama yaşanabilirlik: %.0f/100$dev".format(r.avgY * 100))
                        Row {
                            TextButton({ vm.planToPending() }) { Text("Kaydet / yorumla") }
                            TextButton({ vm.route = null }) { Text("Kapat") }
                        }
                    }
                }
            }
            if (vm.tracking) {
                Card {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Kayıt sürüyor: ${vm.track.size} nokta", Modifier.weight(1f))
                        Button({ vm.stopTracking() }) { Text("Bitir") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({ showSettings = true }) { Icon(Icons.Default.Tune, null); Spacer(Modifier.width(6.dp)); Text("Rota") }
                if (!vm.tracking) OutlinedButton({ vm.startTracking() }, colors = ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.surface)) { Text("Kaydı başlat") }
                SmallFloatingActionButton({ vm.refreshLocation(); vm.myLoc?.let { map.controller.animateTo(it) } }) { Icon(Icons.Default.MyLocation, "Konumum") }
                SmallFloatingActionButton({
                    val here = vm.myLoc
                    if (here != null) vm.startFeedback(here) else vm.status = "Konum alınamadı. Haritada bir yola uzun basıp puanlayabilirsiniz."
                }) { Icon(Icons.Default.ThumbUp, "Burayı puanla") }
            }
        }
    }

    if (showSettings) ModalBottomSheet(onDismissRequest = { showSettings = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(vm.loopMode, { vm.loopMode = true }, { Text("Kalori hedefli döngü") })
                FilterChip(!vm.loopMode, { vm.loopMode = false }, { Text("Hedefe git") })
            }
            if (vm.loopMode) LabeledSlider("Hedef kalori: ${vm.targetKcal.roundToInt()} kcal", vm.targetKcal, 50f..800f, 14) { vm.targetKcal = it }
            else Text(if (vm.destination == null) "Hedef seçmek için haritaya uzun basın" else "Hedef seçildi ✓ (haritada işaretli)",
                Modifier.padding(vertical = 8.dp))
            LabeledSlider("Kilo: ${vm.weightKg.roundToInt()} kg", vm.weightKg, 40f..130f, 0) { vm.weightKg = it.roundToInt().toFloat() }
            LabeledSlider("Yürüyüş hızı: %.1f km/sa".format(vm.speed), vm.speed, 3f..7f, 0) { vm.speed = it }
            LabeledSlider("Konfor hassasiyeti (α): %.1f".format(vm.alpha), vm.alpha, 0f..5f, 0) { vm.alpha = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(vm.avoidSteps, { vm.avoidSteps = it }); Spacer(Modifier.width(8.dp)); Text("Merdivenleri kullanma")
            }
            Text("Kriter önemi (0 = önemsiz, 10 = çok önemli)", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
            Criteria.all.forEach { c ->
                LabeledSlider("${c.label}: ${vm.weights[c.key] ?: 0}", (vm.weights[c.key] ?: 0).toFloat(), 0f..10f, 9) { vm.weights[c.key] = it.roundToInt() }
            }
            Button({
                vm.mapCenter = GeoPoint(map.mapCenter.latitude, map.mapCenter.longitude); vm.mapZoom = map.zoomLevelDouble
                showSettings = false; vm.computeRoute()
            }, Modifier.fillMaxWidth().padding(vertical = 12.dp)) { Text("Rotayı hesapla") }
        }
    }

    pressed?.let { p ->
        AlertDialog(onDismissRequest = { pressed = null }, title = { Text("Bu noktada ne yapmak istersiniz?") },
            text = {
                Column {
                    TextButton({ vm.destination = p; vm.loopMode = false; pressed = null }) { Text("Buraya git") }
                    TextButton({ vm.startFeedback(p); pressed = null }) { Text("Bu yolu puanla / geri bildirim ver") }
                    TextButton({ addPoiAt = p; pressed = null }) { Text("Nokta etiketle (çeşme, bank, uyarı…)") }
                }
            },
            confirmButton = { TextButton({ pressed = null }) { Text("İptal") } })
    }

    addPoiAt?.let { p ->
        var cat by remember { mutableStateOf(POI_CATEGORIES[0]) }
        var note by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { addPoiAt = null }, title = { Text("Nokta etiketle") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    POI_CATEGORIES.forEach { c ->
                        Row(Modifier.fillMaxWidth().clickable { cat = c }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(cat == c, null); Spacer(Modifier.width(8.dp)); Text(c)
                        }
                    }
                    OutlinedTextField(note, { note = it }, label = { Text("Not (isteğe bağlı)") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton({ vm.addPoi(p, cat, note); addPoiAt = null }) { Text("Ekle") } },
            dismissButton = { TextButton({ addPoiAt = null }) { Text("İptal") } })
    }

    selPoi?.let { p ->
        AlertDialog(onDismissRequest = { selPoi = null }, title = { Text(p.category) },
            text = { Text((if (p.note.isNotBlank()) p.note + "\n\n" else "") + "${p.votes} kullanıcı onayladı") },
            confirmButton = { TextButton({ vm.votePoi(p); selPoi = null }) { Text(if (p.iVoted) "Onayımı geri al" else "Onayla (👍)") } },
            dismissButton = { TextButton({ selPoi = null }) { Text("Kapat") } })
    }
}

@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Column { Text(label, Modifier.padding(top = 6.dp)); Slider(value, onChange, valueRange = range, steps = steps) }
}

@Composable
fun RateDialog(vm: AppVm, p: Pending) {
    val ratings = remember { mutableStateMapOf<String, Int>() }
    var comment by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = {}, title = { Text("Yürüyüşü değerlendir") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("%.2f km • %.0f kcal • %d yol parçası".format(p.distanceM / 1000, p.kcal, p.wayIds.size))
                Text("Geçtiğiniz yolları puanlayın (1–5). Boş bıraktığınız kriter kaydedilmez. Puanlarınız diğer kullanıcıların rota hesabında kullanılır.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                Criteria.rated.forEach { c ->
                    val v = ratings[c.key] ?: 0
                    LabeledSlider("${c.label}: ${if (v == 0) "—" else "$v/5"}", v.toFloat(), 0f..5f, 4) { ratings[c.key] = it.roundToInt() }
                }
                OutlinedTextField(comment, { comment = it }, label = { Text("Yorumunuz") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton({ vm.savePending(ratings.toMap(), comment) }) { Text("Kaydet") } },
        dismissButton = { TextButton({ vm.cancelPending() }) { Text("Vazgeç") } })
}

@Composable
fun HistoryScreen(vm: AppVm) {
    val fmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("tr")) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (vm.walks.isEmpty()) item { Text("Henüz kayıtlı yürüyüş yok.") }
        items(vm.walks) { w ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(fmt.format(Date(w.startedAt)), style = MaterialTheme.typography.titleMedium)
                    Text("%.2f km • %.0f kcal%s • %s".format(w.distanceM / 1000, w.kcal,
                        if (w.durationS > 0) " • ${w.durationS / 60} dk" else "", w.mode))
                    if (w.ratings.isNotEmpty())
                        Text(w.ratings.entries.joinToString(" · ") { "${Criteria.label(it.key)} ${it.value}/5" }, style = MaterialTheme.typography.bodySmall)
                    if (w.comment.isNotBlank()) Text("“${w.comment}”", Modifier.padding(top = 4.dp))
                    TextButton({ vm.route = null; vm.shownTrack = Repo.decodeTrack(w.track); vm.tab = 0 }) { Text("Haritada göster") }
                }
            }
        }
        if (vm.feedback.isNotEmpty()) {
            item { Text("Nokta geri bildirimlerim", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
            items(vm.feedback) { f ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${fmt.format(Date(f.ts))} • ${f.wayName}", style = MaterialTheme.typography.titleSmall)
                        if (f.ratings.isNotEmpty())
                            Text(f.ratings.entries.joinToString(" · ") { "${Criteria.label(it.key)} ${it.value}/5" }, style = MaterialTheme.typography.bodySmall)
                        if (f.comment.isNotBlank()) Text("“${f.comment}”")
                    }
                }
            }
        }
    }
}

@Composable
fun FeedbackDialog(vm: AppVm, t: FeedbackTarget) {
    val ratings = remember { mutableStateMapOf<String, Int>() }
    var comment by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { vm.feedbackAt = null }, title = { Text("Bu noktayı puanla") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Yol: ${t.wayName}", style = MaterialTheme.typography.titleSmall)
                Text("Puanınız bu noktanın çevresindeki (~75 m) yol parçalarına yansır ve sonraki rota hesaplarında kullanılır. Boş bıraktığınız kriter kaydedilmez.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                Criteria.rated.forEach { c ->
                    val v = ratings[c.key] ?: 0
                    LabeledSlider("${c.label}: ${if (v == 0) "—" else "$v/5"}", v.toFloat(), 0f..5f, 4) { ratings[c.key] = it.roundToInt() }
                }
                OutlinedTextField(comment, { comment = it }, label = { Text("Yorum (isteğe bağlı)") }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton({ vm.submitFeedback(ratings.toMap(), comment) }) { Text("Kaydet") } },
        dismissButton = { TextButton({ vm.feedbackAt = null }) { Text("Vazgeç") } })
}

@Composable
fun ProfileScreen(vm: AppVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        val guest = vm.user?.isAnonymous == true
        Text(if (guest) "Misafir kullanıcı" else (vm.user?.displayName ?: "Kullanıcı"), style = MaterialTheme.typography.titleLarge)
        Text(if (guest) "Verileriniz bu kuruluma bağlıdır; uygulamayı silerseniz geçmişe erişemezsiniz." else (vm.user?.email ?: ""))
        Spacer(Modifier.height(16.dp))
        Text("Kilo: ${vm.weightKg.roundToInt()} kg (kalori hesabında kullanılır)")
        Slider(vm.weightKg, { vm.weightKg = it.roundToInt().toFloat() }, valueRange = 40f..130f, onValueChangeFinished = { vm.saveWeight() })
        Spacer(Modifier.height(16.dp))
        OutlinedButton({ scope.launch { GoogleAuth.signOut(ctx); vm.signOut() } }) { Text("Çıkış yap") }
    }
}
