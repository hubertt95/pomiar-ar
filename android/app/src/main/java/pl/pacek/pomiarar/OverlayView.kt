package pl.pacek.pomiarar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.opengl.Matrix
import android.util.AttributeSet
import android.view.View

/** Rysunek 2D nad kamerą: celownik, narożniki, obrys, elementy – wszystko rzutowane macierzą kamery ARCore. */
class OverlayView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var vp: FloatArray? = null
    var measure: Measure? = null
    private val tmp = FloatArray(4)
    private val pOrange = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B"); strokeWidth = 7f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val pOrangeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B"); style = Paint.Style.FILL }
    private val pGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#22C55E"); strokeWidth = 7f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val pGreenFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#22C55E"); style = Paint.Style.FILL }
    private val pRed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444"); strokeWidth = 7f; style = Paint.Style.STROKE }
    private val pWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 3f; style = Paint.Style.STROKE }
    private val pDash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#22C55E"); strokeWidth = 4f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f) }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 34f; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
    private val pTextO = Paint(pText).apply { color = Color.parseColor("#FBBF24") }

    fun project(p: V3): PointF? {
        val m = vp ?: return null
        val v = floatArrayOf(p.x.toFloat(), p.y.toFloat(), p.z.toFloat(), 1f)
        Matrix.multiplyMV(tmp, 0, m, 0, v, 0)
        if (tmp[3] <= 0.01f) return null
        return PointF((tmp[0] / tmp[3] + 1) / 2 * width, (1 - tmp[1] / tmp[3]) / 2 * height)
    }
    private fun line(c: Canvas, a: V3, b: V3, p: Paint) { val pa = project(a) ?: return; val pb = project(b) ?: return; c.drawLine(pa.x, pa.y, pb.x, pb.y, p) }
    private fun dot(c: Canvas, a: V3, p: Paint, r: Float = 14f, label: String? = null, lp: Paint = pText) { val pa = project(a) ?: return; c.drawCircle(pa.x, pa.y, r, p); c.drawCircle(pa.x, pa.y, r, pWhite); label?.let { c.drawText(it, pa.x + r + 6, pa.y - r, lp) } }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val m = measure ?: return
        val fy = m.floorY
        // obrys / narożniki
        if (m.closed && m.roomPts.isNotEmpty() && fy != null) {
            val n = m.roomPts.size; val H = (m.H ?: 250.0) / 100
            for (k in 0 until n) { val a = m.fromRoom(m.roomPts[k]); val b = m.fromRoom(m.roomPts[(k + 1) % n]); line(c, a, b, pOrange)
                if (m.H != null) { line(c, a, a + V3(0.0, H, 0.0), pOrange); line(c, a + V3(0.0, H, 0.0), b + V3(0.0, H, 0.0), pOrange) }
                val mid = (a + b) * 0.5; project(mid + V3(0.0, 0.4, 0.0))?.let { c.drawText("${k + 1}: ${Measure.fmt(m.wallFrame(k).len)} cm", it.x - 60, it.y, pTextO) } }
            // ściana, na której wyląduje element
            m.target?.wallK?.let { k -> if (k in 0 until n && m.mode == Mode.ELEMENTS) line(c, m.fromRoom(m.roomPts[k]), m.fromRoom(m.roomPts[(k + 1) % n]), pGreen) }
            if (m.align > 0) for (q in m.roomPts) dot(c, m.fromRoom(q), pGreenFill, 16f)
        } else {
            for (i in m.corners.indices) { if (i > 0) line(c, m.corners[i - 1], m.corners[i], pOrange); dot(c, m.corners[i], pOrangeFill, 14f, "${i + 1}") }
            if (m.corners.isNotEmpty() && m.mode == Mode.CORNERS) m.target?.let { t -> line(c, m.corners.last(), t.p, pDash) }
        }
        // elementy
        if (m.closed && fy != null) for (e in m.elements) {
            if (e.surf.startsWith("w")) { val k = e.surf.substring(1).toIntOrNull() ?: continue; if (k >= m.roomPts.size) continue
                val f = m.wallFrame(k); val o = m.fromRoom(f.o); val u = m.wallDirWorld(k)
                val T = EL_TYPES.firstOrNull { it.key == e.type }
                if (T?.rect == true) { val p00 = o + u * (e.x / 100) + V3(0.0, e.y / 100, 0.0); val p10 = p00 + u * (e.w / 100); val p01 = p00 + V3(0.0, e.h / 100, 0.0); val p11 = p10 + V3(0.0, e.h / 100, 0.0)
                    line(c, p00, p10, pOrange); line(c, p10, p11, pOrange); line(c, p11, p01, pOrange); line(c, p01, p00, pOrange); project(p01)?.let { c.drawText(e.name, it.x, it.y - 10, pTextO) } }
                else dot(c, o + u * (e.x / 100) + V3(0.0, e.y / 100, 0.0), pOrangeFill, 10f, e.name, pTextO)
            } else if (e.type == "slup" || e.type == "kolumna") {
                val h = V3(0.0, (m.H ?: 250.0) / 100, 0.0); val r = e.w / 2
                val base = (if (e.type == "slup") listOf(P2(e.x, e.y), P2(e.x + e.w, e.y), P2(e.x + e.w, e.y + e.h), P2(e.x, e.y + e.h)) else (0 until 16).map { P2(e.x + r * kotlin.math.cos(it * Math.PI / 8), e.y + r * kotlin.math.sin(it * Math.PI / 8)) }).map { m.fromRoom(it) }
                for (i in base.indices) { val a = base[i]; val b = base[(i + 1) % base.size]; line(c, a, b, pOrange); line(c, a + h, b + h, pOrange); if (e.type == "slup" || i % 4 == 0) line(c, a, a + h, pOrange) }
                project(base[0] + V3(0.0, 1.2, 0.0))?.let { c.drawText(e.name, it.x + 12, it.y, pTextO) }
            } else { val p = m.fromRoom(P2(e.x, e.y)); dot(c, if (e.surf == "ceil") V3(p.x, fy + (m.H ?: 250.0) / 100, p.z) else p, pOrangeFill, 10f, e.name, pTextO) }
        }
        // punkt bazowy wysokości / ściany
        m.heightBase?.let { hb -> dot(c, hb, pGreenFill, 12f); line(c, hb, hb + V3(0.0, 3.0, 0.0), pDash) }
        // oczekujący narożnik elementu + gumka
        if (m.type.full) for (i in m.pending.indices) { dot(c, m.pending[i].p, pOrangeFill, 10f); if (i > 0) line(c, m.pending[i - 1].p, m.pending[i].p, pOrange) }
        if (m.pending.isNotEmpty()) { val a = m.pending[0].p; dot(c, a, pOrangeFill, 10f); if (m.type.full) m.target?.let { line(c, m.pending.last().p, it.p, pDash) }
            m.target?.let { t -> if (t.kind == "wall" || t.kind == "model") { val b = t.p; val p10 = V3(b.x, a.y, b.z); val p01 = V3(a.x, b.y, a.z)
                line(c, a, p10, pOrange); line(c, p10, b, pOrange); line(c, b, p01, pOrange); line(c, p01, a, pOrange) } } }
        // celownik
        val cx = width / 2f; val cy = height / 2f; val t = m.target
        val p = when { t == null -> pRed; t.cls == "good" -> pGreen; else -> pOrange }
        c.drawCircle(cx, cy, 30f, p); c.drawLine(cx - 48, cy, cx - 22, cy, p); c.drawLine(cx + 22, cy, cx + 48, cy, p); c.drawLine(cx, cy - 48, cx, cy - 22, p); c.drawLine(cx, cy + 22, cx, cy + 48, p)
        c.drawCircle(cx, cy, 3f, p)
        if (t != null && t.fit) c.drawText("ściana ✓", cx + 40, cy + 50, pTextO)
    }
}
