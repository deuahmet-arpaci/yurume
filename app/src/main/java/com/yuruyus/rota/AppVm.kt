package com.yuruyus.rota

import android.annotation.SuppressLint
import android.app.Application
import android.os.Looper
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.util.GeoPoint

class AppVm(app: Application) : AndroidViewModel(app) {
    var user by mutableStateOf<FirebaseUser?>(FirebaseAuth.getInstance().currentUser)
    var tab by mutableIntStateOf(0)
    var status by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    // rota tercihleri
    var loopMode by mutableStateOf(true)
    var targetKcal by mutableFloatStateOf(300f)
    var weightKg by mutableFloatStateOf(70f)
    var speed by mutableFloatStateOf(5f)
    var alpha by mutableFloatStateOf(2f)
    var avoidSteps by mutableStateOf(false)
    val weights = mutableStateMapOf<String, Int>().apply { Criteria.all.forEach { put(it.key, it.defaultWeight) } }

    // harita durumu
    var mapCenter = GeoPoint(39.0, 35.0)
    var mapZoom = 6.0
    var centeredOnce = false
    var myLoc by mutableStateOf<GeoPoint?>(null)
    var destination by mutableStateOf<GeoPoint?>(null)
    var route by mutableStateOf<RouteResult?>(null)
    var shownTrack by mutableStateOf<List<GeoPoint>?>(null)
    var pois by mutableStateOf<List<Poi>>(emptyList())
    var walks by mutableStateOf<List<Walk>>(emptyList())
    var feedback by mutableStateOf<List<Feedback>>(emptyList())
    var feedbackAt by mutableStateOf<FeedbackTarget?>(null)

    // yürüyüş kaydı
    var tracking by mutableStateOf(false)
    val track = mutableStateListOf<GeoPoint>()
    private var trackStart = 0L
    var pending by mutableStateOf<Pending?>(null)

    private var graph: Graph? = null
    private var lightGraph: Graph? = null
    private val fused = LocationServices.getFusedLocationProviderClient(app)
    private val cb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            for (l in r.locations) {
                if (l.accuracy > 40) continue
                val p = GeoPoint(l.latitude, l.longitude)
                myLoc = p
                if (tracking) track.add(p)
            }
        }
    }

    init { if (user != null) loadAll() }

    fun onSignedIn(u: FirebaseUser) { user = u; loadAll() }

    fun signOut() {
        stopUpdates(); user = null; walks = emptyList(); route = null; shownTrack = null; pending = null
    }

    private fun loadAll() {
        val uid = user?.uid ?: return
        viewModelScope.launch {
            try {
                Repo.loadWeight(uid)?.let { weightKg = it }
                walks = Repo.loadWalks(uid)
                pois = Repo.loadPois(uid)
                feedback = Repo.loadFeedback(uid)
            } catch (e: Exception) { status = "Veri yüklenemedi: ${e.message}" }
        }
    }

    fun saveWeight() {
        val uid = user?.uid ?: return
        viewModelScope.launch { runCatching { Repo.saveWeight(uid, weightKg) } }
    }

    // ---- konum -------------------------------------------------------------
    @SuppressLint("MissingPermission")
    fun refreshLocation() {
        fused.lastLocation.addOnSuccessListener { l -> if (l != null) myLoc = GeoPoint(l.latitude, l.longitude) }
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3000).setMinUpdateDistanceMeters(5f).build()
        fused.removeLocationUpdates(cb)
        fused.requestLocationUpdates(req, cb, Looper.getMainLooper())
    }

    private fun stopUpdates() { fused.removeLocationUpdates(cb) }

    // ---- rota hesabı -------------------------------------------------------
    fun computeRoute() {
        val start = myLoc ?: (if (mapZoom >= 13) mapCenter else null)
        if (start == null) {
            status = "Konum alınamadı. Konum iznini verin / GPS'i açın ya da haritayı yakınlaştırıp başlangıç noktasını ortalayın."
            return
        }
        if (!loopMode && destination == null) { status = "Önce haritada uzun basıp bir hedef seçin."; return }
        viewModelScope.launch {
            busy = true; route = null; shownTrack = null
            try {
                val (cLat, cLon, rad) = if (loopMode) {
                    val km = (targetKcal / 2.0) / (0.7 * weightKg)
                    Triple(start.latitude, start.longitude, (km * 1000 * 0.85 + 300).coerceIn(900.0, 3500.0))
                } else {
                    val d = destination!!
                    val dd = Geo.dist(start.latitude, start.longitude, d.latitude, d.longitude)
                    Triple((start.latitude + d.latitude) / 2, (start.longitude + d.longitude) / 2,
                        (dd / 2 * 1.4 + 500).coerceIn(800.0, 4000.0))
                }
                var g = graph
                if (g == null || Geo.dist(g.centerLat, g.centerLon, cLat, cLon) + rad > g.radius) {
                    g = Net.buildGraph(cLat, cLon, rad) { status = it }
                    graph = g
                }
                if (g.n < 2) { status = "Bu bölgede yürüyüş yolu verisi bulunamadı."; return@launch }
                status = "Topluluk puanları okunuyor…"
                var note: String? = null
                val agg: Agg = try { Repo.loadAggregates() } catch (e: Exception) {
                    note = "Topluluk puanları okunamadı (${e.message}); yalnızca OSM verisi kullanıldı."; emptyMap()
                }
                val spots: List<Spot> = try { Repo.loadSpots() } catch (e: Exception) { emptyList() }
                status = "Rota hesaplanıyor…"
                val prefs = Prefs(weights.toMap(), alpha.toDouble(), avoidSteps, weightKg.toDouble(), speed.toDouble())
                val dest = destination
                val res = withContext(Dispatchers.Default) {
                    Router.prepare(g, prefs, agg, spots)
                    val s = g.nearestNode(start.latitude, start.longitude)
                    if (loopMode) Router.loop(g, s, targetKcal.toDouble(), pois.map { it.lat to it.lon })
                    else Router.p2p(g, s, g.nearestNode(dest!!.latitude, dest.longitude))
                }
                if (res == null) status = "Rota bulunamadı (başlangıç yol ağına bağlı olmayabilir)."
                else {
                    route = res
                    status = listOfNotNull(note, if (g.hasElev) null else "Uyarı: rakım verisi alınamadı, eğimler 0 kabul edildi.")
                        .joinToString(" ").ifBlank { null }
                }
            } catch (e: Exception) {
                status = "Hata: ${e.message}"
            } finally { busy = false }
        }
    }

    fun planToPending() {
        val r = route ?: return
        pending = Pending("planlı rota", r.points.map { GeoPoint(it.first, it.second) },
            System.currentTimeMillis(), 0, r.distance, r.kcal, r.wayIds)
    }

    // ---- GPS ile yürüyüş kaydı ---------------------------------------------
    fun startTracking() {
        track.clear(); trackStart = System.currentTimeMillis(); tracking = true; refreshLocation()
        myLoc?.let { track.add(it) }
        status = "Yürüyüş kaydediliyor… (ekranı açık tutun)"
    }

    fun stopTracking() {
        tracking = false; status = null
        val pts = track.toList()
        if (pts.size < 2) { status = "İz çok kısa, kaydedilmedi."; track.clear(); return }
        val started = trackStart
        viewModelScope.launch {
            val p = withContext(Dispatchers.Default) {
                var dist = 0.0
                for (i in 1 until pts.size) dist += Geo.dist(pts[i - 1].latitude, pts[i - 1].longitude, pts[i].latitude, pts[i].longitude)
                val g = graph
                var kc = 0.0; var last = pts[0]
                for (q in pts.drop(1)) {
                    val d = Geo.dist(last.latitude, last.longitude, q.latitude, q.longitude)
                    if (d < 20) continue
                    val grade = if (g != null && g.hasElev)
                        ((g.ele[g.nearestNode(q.latitude, q.longitude)] - g.ele[g.nearestNode(last.latitude, last.longitude)]) / d).coerceIn(-0.3, 0.3)
                    else 0.0
                    kc += CalorieModel.kcal(d, grade, weightKg.toDouble(), speed.toDouble()); last = q
                }
                val sample = pts.filterIndexed { i, _ -> i % maxOf(1, pts.size / 300) == 0 }
                val ways = g?.nearestWays(sample) ?: emptyList()
                Pending("GPS kaydı", pts, started, (System.currentTimeMillis() - started) / 1000, dist, kc, ways)
            }
            pending = p
        }
    }

    fun savePending(ratings: Map<String, Int>, comment: String) {
        val p = pending ?: return; val uid = user?.uid ?: return
        viewModelScope.launch {
            try {
                Repo.saveWalk(uid, p, ratings.filter { it.value > 0 }, comment)
                status = "Kaydedildi ✓ (puanlar diğer kullanıcıların rotalarına yansıyacak)"
                pending = null; track.clear()
                walks = Repo.loadWalks(uid)
            } catch (e: Exception) { status = "Kaydedilemedi: ${e.message}" }
        }
    }

    fun cancelPending() { pending = null; track.clear() }

    // ---- Nokta bazlı geri bildirim ----------------------------------------
    fun startFeedback(p: GeoPoint) {
        viewModelScope.launch {
            busy = true; status = "Yol belirleniyor…"
            try {
                val g = graph?.takeIf { Geo.dist(it.centerLat, it.centerLon, p.latitude, p.longitude) + 60 < it.radius }
                    ?: lightGraph?.takeIf { Geo.dist(it.centerLat, it.centerLon, p.latitude, p.longitude) + 60 < it.radius }
                    ?: Net.buildGraph(p.latitude, p.longitude, 350.0, false) { }.also { lightGraph = it }
                val w = g.nearestWay(p)
                if (w == null) status = "Bu noktanın yakınında yürüyüş yolu bulunamadı."
                else { status = null; feedbackAt = FeedbackTarget(p, w.first, w.second) }
            } catch (e: Exception) { status = "Yol belirlenemedi: ${e.message}" } finally { busy = false }
        }
    }

    fun submitFeedback(ratings: Map<String, Int>, comment: String) {
        val t = feedbackAt ?: return; val uid = user?.uid ?: return
        val r = ratings.filter { it.value > 0 }
        if (r.isEmpty() && comment.isBlank()) { status = "En az bir kriteri puanlayın veya yorum yazın."; return }
        viewModelScope.launch {
            try {
                Repo.saveSpot(uid, t.point.latitude, t.point.longitude, t.wayId, t.wayName, r, comment)
                feedbackAt = null
                status = "Geri bildirim kaydedildi ✓ Çevresindeki yollar yeni rota hesaplarında buna göre değerlendirilecek."
                feedback = Repo.loadFeedback(uid)
            } catch (e: Exception) { status = "Kaydedilemedi: ${e.message}" }
        }
    }

    // ---- POI ---------------------------------------------------------------
    fun addPoi(p: GeoPoint, category: String, note: String) {
        val uid = user?.uid ?: return
        viewModelScope.launch {
            try { Repo.addPoi(uid, p, category, note); pois = Repo.loadPois(uid); status = "Nokta eklendi ✓" }
            catch (e: Exception) { status = "Eklenemedi: ${e.message}" }
        }
    }

    fun votePoi(poi: Poi) {
        val uid = user?.uid ?: return
        viewModelScope.launch {
            try { Repo.togglePoiVote(uid, poi); pois = Repo.loadPois(uid) }
            catch (e: Exception) { status = "Oy verilemedi: ${e.message}" }
        }
    }
}
