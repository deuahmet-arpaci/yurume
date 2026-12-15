package com.yuruyus.rota

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class Prefs(
    val weights: Map<String, Int>, val alpha: Double, val avoidSteps: Boolean,
    val kg: Double, val speedKmh: Double
)

/** wayId -> kriter -> (normalize puan toplamı, oy sayısı) */
typealias Agg = Map<Long, Map<String, Pair<Double, Int>>>

class RouteResult(val g: Graph, startNode: Int, val edges: List<Edge>) {
    val distance = edges.sumOf { it.len }
    val kcal = edges.sumOf { it.kcal }
    val ascent = edges.sumOf { max(0.0, it.grade) * it.len }
    val descent = edges.sumOf { max(0.0, -it.grade) * it.len }
    val avgY = if (distance > 0) edges.sumOf { it.y * it.len } / distance else 0.0
    val wayIds: List<Long> = edges.map { it.way.id }.distinct()
    val points: List<Pair<Double, Double>> =
        (listOf(startNode) + edges.map { it.to }).map { g.lat[it] to g.lon[it] }
}

object Router {
    private const val C = 3.0       // Bayesyen güven ağırlığı (önsel puanın "sanal oy" sayısı)
    private const val PEN = 4.0     // döngü dönüşünde kullanılmış kenar cezası çarpanı

    fun slopeScore(g: Double) =
        if (g >= 0) 1 - min(g / 0.10, 1.0) else 1 - 0.5 * min(-g / 0.15, 1.0)

    /** Her kenar için Y_e, maliyet C_e ve kcal değerlerini hesaplar. */
    private const val SPOT_R = 75.0   // nokta geri bildiriminin etki yarıçapı (m)
    private const val SPOT_W = 2.0    // yerinde verilen nokta oyunun ağırlığı

    fun prepare(g: Graph, p: Prefs, agg: Agg, spots: List<Spot> = emptyList()) {
        val tw = p.weights.values.sum().toDouble()
        fun ck(ci: Long, cj: Long) = ci * 1_000_000L + cj
        val grid = HashMap<Long, MutableList<Spot>>()
        for (sp in spots) {
            grid.getOrPut(ck(Math.floor(sp.lat / 0.001).toLong(), Math.floor(sp.lon / 0.001).toLong())) { ArrayList() }.add(sp)
        }
        val sumS = HashMap<String, Double>(); val nS = HashMap<String, Double>()
        for (e in g.edges) {
            sumS.clear(); nS.clear()
            if (grid.isNotEmpty()) {
                val mla = (g.lat[e.from] + g.lat[e.to]) / 2; val mlo = (g.lon[e.from] + g.lon[e.to]) / 2
                val ci = Math.floor(mla / 0.001).toLong(); val cj = Math.floor(mlo / 0.001).toLong()
                for (di in -1L..1L) for (dj in -1L..1L) {
                    val lst = grid[ck(ci + di, cj + dj)] ?: continue
                    for (sp in lst) {
                        val d = Geo.dist(mla, mlo, sp.lat, sp.lon)
                        if (d >= SPOT_R) continue
                        val w = SPOT_W * (1 - d / SPOT_R)
                        for ((k, v) in sp.ratings) {
                            sumS[k] = (sumS[k] ?: 0.0) + w * (v - 1) / 4.0
                            nS[k] = (nS[k] ?: 0.0) + w
                        }
                    }
                }
            }
            var s = 0.0
            for ((k, w) in p.weights) {
                if (w <= 0) continue
                val sc = if (k == "slope") slopeScore(e.grade) else {
                    val prior = e.way.prior[k] ?: 0.5
                    val a = agg[e.way.id]?.get(k)
                    // Bayesyen ağırlıklı ortalama: önsel + yol bazlı oylar + yakındaki nokta oyları
                    (C * prior + (a?.first ?: 0.0) + (sumS[k] ?: 0.0)) / (C + (a?.second ?: 0) + (nS[k] ?: 0.0))
                }
                s += w * sc
            }
            e.y = if (tw > 0) s / tw else 1.0
            e.cost = if (p.avoidSteps && e.way.isSteps) Double.POSITIVE_INFINITY
            else e.len * (1 + p.alpha * (1 - e.y))                                      // C_e = L (1 + α (1 − Y))
            e.kcal = CalorieModel.kcal(e.len, e.grade, p.kg, p.speedKmh)
        }
    }

    private class QN(val n: Int, val f: Double)

    private fun key(a: Int, b: Int, n: Int) = min(a, b).toLong() * n + max(a, b)
    private fun h(g: Graph, a: Int, b: Int) = Geo.dist(g.lat[a], g.lon[a], g.lat[b], g.lon[b])

    private fun unwind(prev: Array<Edge?>, s: Int, t: Int): List<Edge> {
        val out = ArrayList<Edge>(); var cur = t
        while (cur != s) { val e = prev[cur] ?: return emptyList(); out.add(e); cur = e.from }
        out.reverse(); return out
    }

    fun astar(g: Graph, s: Int, t: Int, pen: Set<Long>? = null): List<Edge>? {
        val d = DoubleArray(g.n) { Double.POSITIVE_INFINITY }
        val prev = arrayOfNulls<Edge>(g.n)
        val pq = PriorityQueue<QN>(compareBy { it.f })
        d[s] = 0.0; pq.add(QN(s, h(g, s, t)))
        while (pq.isNotEmpty()) {
            val q = pq.poll(); val u = q.n
            if (u == t) break
            if (q.f > d[u] + h(g, u, t) + 1e-9) continue
            for (e in g.adj[u]) {
                if (e.cost.isInfinite()) continue
                var c = e.cost
                if (pen != null && pen.contains(key(e.from, e.to, g.n))) c *= PEN
                val nd = d[u] + c
                if (nd < d[e.to]) { d[e.to] = nd; prev[e.to] = e; pq.add(QN(e.to, nd + h(g, e.to, t))) }
            }
        }
        if (s != t && prev[t] == null) return null
        return unwind(prev, s, t)
    }

    private class Dj(val kcal: DoubleArray, val len: DoubleArray, val ylen: DoubleArray, val prev: Array<Edge?>)

    private fun dijkstra(g: Graph, s: Int, maxKcal: Double): Dj {
        val cost = DoubleArray(g.n) { Double.POSITIVE_INFINITY }
        val dj = Dj(DoubleArray(g.n), DoubleArray(g.n), DoubleArray(g.n), arrayOfNulls(g.n))
        val pq = PriorityQueue<QN>(compareBy { it.f })
        cost[s] = 0.0; pq.add(QN(s, 0.0))
        while (pq.isNotEmpty()) {
            val q = pq.poll(); val u = q.n
            if (q.f > cost[u]) continue
            for (e in g.adj[u]) {
                if (e.cost.isInfinite() || dj.kcal[u] + e.kcal > maxKcal) continue
                val nc = cost[u] + e.cost
                if (nc < cost[e.to]) {
                    cost[e.to] = nc; dj.prev[e.to] = e
                    dj.kcal[e.to] = dj.kcal[u] + e.kcal
                    dj.len[e.to] = dj.len[u] + e.len
                    dj.ylen[e.to] = dj.ylen[u] + e.y * e.len
                    pq.add(QN(e.to, nc))
                }
            }
        }
        return dj
    }

    fun p2p(g: Graph, s: Int, t: Int): RouteResult? = astar(g, s, t)?.let { RouteResult(g, s, it) }

    /**
     * Kalori hedefli kapalı döngü: hedef kalorinin yarısına ulaşan, yaşanabilirliği yüksek
     * ara noktalar (POI yakınlığı bonuslu) seçilir; dönüşte gidilen kenarlara ceza uygulanır;
     * hedef kaloriden sapması en küçük / yaşanabilirliği en yüksek aday seçilir.
     */
    fun loop(g: Graph, start: Int, target: Double, pois: List<Pair<Double, Double>>): RouteResult? {
        val half = target / 2
        val dj = dijkstra(g, start, half * 1.3)
        val scored = ArrayList<Pair<Int, Double>>()
        for (v in 0 until g.n) {
            if (v == start || dj.prev[v] == null || dj.len[v] <= 0) continue
            val k = dj.kcal[v]; if (k < half * 0.6) continue
            val ay = dj.ylen[v] / dj.len[v]
            val poi = if (pois.any { Geo.dist(g.lat[v], g.lon[v], it.first, it.second) < 120 }) 0.15 else 0.0
            val fit = 1 - abs(k - half) / half
            scored.add(v to (ay + poi + 0.3 * fit))
        }
        scored.sortByDescending { it.second }
        val chosen = ArrayList<Int>()
        for ((v, _) in scored) {
            if (chosen.size >= 8) break
            if (chosen.all { Geo.dist(g.lat[v], g.lon[v], g.lat[it], g.lon[it]) > 250 }) chosen.add(v)
        }
        var best: RouteResult? = null; var bestScore = Double.MAX_VALUE
        for (c in chosen) {
            val out = unwind(dj.prev, start, c); if (out.isEmpty()) continue
            val used = out.map { key(it.from, it.to, g.n) }.toSet()
            val ret = astar(g, c, start, used) ?: continue
            val r = RouteResult(g, start, out + ret)
            val sc = abs(r.kcal - target) / target * 4 + (1 - r.avgY)
            if (sc < bestScore) { bestScore = sc; best = r }
        }
        return best
    }
}
