package com.thermalhunter.ai.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.thermalhunter.ai.engine.LocalFlightEngine
import com.thermalhunter.ai.model.ConfidenceLevel
import com.thermalhunter.ai.model.FlightTelemetry
import com.thermalhunter.ai.model.ThermalSpot
import kotlin.math.*

class ThermalRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var telemetry = FlightTelemetry()
    private var thermalSpots: List<ThermalSpot> = emptyList()

    private val bgPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#242A33")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val greenArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 10f
        strokeCap = Paint.Cap.ROUND
    }
    private val redArrowSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }
    private val redArrowDashedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        style = Paint.Style.STROKE
        strokeWidth = 7f
        pathEffect = DashPathEffect(floatArrayOf(22f, 16f), 0f)
    }
    private val redHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A94A6")
        textSize = 34f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = 28f
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.MONOSPACE
    }
    private val thermalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun updateData(newTelemetry: FlightTelemetry, spots: List<ThermalSpot>) {
        telemetry = newTelemetry
        thermalSpots = spots
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(cx, cy) * 0.82f
        val maxRangeM = telemetry.radarRangeM.coerceIn(400.0, 10000.0)

        // 1. Fundo preto puro (AMOLED)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 2. Anéis do radar com escala automática (400m / 2km / 10km)
        canvas.drawCircle(cx, cy, radius, ringPaint)
        canvas.drawCircle(cx, cy, radius * 0.66f, ringPaint)
        canvas.drawCircle(cx, cy, radius * 0.33f, ringPaint)

        val scaleLabel = if (maxRangeM < 1000.0) "AUTO ${maxRangeM.toInt()}m" else "AUTO ${(maxRangeM / 1000.0).toInt()} km"
        canvas.drawText(scaleLabel, width - 24f, 44f, scalePaint)

        // 3. Manchas térmicas sobre o fundo preto (Track-Up)
        if (telemetry.lat != 0.0 && telemetry.lon != 0.0) {
            thermalSpots.forEach { spot ->
                val dist = LocalFlightEngine.haversineMeters(telemetry.lat, telemetry.lon, spot.lat, spot.lon)
                if (dist <= maxRangeM) {
                    val bearing = LocalFlightEngine.bearingDegrees(telemetry.lat, telemetry.lon, spot.lat, spot.lon)
                    val relAngleRad = Math.toRadians(bearing - telemetry.trackDeg - 90.0)
                    val px = cx + ((dist / maxRangeM) * radius * cos(relAngleRad)).toFloat()
                    val py = cy + ((dist / maxRangeM) * radius * sin(relAngleRad)).toFloat()
                    val spotRadius = (40f + spot.avgClimbMs.toFloat() * 14f).coerceIn(36f, 110f)
                    thermalPaint.shader = RadialGradient(
                        px, py, spotRadius,
                        intArrayOf(Color.argb(180, 255, 110, 0), Color.argb(70, 255, 200, 0), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, spotRadius, thermalPaint)
                }
            }
        }

        // 4. Pontos cardeais rotacionados (Track-Up)
        val cardinals = listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0)
        cardinals.forEach { (label, deg) ->
            val rad = Math.toRadians(deg - telemetry.trackDeg - 90.0)
            val tx = cx + (radius + 36f) * cos(rad).toFloat()
            val ty = cy + (radius + 36f) * sin(rad).toFloat() + 12f
            canvas.drawText(label, tx, ty, textPaint)
        }

        // 5. Seta VERMELHA (Sugestão do Motor Local) — oculta no Modo Sombra ou confiança insuficiente
        val sugDeg = telemetry.suggestedHeadingDeg
        if (!telemetry.shadowMode && sugDeg != null && telemetry.suggestionConfidence != ConfidenceLevel.INSUFFICIENT) {
            val relDeg = sugDeg - telemetry.trackDeg
            canvas.save()
            canvas.rotate(relDeg.toFloat(), cx, cy)
            val paintToUse = if (telemetry.suggestionConfidence == ConfidenceLevel.HIGH) redArrowSolidPaint else redArrowDashedPaint
            val tipY = cy - radius * 0.88f
            canvas.drawLine(cx, cy, cx, tipY + 26f, paintToUse)

            val head = Path().apply {
                moveTo(cx, tipY)
                lineTo(cx - 24f, tipY + 42f)
                lineTo(cx + 24f, tipY + 42f)
                close()
            }
            canvas.drawPath(head, redHeadPaint)
            canvas.restore()
        }

        // 6. Seta VERDE (Seu deslocamento GPS — sempre apontando para cima, forma mais larga)
        val greenTipY = cy - radius * 0.62f
        canvas.drawLine(cx, cy + 28f, cx, greenTipY + 22f, greenArrowPaint)
        val greenHead = Path().apply {
            moveTo(cx, greenTipY)
            lineTo(cx - 32f, greenTipY + 48f)
            lineTo(cx, greenTipY + 34f)
            lineTo(cx + 32f, greenTipY + 48f)
            close()
        }
        canvas.drawPath(greenHead, greenArrowPaint)
    }
}
