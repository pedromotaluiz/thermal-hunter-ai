package com.thermalhunter.ai

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import java.util.*
import kotlin.math.*

class FlightHudView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bgPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#263238")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1C262B")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#90A4AE")
        textSize = 32f
        typeface = Typeface.MONOSPACE
    }
    private val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9100")
        style = Paint.Style.FILL
    }
    private val bestSpotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF1744")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val goalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#29B6F6")
        style = Paint.Style.FILL
    }
    private val goalLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#29B6F6")
        style = Paint.Style.STROKE
        strokeWidth = 4f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }
    private val greenArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.FILL
    }
    private val redArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF1744")
        style = Paint.Style.FILL
    }

    var currentLat: Double = -29.1159
    var currentLon: Double = -49.6879
    var currentBearing: Float = 0f
    var windFromDeg: Double = 135.0
    var thermalSpots: List<ThermalSpot> = emptyList()
    var bestTarget: ThermalSpot? = null
    var waypoint: TargetWaypoint? = null

    fun updateState(
        lat: Double,
        lon: Double,
        bearing: Float,
        windDeg: Double,
        spots: List<ThermalSpot>,
        target: ThermalSpot?,
        wp: TargetWaypoint?
    ) {
        currentLat = lat
        currentLon = lon
        currentBearing = bearing
        windFromDeg = windDeg
        thermalSpots = spots
        bestTarget = target
        waypoint = wp
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val cx = w / 2f
        val cy = h / 2f
        val maxRadius = min(w, h) * 0.40f

        val wpDistM = waypoint?.let {
            GeoUtils.haversineMeters(currentLat, currentLon, it.lat, it.lon)
        } ?: 2000.0

        val scaleMeters = when {
            wpDistM <= 2500.0 -> 3000.0
            wpDistM <= 6500.0 -> 7500.0
            wpDistM <= 15000.0 -> 16000.0
            else -> 35000.0
        }

        canvas.drawCircle(cx, cy, maxRadius, ringPaint)
        canvas.drawCircle(cx, cy, maxRadius * 0.5f, ringPaint)
        canvas.drawLine(cx - maxRadius, cy, cx + maxRadius, cy, crossPaint)
        canvas.drawLine(cx, cy - maxRadius, cx, cy + maxRadius, crossPaint)

        val scaleLabel = "AUTO ${(scaleMeters / 1000).toInt()} km"
        canvas.drawText(scaleLabel, w - 250f, 235f, textPaint)

        waypoint?.let { wp ->
            val dM = GeoUtils.haversineMeters(currentLat, currentLon, wp.lat, wp.lon)
            val brg = GeoUtils.bearingDegrees(currentLat, currentLon, wp.lat, wp.lon)
            val rad = Math.toRadians(brg)
            val rPx = ((dM / scaleMeters) * maxRadius).toFloat().coerceAtMost(maxRadius)
            val wx = cx + rPx * sin(rad).toFloat()
            val wy = cy - rPx * cos(rad).toFloat()

            goalPaint.color = if (wp.mode == "XC") Color.parseColor("#FF4081") else Color.parseColor("#29B6F6")
            goalLinePaint.color = goalPaint.color
            canvas.drawLine(cx, cy, wx, wy, goalLinePaint)
            canvas.drawRect(wx - 14f, wy - 14f, wx + 14f, wy + 14f, goalPaint)
            val tag = if (wp.mode == "XC") "GOAL" else "POUSO"
            canvas.drawText(tag, wx + 18f, wy + 10f, textPaint)
        }

        for (spot in thermalSpots) {
            val distM = GeoUtils.haversineMeters(currentLat, currentLon, spot.lat, spot.lon)
            if (distM > scaleMeters * 1.15) continue
            val brg = GeoUtils.bearingDegrees(currentLat, currentLon, spot.lat, spot.lon)
            val rad = Math.toRadians(brg)
            val rPx = ((distM / scaleMeters) * maxRadius).toFloat().coerceAtMost(maxRadius)
            val sx = cx + rPx * sin(rad).toFloat()
            val sy = cy - rPx * cos(rad).toFloat()

            val radiusDot = (10f + spot.occurrences.coerceAtMost(20) * 0.6f)
            spotPaint.alpha = if (GeoUtils.angleDiffDegrees(windFromDeg, spot.predominantWindDeg) <= 50.0) 245 else 130
            canvas.drawCircle(sx, sy, radiusDot, spotPaint)

            if (spot.id == bestTarget?.id) {
                canvas.drawCircle(sx, sy, radiusDot + 10f, bestSpotPaint)
                canvas.drawText(
                    String.format(Locale.US, "+%.1fm/s", spot.avgClimbMs),
                    sx + 16f, sy + 10f, textPaint
                )
            }
        }

        bestTarget?.let { tgt ->
            val targetBrg = GeoUtils.bearingDegrees(currentLat, currentLon, tgt.lat, tgt.lon).toFloat()
            drawRotatedArrow(canvas, cx, cy, targetBrg, maxRadius * 0.76f, 24f, redArrowPaint)
        }

        drawRotatedArrow(canvas, cx, cy, currentBearing, maxRadius * 0.44f, 32f, greenArrowPaint)
    }

    private fun drawRotatedArrow(canvas: Canvas, cx: Float, cy: Float, angleDeg: Float, length: Float, halfWidth: Float, paint: Paint) {
        canvas.save()
        canvas.rotate(angleDeg, cx, cy)
        val path = Path().apply {
            moveTo(cx, cy - length)
            lineTo(cx - halfWidth, cy + halfWidth * 0.9f)
            lineTo(cx, cy + halfWidth * 0.35f)
            lineTo(cx + halfWidth, cy + halfWidth * 0.9f)
            close()
        }
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}
