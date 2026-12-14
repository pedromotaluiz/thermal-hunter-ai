package com.thermalhunter.ai

import kotlin.math.*

object GeoUtils {
    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2.0 * r * asin(sqrt(a))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun angleDiffDegrees(a: Double, b: Double): Double {
        var d = (a - b + 180.0) % 360.0
        if (d < 0) d += 360.0
        return abs(d - 180.0)
    }

    fun requiredGlideRatio(distanceMeters: Double, currentAltMeters: Double, floorAltMeters: Int): Double? {
        val usableHeight = currentAltMeters - floorAltMeters
        if (usableHeight <= 15.0) return null
        return distanceMeters / usableHeight
    }

    fun estimatedArrivalAltMeters(distanceMeters: Double, currentAltMeters: Double, wingGlide: Double): Double {
        if (wingGlide <= 0.5) return 0.0
        return currentAltMeters - (distanceMeters / wingGlide)
    }

    fun cardinalDirection(deg: Double): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((deg + 22.5) % 360.0) / 45.0).toInt()
        return dirs[idx.coerceIn(0, 7)]
    }

    fun defaultGlideForClass(wingClass: String): Double {
        return when {
            wingClass.contains("EN-D", true) || wingClass.contains("CCC", true) -> 10.6
            wingClass.contains("EN-C", true) -> 9.6
            wingClass.contains("EN-B High", true) -> 8.8
            wingClass.contains("EN-B Low", true) -> 8.1
            wingClass.contains("EN-A", true) -> 7.4
            else -> 8.5
        }
    }

    fun classifyWing(glider: String): String {
        val g = glider.uppercase()
        return when {
            listOf("ENZO", "BOOMERANG", "ZENO", "SUBLIME", "CCC", "EN-D", "M7", "PEAK").any { g.contains(it) } -> "EN-D / CCC"
            listOf("BONANZA", "ARTIK", "DELTA", "CAYENNE", "ALPINA", "SIGMA", "EN-C", "TRANGO").any { g.contains(it) } -> "EN-C"
            listOf("VISION", "RUSH", "MENTOR", "CHILI", "EXPLORER", "SWIFT", "IKUMA", "EN-B HIGH").any { g.contains(it) } -> "EN-B High"
            listOf("KUDOS", "ATIS", "EPSILON", "BUZZ", "TEQUILA", "ION", "HOOK", "EN-B").any { g.contains(it) } -> "EN-B Low"
            listOf("PRION", "MOJO", "EONA", "ALPHA", "EN-A", "BOLERO").any { g.contains(it) } -> "EN-A"
            else -> "EN-B (Geral)"
        }
    }
}
