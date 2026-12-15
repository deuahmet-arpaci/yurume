package com.yuruyus.rota

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import kotlinx.coroutines.tasks.await
import org.osmdroid.util.GeoPoint
import java.util.Locale
import kotlin.math.ceil

object Repo {
    const val DB_URL = "https://walk-55446-default-rtdb.firebaseio.com"
    private val db get() = FirebaseDatabase.getInstance(DB_URL).reference
    private fun DataSnapshot.num(k: String) = (child(k).value as? Number)?.toDouble() ?: 0.0
    private fun DataSnapshot.str(k: String) = child(k).value as? String ?: ""

    // ---- Topluluk puanları -------------------------------------------------
    suspend fun loadAggregates(): Agg {
        val snap = db.child("segments").get().await()
        val out = HashMap<Long, Map<String, Pair<Double, Int>>>()
        for (way in snap.children) {
            val id = way.key?.toLongOrNull() ?: continue
            val sums = HashMap<String, Double>(); val cnt = HashMap<String, Int>()
            for (vote in way.child("votes").children) for (c in vote.children) {
                val k = c.key ?: continue
                if (k == "ts") continue
                val v = (c.value as? Number)?.toDouble() ?: continue
                sums[k] = (sums[k] ?: 0.0) + (v - 1) / 4.0          // 1..5 -> 0..1
                cnt[k] = (cnt[k] ?: 0) + 1
            }
            out[id] = sums.mapValues { it.value to (cnt[it.key] ?: 1) }
        }
        return out
    }

    // ---- Yürüyüş geçmişi ---------------------------------------------------
    fun encodeTrack(pts: List<GeoPoint>): String {
        val step = ceil(pts.size / 1500.0).toInt().coerceAtLeast(1)
        return pts.filterIndexed { i, _ -> i % step == 0 }
            .joinToString(";") { "%.5f,%.5f".format(Locale.US, it.latitude, it.longitude) }
    }

    fun decodeTrack(s: String): List<GeoPoint> =
        if (s.isBlank()) emptyList() else s.split(";").mapNotNull {
            val p = it.split(","); if (p.size == 2) GeoPoint(p[0].toDouble(), p[1].toDouble()) else null
        }

    suspend fun saveWalk(uid: String, p: Pending, ratings: Map<String, Int>, comment: String) {
        val id = db.child("users").child(uid).child("walks").push().key!!
        val up = HashMap<String, Any>()
        up["users/$uid/walks/$id"] = mapOf(
            "startedAt" to p.startedAt, "durationS" to p.durationS, "distanceM" to p.distanceM,
            "kcal" to p.kcal, "mode" to p.mode, "track" to encodeTrack(p.pts),
            "comment" to comment, "ratings" to ratings, "wayCount" to p.wayIds.size
        )
        if (ratings.isNotEmpty()) for (w in p.wayIds.take(500)) {
            for ((k, v) in ratings) up["segments/$w/votes/$uid/$k"] = v   // sadece puanlanan kriterler güncellenir
            up["segments/$w/votes/$uid/ts"] = ServerValue.TIMESTAMP
        }
        db.updateChildren(up).await()
    }

    suspend fun loadWalks(uid: String): List<Walk> {
        val snap = db.child("users").child(uid).child("walks").get().await()
        return snap.children.map { s ->
            Walk(
                s.key ?: "", s.num("startedAt").toLong(), s.num("durationS").toLong(), s.num("distanceM"),
                s.num("kcal"), s.str("mode"), s.str("track"), s.str("comment"),
                s.child("ratings").children.associate { (it.key ?: "") to ((it.value as? Number)?.toInt() ?: 0) }
            )
        }.sortedByDescending { it.startedAt }
    }

    // ---- Nokta bazlı geri bildirim ---------------------------------------------
    /** Aynı kullanıcı aynı ~10 m hücreye tekrar oy verirse eski oy güncellenir. */
    suspend fun saveSpot(uid: String, lat: Double, lon: Double, wayId: Long, wayName: String,
                         ratings: Map<String, Int>, comment: String) {
        val cell = "${uid}_${Math.round(lat * 1e4)}_${Math.round(lon * 1e4)}"
        val spot = mapOf(
            "lat" to lat, "lon" to lon, "wayId" to wayId, "wayName" to wayName, "uid" to uid,
            "ratings" to ratings, "comment" to comment, "ts" to ServerValue.TIMESTAMP
        )
        val up = HashMap<String, Any>()
        up["spots/$cell"] = spot
        up["users/$uid/feedback/$cell"] = spot
        db.updateChildren(up).await()
    }

    suspend fun loadSpots(): List<Spot> =
        db.child("spots").get().await().children.mapNotNull { s ->
            val la = (s.child("lat").value as? Number)?.toDouble() ?: return@mapNotNull null
            val lo = (s.child("lon").value as? Number)?.toDouble() ?: return@mapNotNull null
            Spot(la, lo, s.child("ratings").children.associate { (it.key ?: "") to ((it.value as? Number)?.toInt() ?: 0) })
        }

    suspend fun loadFeedback(uid: String): List<Feedback> =
        db.child("users").child(uid).child("feedback").get().await().children.map { s ->
            Feedback(s.num("ts").toLong(), s.str("wayName"), s.str("comment"),
                s.child("ratings").children.associate { (it.key ?: "") to ((it.value as? Number)?.toInt() ?: 0) })
        }.sortedByDescending { it.ts }

    // ---- Profil ------------------------------------------------------------
    suspend fun loadWeight(uid: String): Float? =
        (db.child("users").child(uid).child("profile").child("weightKg").get().await().value as? Number)?.toFloat()

    suspend fun saveWeight(uid: String, kg: Float) {
        db.child("users").child(uid).child("profile").child("weightKg").setValue(kg.toDouble()).await()
    }

    // ---- Rekreasyon / uyarı noktaları ---------------------------------------
    suspend fun loadPois(uid: String): List<Poi> =
        db.child("pois").get().await().children.map { s ->
            Poi(s.key ?: "", s.num("lat"), s.num("lon"), s.str("category"), s.str("note"),
                s.child("votes").childrenCount.toInt(), s.child("votes").hasChild(uid))
        }

    suspend fun addPoi(uid: String, p: GeoPoint, category: String, note: String) {
        val ref = db.child("pois").push()
        ref.setValue(mapOf(
            "lat" to p.latitude, "lon" to p.longitude, "category" to category, "note" to note,
            "createdBy" to uid, "createdAt" to ServerValue.TIMESTAMP, "votes" to mapOf(uid to true)
        )).await()
    }

    suspend fun togglePoiVote(uid: String, poi: Poi) {
        val ref = db.child("pois").child(poi.id).child("votes").child(uid)
        if (poi.iVoted) ref.removeValue().await() else ref.setValue(true).await()
    }
}

