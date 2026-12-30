package pl.pacek.pomiarar

import android.content.Intent
import android.opengl.Matrix
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ARSceneView
import pl.pacek.pomiarar.databinding.ActivityArBinding
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class ArActivity : AppCompatActivity() {
    private lateinit var b: ActivityArBinding
    private lateinit var sceneView: ARSceneView
    private val m = Measure()
    private var lastPos: V3? = null; private var lastDir: V3? = null; private var lastT = 0L
    private var depthSupported = false
    private val floor = FloorEstimator(); private val invM = FloatArray(16)
    private class RayAnchor(val anchor: Anchor, val dir: FloatArray)
    private fun planeArea(p: Plane): Double { val b = p.polygon; b.rewind(); val n = b.remaining() / 2; if (n < 3) return 0.0; val q = FloatArray(n * 2); b.get(q); var a = 0.0
        for (i in 0 until n) { val j = (i + 1) % n; a += q[2 * i] * q[2 * j + 1] - q[2 * j] * q[2 * i + 1] }; return abs(a) / 2 }
    private var toastT = 0L
    private var wasLost = false; private var lastWarn = 0L
    private var touchDown: Pair<Float, Float>? = null
    private val vp = FloatArray(16); private val viewM = FloatArray(16); private val projM = FloatArray(16)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityArBinding.inflate(layoutInflater); setContentView(b.root)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sceneView = b.sceneView
        sceneView.apply {
            lifecycle = this@ArActivity.lifecycle
            planeRenderer.isEnabled = true
            configureSession { session, config ->
                config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                depthSupported = session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
                config.depthMode = if (depthSupported) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
                config.focusMode = Config.FocusMode.AUTO
                config.lightEstimationMode = Config.LightEstimationMode.DISABLED
                config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            }
            onSessionUpdated = { session, frame -> onFrame(session, frame) }
            onTrackingFailureChanged = { reason -> b.live.text = trackingText(reason) }
        }
        b.overlay.measure = m
        m.onMessage = { msg -> runOnUiThread { showToast(msg) } }
        m.onHaptic = { kind -> haptic(kind) }

        b.modeCorners.setOnClickListener { setMode(Mode.CORNERS) }
        b.modeHeight.setOnClickListener { setMode(Mode.HEIGHT) }
        b.modeElements.setOnClickListener { setMode(Mode.ELEMENTS) }
        b.btnAdd.setOnClickListener { doTap() }
        b.btnUndo.setOnClickListener { m.undo(); refreshUi() }
        b.btnClose.setOnClickListener { if (m.mode == Mode.CORNERS && !m.closed) { if (m.perimeter() > 40) closeBigDialog() else { m.closeOutline(); advance(false, null) } } else if (squareReady()) m.finishColumn() else m.toggleAlign(); refreshUi() }
        b.btnFinish.setOnClickListener { finishDialog() }
        b.typeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, EL_TYPES.map { it.name })
        b.typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { m.typeKey = EL_TYPES[pos].key; m.pending.clear(); refreshUi() }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        // stuknięcie w ekran = dodaj punkt (bez przesunięcia palca)
        b.overlay.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { touchDown = ev.x to ev.y; true }
                MotionEvent.ACTION_UP -> { val d = touchDown; touchDown = null; if (d != null && abs(ev.x - d.first) < 30 && abs(ev.y - d.second) < 30) { v.performClick(); doTap() }; true }
                else -> true
            }
        }
        setMode(Mode.CORNERS)
    }

    private fun setMode(mode: Mode) {
        m.setMode(mode)
        b.modeCorners.isChecked = mode == Mode.CORNERS; b.modeHeight.isChecked = mode == Mode.HEIGHT; b.modeElements.isChecked = mode == Mode.ELEMENTS
        b.typeSpinner.visibility = if (mode == Mode.ELEMENTS) View.VISIBLE else View.GONE
        refreshUi()
    }

    private fun closeBigDialog() { AlertDialog.Builder(this).setTitle("Zamknąć obrys?").setMessage("Najdokładniej: stań przy narożniku 1, nakieruj na niego celownik i wybierz „Celuję w narożnik 1”. Dzięki temu apka policzy i rozłoży dryf.")
        .setPositiveButton("Celuję w narożnik 1") { _, _ -> m.closeAtTarget(); advance(false, null); refreshUi() }.setNeutralButton("Połącz prostą") { _, _ -> m.closeOutline(); advance(false, null); refreshUi() }.setNegativeButton("Wróć", null).show() }
    private fun squareReady() = m.mode == Mode.ELEMENTS && m.typeKey == "slup" && m.pending.size == 2
    private fun doTap() { val c = m.closed; val h = m.H; m.tap(System.currentTimeMillis()); advance(c, h); refreshUi() }
    /** Po zamknięciu obrysu od razu wysokość, po wysokości od razu elementy. */
    private fun advance(wasClosed: Boolean, hadH: Double?) {
        if (m.mode == Mode.CORNERS && m.closed && !wasClosed) setMode(if (m.H == null) Mode.HEIGHT else Mode.ELEMENTS)
        else if (m.mode == Mode.HEIGHT && m.H != null && hadH == null) setMode(Mode.ELEMENTS)
    }

    private fun refreshUi() {
        b.hint.text = m.hintText()
        b.btnClose.text = if (!m.closed) "Zamknij obrys" else if (squareReady()) "Kwadratowy ✓" else if (m.align > 0) "Gotowe" else "Wyrównaj szkielet"
        b.btnClose.visibility = if (m.closed || m.mode == Mode.CORNERS) View.VISIBLE else View.GONE
        b.status.text = buildString {
            append(if (m.closed) "obrys ✓ ${m.roomPts.size} ścian" else "narożniki: ${m.corners.size}")
            append(" · H: "); append(m.H?.let { "${Measure.fmt(it)} cm" } ?: "–")
            append(" · elementy: ${m.elements.size}")
            if (depthSupported) append(" · głębia ✓")
        }
        b.overlay.invalidate()
    }

    private fun trackingText(r: TrackingFailureReason?): String = when (r) {
        null, TrackingFailureReason.NONE -> ""
        TrackingFailureReason.EXCESSIVE_MOTION -> "⏸ za szybki ruch – zwolnij"
        TrackingFailureReason.INSUFFICIENT_LIGHT -> "za ciemno – włącz światło"
        TrackingFailureReason.INSUFFICIENT_FEATURES -> "jednolita powierzchnia – odsuń się, pokaż więcej otoczenia"
        TrackingFailureReason.BAD_STATE -> "błąd śledzenia – uruchom AR ponownie"
        TrackingFailureReason.CAMERA_UNAVAILABLE -> "kamera zajęta przez inną aplikację"
        else -> "inicjalizacja – powoli przesuwaj telefon"
    }

    // ---------------- klatka ARCore ----------------
    private fun onFrame(session: Session, frame: Frame) {
        val cam = frame.camera
        if (cam.trackingState != TrackingState.TRACKING) { m.lost(); if (m.rays.isNotEmpty()) wasLost = true; lastPos = null; lastDir = null; runOnUiThread { b.live.text = trackingText(cam.trackingFailureReason).ifEmpty { "inicjalizacja – powoli przesuwaj telefon nad podłogą" } }; return }
        val now = System.currentTimeMillis()
        cam.getViewMatrix(viewM, 0); cam.getProjectionMatrix(projM, 0, 0.05f, 60f); Matrix.multiplyMM(vp, 0, projM, 0, viewM, 0)
        val tr = cam.pose.translation; val camPos = V3(tr[0].toDouble(), tr[1].toDouble(), tr[2].toDouble())
        // promień dokładnie przez środek ekranu – z tej samej macierzy, którą rysujemy
        if (!Matrix.invertM(invM, 0, vp, 0)) return
        val far = FloatArray(4); Matrix.multiplyMV(far, 0, invM, 0, floatArrayOf(0f, 0f, 1f, 1f), 0)
        val camDir = (V3((far[0] / far[3]).toDouble(), (far[1] / far[3]).toDouble(), (far[2] / far[3]).toDouble()) - camPos).norm()
        // ruch telefonu
        var speed = 0.0; var rot = 0.0
        lastPos?.let { lp -> val dt = max(0.016, (now - lastT) / 1000.0); speed = (camPos - lp).len() / dt; lastDir?.let { ld -> rot = acos(min(1.0, max(-1.0, ld.dot(camDir)))) / dt } }
        lastPos = camPos; lastDir = camDir; lastT = now
        // zgubione śledzenie albo skok pozycji = szkielet mógł odjechać
        if (m.closed && (wasLost || speed > 6.0) && now - lastWarn > 8000) { lastWarn = now; runOnUiThread { showToast("Telefon na chwilę zgubił położenie. Sprawdź, czy szkielet leży na narożnikach – jeśli nie, „Wyrównaj szkielet”.") } }
        wasLost = false
        // podłoga: jedna wspólna wysokość ze wszystkich płaszczyzn poziomych
        floor.update(now, camPos.y, session.getAllTrackables(Plane::class.java).filter { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null && it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && kotlin.math.hypot(it.centerPose.tx() - camPos.x, it.centerPose.tz() - camPos.z) < max(6.0, max(it.extentX, it.extentZ) * 0.6) }.map { it.centerPose.ty().toDouble() to planeArea(it) })
        if (floor.ready && sceneView.planeRenderer.isEnabled) sceneView.planeRenderer.isEnabled = false // kropki tylko podczas skanowania podłogi
        // narożniki trzymane na kotwicach ARCore
        for (r in m.rays) { val a = r.tag as? RayAnchor
            if (a == null) { try { r.tag = RayAnchor(session.createAnchor(Pose.makeTranslation(r.o.x.toFloat(), r.o.y.toFloat(), r.o.z.toFloat())), floatArrayOf(r.d.x.toFloat(), r.d.y.toFloat(), r.d.z.toFloat())) } catch (e: Exception) { } }
            else if (a.anchor.trackingState == TrackingState.TRACKING) { val ps = a.anchor.pose; val d = ps.rotateVector(a.dir); r.o = V3(ps.tx().toDouble(), ps.ty().toDouble(), ps.tz().toDouble()); r.d = V3(d[0].toDouble(), d[1].toDouble(), d[2].toDouble()).norm() } }
        // ściany i sufit na tym samym promieniu
        var wallHit: Plane3? = null; var ceilHit: V3? = null
        try {
            for (hit in frame.hitTest(floatArrayOf(camPos.x.toFloat(), camPos.y.toFloat(), camPos.z.toFloat()), 0, floatArrayOf(camDir.x.toFloat(), camDir.y.toFloat(), camDir.z.toFloat()), 0)) {
                val pl = hit.trackable as? Plane ?: continue; if (pl.trackingState != TrackingState.TRACKING) continue
                val t = hit.hitPose.translation; val p = V3(t[0].toDouble(), t[1].toDouble(), t[2].toDouble())
                when (pl.type) {
                    Plane.Type.HORIZONTAL_DOWNWARD_FACING -> if (ceilHit == null && pl.isPoseInPolygon(hit.hitPose)) ceilHit = p
                    Plane.Type.VERTICAL -> if (wallHit == null && pl.isPoseInExtents(hit.hitPose)) { val n = pl.centerPose.yAxis; var nv = V3(n[0].toDouble(), n[1].toDouble(), n[2].toDouble()); if (nv.dot(camPos - p) < 0) nv = nv * -1.0; wallHit = Plane3(p, nv) }
                    else -> {}
                }
            }
        } catch (e: Exception) { }
        val depthPlane = if (depthSupported) fitDepthPlane(frame, cam, camPos) else null
        m.onFrame(now, FrameInput(camPos, camDir, if (floor.ready) floor.y else null, wallHit, ceilHit, depthPlane, speed, rot))
        runOnUiThread { b.overlay.vp = vp; b.live.text = if (rot > 2.0) "wolniej – obracaj telefon spokojnie" else m.liveText(); b.overlay.invalidate() }
    }

    /** Płaszczyzna dopasowana do próbek głębi (siatka 5×5 wokół środka obrazu). Port z wersji webowej. */
    private fun fitDepthPlane(frame: Frame, cam: Camera, camPos: V3): Plane3? {
        val img = try { frame.acquireDepthImage16Bits() } catch (e: Exception) { return null }
        try {
            val w = img.width; val h = img.height; val plane = img.planes[0]; val buf = plane.buffer.order(ByteOrder.nativeOrder()); val rs = plane.rowStride; val ps = plane.pixelStride
            val intr = cam.textureIntrinsics; val dims = intr.imageDimensions; val fl = intr.focalLength; val pp = intr.principalPoint
            val fx = fl[0] * w / dims[0]; val fy = fl[1] * h / dims[1]; val cx = pp[0] * w / dims[0]; val cy = pp[1] * h / dims[1]
            val pose = cam.pose; val inP = FloatArray(3); val outP = FloatArray(3)
            val grid = arrayOfNulls<V3>(25)
            for (i in -2..2) for (j in -2..2) {
                val px = (w / 2 + i * 0.06 * w).toInt(); val py = (h / 2 + j * 0.06 * h).toInt(); if (px < 0 || py < 0 || px >= w || py >= h) continue
                val mm = buf.getShort(py * rs + px * ps).toInt() and 0xFFFF; if (mm == 0) continue; val d = mm / 1000.0; if (d < 0.2 || d > 8.0) continue
                inP[0] = ((px - cx) / fx * d).toFloat(); inP[1] = (-(py - cy) / fy * d).toFloat(); inP[2] = (-d).toFloat()
                pose.transformPoint(inP, 0, outP, 0)
                grid[(i + 2) * 5 + (j + 2)] = V3(outP[0].toDouble(), outP[1].toDouble(), outP[2].toDouble())
            }
            val pts = grid.filterNotNull(); if (pts.size < 14) return null
            fun normalFrom(g: Array<V3?>): V3? { var n = V3(0.0, 0.0, 0.0); for (i in 0 until 4) for (j in 0 until 4) { val p = g[i * 5 + j] ?: continue; val a = g[(i + 1) * 5 + j] ?: continue; val bq = g[i * 5 + j + 1] ?: continue; n = n + (a - p).cross(bq - p) }; return if (n.len() < 1e-9) null else n.norm() }
            var n = normalFrom(grid) ?: return null
            fun fit(P: List<V3>): Triple<V3, List<Double>, Double> { val c = V3(P.sumOf { it.x } / P.size, P.sumOf { it.y } / P.size, P.sumOf { it.z } / P.size); val res = P.map { (it - c).dot(n) }; val rms = sqrt(res.sumOf { it * it } / P.size); return Triple(c, res, rms) }
            var f = fit(pts); val thr = max(0.03, 2.5 * f.third)
            val g2 = arrayOfNulls<V3>(25); var cnt = 0
            for (idx in 0 until 25) { val p = grid[idx] ?: continue; if (abs((p - f.first).dot(n)) < thr) { g2[idx] = p; cnt++ } }
            if (cnt < 12) return null
            normalFrom(g2)?.let { n = it }
            val inl = g2.filterNotNull(); f = fit(inl); if (f.third > 0.035) return null
            if (n.dot(camPos - f.first) < 0) n = n * -1.0
            return Plane3(f.first, n)
        } catch (e: Exception) { return null } finally { img.close() }
    }

    // ---------------- zakończenie ----------------
    private fun finishDialog() {
        if (!m.closed) { showToast("Najpierw zamknij obrys (min. 3 narożniki)."); return }
        val input = EditText(this).apply { hint = "Nazwa pomieszczenia (np. Kuchnia Kowalski)"; setText(getSharedPreferences("p", MODE_PRIVATE).getString("lastName", "")) }
        AlertDialog.Builder(this).setTitle("Zakończ pomiar").setView(input)
            .setMessage("Na rzucie wpiszesz wymiary z miarki i zrobisz DXF/raport.")
            .setPositiveButton("Otwórz rzut") { _, _ -> export(input.text.toString().trim()) }
            .setNegativeButton("Wróć", null).show()
    }
    private fun export(name: String) {
        val json = Export.projectJson(m, name)
        getSharedPreferences("p", MODE_PRIVATE).edit().putString("lastName", name).apply()
        try { File(filesDir, "ostatni-pomiar.json").writeText(json.toString()) } catch (e: Exception) { }
startActivity(Intent(this, PlanActivity::class.java).putExtra("project", json.toString()))
    }

    private fun showToast(msg: String) { b.toast.text = msg; b.toast.visibility = View.VISIBLE; val t = System.currentTimeMillis(); toastT = t; b.toast.postDelayed({ if (toastT == t) b.toast.visibility = View.GONE }, 3200) }
    private fun haptic(kind: Int) { try { val v = getSystemService(VIBRATOR_SERVICE) as Vibrator; if (kind == 2) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 30, 50, 30), -1)) else v.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (e: Exception) { } }
}
