package com.yuruyus.rota

import kotlin.math.*

object Geo {
    fun dist(a1: Double, o1: Double, a2: Double, o2: Double): Double {
        val r = 6371000.0
        val p1 = Math.toRadians(a1); val p2 = Math.toRadians(a2)
        val dp = p2 - p1; val dl = Math.toRadians(o2 - o1)
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }

    /** P noktasının AB doğru parçasına uzaklığı (metre, yerel düzlem yaklaşımı) */
    fun distToSeg(pla: Double, plo: Double, ala: Double, alo: Double, bla: Double, blo: Double): Double {
        val k = cos(Math.toRadians(pla)) * 111320.0
        val px = (plo - alo) * k; val py = (pla - ala) * 110540.0
        val bx = (blo - alo) * k; val by = (bla - ala) * 110540.0
        val l2 = bx * bx + by * by
        val t = if (l2 == 0.0) 0.0 else ((px * bx + py * by) / l2).coerceIn(0.0, 1.0)
        return hypot(px - t * bx, py - t * by)
    }
}
