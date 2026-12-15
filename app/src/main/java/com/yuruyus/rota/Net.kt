package com.yuruyus.rota

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

object Net {
    private const val UA = "YuruyusRota/0.1 (TUBITAK 2204A prototype)"
    private val OVERPASS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 90000
        c.setRequestProperty("User-Agent", UA)
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun post(url: String, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 120000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("User-Agent", UA)
        c.outputStream.use { it.write(("data=" + URLEncoder.encode(body, "UTF-8")).toByteArray()) }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** OSM yaya ağını indirir, rakım ekler, eğimleri hesaplar. */
    suspend fun buildGraph(lat: Double, lon: Double, radius: Double, elevation: Boolean = true, status: (String) -> Unit): Graph =
        withContext(Dispatchers.IO) {
            status("Yol ağı indiriliyor (OpenStreetMap)… ilk hesaplama 30-60 sn sürebilir")
            val q = "[out:json][timeout:90];way[\"highway\"]" +
                "[\"highway\"!~\"^(motorway|motorway_link|trunk|trunk_link|proximity|construction|raceway|bus_guideway|escape|corridor|elevator|platform|proposed)\$\"]" +
                "[\"foot\"!=\"no\"][\"access\"!~\"^(private|no)\$\"]" +
                "(around:${radius.toInt()},${"%.6f".format(Locale.US, lat)},${"%.6f".format(Locale.US, lon)});out geom;"
            var txt: String? = null
            var lastErr: Exception? = null
            for (u in OVERPASS) {
                try { txt = post(u, q); break } catch (e: Exception) { lastErr = e }
            }
            if (txt == null) throw lastErr ?: Exception("Overpass erişilemedi")

            status("Graf kuruluyor…")
            val els = JSONObject(txt).getJSONArray("elements")
            val idx = HashMap<Long, Int>()
            val la = ArrayList<Double>(); val lo = ArrayList<Double>()
            val seqs = ArrayList<IntArray>(); val infos = ArrayList<WayInfo>()
            for (i in 0 until els.length()) {
                val w = els.getJSONObject(i)
                if (w.optString("type") != "way") continue
                val nodes = w.optJSONArray("nodes") ?: continue
                val geom = w.optJSONArray("geometry") ?: continue
                if (nodes.length() != geom.length() || nodes.length() < 2) continue
                if ((0 until geom.length()).any { geom.isNull(it) }) continue
                val tg = w.optJSONObject("tags")
                val tags = HashMap<String, String>()
                tg?.keys()?.forEach { tags[it] = tg.getString(it) }
                val seq = IntArray(nodes.length()) { k ->
                    idx.getOrPut(nodes.getLong(k)) {
                        val g = geom.getJSONObject(k)
                        la.add(g.getDouble("lat")); lo.add(g.getDouble("lon")); la.size - 1
                    }
                }
                seqs.add(seq); infos.add(WayInfo(w.getLong("id"), tags))
            }
            val g = Graph(la.toDoubleArray(), lo.toDoubleArray(), lat, lon, radius)
            for (k in seqs.indices) for (j in 0 until seqs[k].size - 1) g.addEdge(seqs[k][j], seqs[k][j + 1], infos[k])

            if (elevation) {
                fillElevation(g, seqs, status)
                g.computeGrades()
            }
            g
        }

    private suspend fun fillElevation(g: Graph, seqs: List<IntArray>, status: (String) -> Unit) {
        // Anahtar düğümler: uçlar, kavşaklar ve ~40 m aralıklı örnekler (DEM ~90 m çözünürlüklü)
        val cnt = IntArray(g.n)
        for (s in seqs) for (v in s) cnt[v]++
        val isKey = BooleanArray(g.n)
        fun d(a: Int, b: Int) = Geo.dist(g.lat[a], g.lon[a], g.lat[b], g.lon[b])
        for (s in seqs) {
            isKey[s[0]] = true; isKey[s.last()] = true
            var acc = 0.0
            for (j in 1 until s.size) {
                acc += d(s[j - 1], s[j])
                if (cnt[s[j]] > 1 || acc >= 40) { isKey[s[j]] = true; acc = 0.0 }
            }
        }
        val keys = (0 until g.n).filter { isKey[it] }
        status("Rakım verisi alınıyor (${keys.size} nokta)…")
        try {
            val sem = Semaphore(4)
            coroutineScope {
                keys.chunked(100).map { chunk ->
                    async {
                        sem.withPermit {
                            val la = chunk.joinToString(",") { "%.5f".format(Locale.US, g.lat[it]) }
                            val lo = chunk.joinToString(",") { "%.5f".format(Locale.US, g.lon[it]) }
                            val url = "https://api.open-meteo.com/v1/elevation?latitude=$la&longitude=$lo"
                            var arr: org.json.JSONArray? = null
                            for (attempt in 1..3) {
                                try { arr = JSONObject(get(url)).getJSONArray("elevation"); break }
                                catch (e: Exception) { if (attempt == 3) throw e; delay(1000L * attempt) }
                            }
                            chunk.forEachIndexed { i, v -> g.ele[v] = arr!!.getDouble(i) }
                        }
                    }
                }.awaitAll()
            }
            // Anahtar olmayan düğümler: iki anahtar arasında mesafeye göre doğrusal interpolasyon
            for (s in seqs) {
                val cum = DoubleArray(s.size)
                for (j in 1 until s.size) cum[j] = cum[j - 1] + d(s[j - 1], s[j])
                var prev = 0
                for (j in 1 until s.size) if (isKey[s[j]]) {
                    for (m in prev + 1 until j) {
                        val t = (cum[m] - cum[prev]) / (cum[j] - cum[prev]).coerceAtLeast(0.001)
                        g.ele[s[m]] = g.ele[s[prev]] + t * (g.ele[s[j]] - g.ele[s[prev]])
                    }
                    prev = j
                }
            }
            g.hasElev = true
        } catch (e: Exception) {
            status("Rakım alınamadı, eğim 0 varsayıldı: ${e.message}")
            java.util.Arrays.fill(g.ele, 0.0)
            g.hasElev = false
        }
    }
}
