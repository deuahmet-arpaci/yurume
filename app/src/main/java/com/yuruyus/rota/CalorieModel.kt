package com.yuruyus.rota

/**
 * Hibrit model:
 *  - Düz zemin: ACSM yürüme denklemi  VO2 = 0.1*v + 3.5  (ml/kg/dk, v: m/dk), 1 L O2 ≈ 5 kcal
 *  - Eğim etkisi: Minetti vd. (2002) enerji maliyeti polinomunun düz zemine oranı
 *    (yokuş yukarıda artış, hafif inişte azalma, dik inişte tekrar artış).
 */
object CalorieModel {
    fun minettiFactor(grade: Double): Double {
        val g = grade.coerceIn(-0.45, 0.45)
        val cw = ((((280.5 * g - 58.7) * g - 76.8) * g + 51.9) * g + 19.6) * g + 2.5
        return cw / 2.5
    }

    fun kcal(lenM: Double, grade: Double, kg: Double, speedKmh: Double): Double {
        val v = speedKmh * 1000.0 / 60.0                       // m/dk
        val flatKcalPerMin = (0.1 * v + 3.5) * kg / 1000.0 * 5.0
        return flatKcalPerMin * (lenM / v) * minettiFactor(grade)
    }
}
