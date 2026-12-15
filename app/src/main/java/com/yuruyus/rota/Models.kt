package com.yuruyus.rota

import org.osmdroid.util.GeoPoint

data class Criterion(val key: String, val label: String, val userRated: Boolean, val defaultWeight: Int)

object Criteria {
    val all = listOf(
        Criterion("slope", "Eğimden kaçınma", false, 8),
        Criterion("safety", "Güvenlik", true, 8),
        Criterion("quiet", "Sessizlik", true, 6),
        Criterion("width", "Yol genişliği", true, 4),
        Criterion("sidewalk", "Kaldırım kalitesi", true, 5),
        Criterion("clean", "Temizlik", true, 4),
        Criterion("crossings", "Yaya geçidi yeterliliği", true, 4),
        Criterion("neighbors", "Komşu / esnaf saygısı", true, 3),
        Criterion("lighting", "Aydınlatma", true, 4),
        Criterion("green", "Yeşil alan / rekreasyon", true, 5),
        Criterion("pet", "Evcil hayvan uygunluğu", true, 0)
    )
    val rated = all.filter { it.userRated }
    fun label(key: String) = all.firstOrNull { it.key == key }?.label ?: key
}

val POI_CATEGORIES = listOf(
    "Su çeşmesi", "Dinlenme alanı / bank", "Köpek parkı", "Park / yeşil alan",
    "Aydınlatma eksik", "Başıboş hayvan uyarısı", "Tehlikeli / karanlık sokak", "Kaldırım sorunu"
)

/** OSM etiketlerinden gelen başlangıç (önsel) puanları: 0..1 */
object Priors {
    fun fromTags(t: Map<String, String>): Map<String, Double> {
        val hw = t["highway"] ?: ""
        val ped = hw in setOf("footway", "pedestrian", "path", "steps", "living_street", "track", "cycleway")
        val lit = when (t["lit"]) { "yes", "24/7", "automatic" -> 0.9; "no" -> 0.25; else -> 0.5 }
        val quiet = when (hw) {
            "pedestrian", "footway", "path", "track", "steps" -> 0.85
            "living_street" -> 0.8
            "residential", "service", "unclassified" -> 0.6
            "tertiary" -> 0.4
            "secondary" -> 0.25
            "primary", "trunk" -> 0.12
            else -> 0.5
        }
        val traffic = when (hw) { "primary", "trunk" -> -0.2; "secondary" -> -0.12; else -> 0.0 }
        val sw = when {
            hw == "footway" && t["footway"] == "sidewalk" -> 0.85
            ped -> 0.8
            t["sidewalk"] in setOf("both", "left", "right", "yes") -> 0.75
            t["sidewalk"] in setOf("no", "none") -> 0.2
            else -> 0.45
        }
        val surface = when (t["surface"]) {
            "asphalt", "paved", "concrete", "paving_stones", "sett", "concrete:plates" -> 0.8
            "unpaved", "dirt", "ground", "mud", "sand" -> 0.35
            else -> 0.55
        }
        val width = t["width"]?.toDoubleOrNull()?.let { (it / 4.0).coerceIn(0.1, 1.0) } ?: when (hw) {
            "pedestrian" -> 0.9; "footway", "path" -> 0.55; "steps" -> 0.35
            "residential" -> 0.6; "primary", "secondary", "tertiary" -> 0.75; else -> 0.5
        }
        return mapOf(
            "safety" to (0.5 + (lit - 0.5) * 0.6 + traffic + (if (ped) 0.1 else 0.0)).coerceIn(0.05, 0.95),
            "quiet" to quiet,
            "width" to width,
            "sidewalk" to (0.7 * sw + 0.3 * surface),
            "clean" to 0.5,
            "crossings" to (if (hw == "primary" || hw == "secondary") 0.4 else 0.55),
            "neighbors" to 0.5,
            "lighting" to lit,
            "green" to when (hw) { "path", "track" -> 0.8; "footway", "pedestrian" -> 0.55; else -> 0.35 },
            "pet" to when (hw) { "steps" -> 0.2; "primary", "trunk" -> 0.3; "secondary" -> 0.45; else -> if (ped) 0.85 else 0.6 }
        )
    }
}

class WayInfo(val id: Long, val tags: Map<String, String>) {
    val isSteps get() = tags["highway"] == "steps"
    val prior: Map<String, Double> by lazy { Priors.fromTags(tags) }
}

data class Walk(
    val id: String, val startedAt: Long, val durationS: Long, val distanceM: Double, val kcal: Double,
    val mode: String, val track: String, val comment: String, val ratings: Map<String, Int>
)

data class Poi(
    val id: String, val lat: Double, val lon: Double, val category: String, val note: String,
    val votes: Int, val iVoted: Boolean
)

class Pending(
    val mode: String, val pts: List<GeoPoint>, val startedAt: Long, val durationS: Long,
    val distanceM: Double, val kcal: Double, val wayIds: List<Long>
)

/** Haritada bir noktaya bırakılan geri bildirim; çevresindeki yol parçalarının puanına yansır. */
class Spot(val lat: Double, val lon: Double, val ratings: Map<String, Int>)

data class Feedback(val ts: Long, val wayName: String, val comment: String, val ratings: Map<String, Int>)

class FeedbackTarget(val point: GeoPoint, val wayId: Long, val wayName: String)
