package com.yuruyus.rota

import org.osmdroid.util.GeoPoint
import kotlin.math.cos

class Edge(val from: Int, val to: Int, val way: WayInfo, val len: Double) {
    var grade = 0.0      // yönlü eğim (from -> to), oran (0.06 = %6)
    var y = 0.5          // yaşanabilirlik 0..1
    var cost = len       // A* maliyeti
    var kcal = 0.0       // bu kenarı yürümenin kalorisi
}

class Graph(
    val lat: DoubleArray, val lon: DoubleArray,
    val centerLat: Double, val centerLon: Double, val radius: Double
) {
    val n = lat.size
    val ele = DoubleArray(n)
    var hasElev = false
    val adj = Array(n) { ArrayList<Edge>() }
    val edges = ArrayList<Edge>()

    fun addEdge(a: Int, b: Int, w: WayInfo) {
        val l = Geo.dist(lat[a], lon[a], lat[b], lon[b])
        if (l < 0.5) return
        val e1 = Edge(a, b, w, l); val e2 = Edge(b, a, w, l)
        adj[a].add(e1); adj[b].add(e2); edges.add(e1); edges.add(e2)
    }

    fun nearestNode(la: Double, lo: Double): Int {
        val k = cos(Math.toRadians(la))
        var best = 0; var bd = Double.MAX_VALUE
        for (i in 0 until n) {
            val dy = lat[i] - la; val dx = (lon[i] - lo) * k
            val d = dy * dy + dx * dx
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    fun computeGrades() {
        for (e in edges) e.grade = ((ele[e.to] - ele[e.from]) / e.len).coerceIn(-0.3, 0.3)
    }

    /** Noktaya en yakın yolun (way) kimliği ve adı; 40 m içinde yol yoksa null. */
    fun nearestWay(p: GeoPoint): Pair<Long, String>? {
        if (n == 0) return null
        val nd = nearestNode(p.latitude, p.longitude)
        val cand = ArrayList<Edge>(adj[nd])
        for (e in adj[nd]) cand.addAll(adj[e.to])
        var best: Edge? = null; var bd = Double.MAX_VALUE
        for (e in cand) {
            val d = Geo.distToSeg(p.latitude, p.longitude, lat[e.from], lon[e.from], lat[e.to], lon[e.to])
            if (d < bd) { bd = d; best = e }
        }
        if (best == null || bd > 40) return null
        val t = best.way.tags
        val name = t["name"] ?: when (t["highway"]) {
            "footway" -> "Yaya yolu"; "path" -> "Patika"; "steps" -> "Merdiven"
            "pedestrian" -> "Yaya caddesi"; "residential" -> "Sokak"; else -> "Yol"
        }
        return best.way.id to name
    }

    /** Verilen GPS noktalarının geçtiği OSM yol (way) kimlikleri */
    fun nearestWays(pts: List<GeoPoint>): List<Long> {
        val out = LinkedHashSet<Long>()
        for (p in pts) {
            val nd = nearestNode(p.latitude, p.longitude)
            for (e in adj[nd]) {
                val d = Geo.distToSeg(p.latitude, p.longitude, lat[e.from], lon[e.from], lat[e.to], lon[e.to])
                if (d < 30) out.add(e.way.id)
            }
        }
        return out.toList()
    }
}
