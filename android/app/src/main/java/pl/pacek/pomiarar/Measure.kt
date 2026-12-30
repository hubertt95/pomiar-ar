package pl.pacek.pomiarar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Prosty wektor 3D (metry, układ świata ARCore: y w górę). */
data class V3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = V3(x * s, y * s, z * s)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun len() = sqrt(x * x + y * y + z * z)
    fun norm(): V3 { val l = len(); return if (l < 1e-12) this else V3(x / l, y / l, z / l) }
    fun horiz() = V3(x, 0.0, z).norm()
    fun hdist(o: V3) = hypot(x - o.x, z - o.z)
}

/** Płaszczyzna: punkt + normalna (normalna w stronę aparatu). */
data class Plane3(val o: V3, val n: V3) {
    val vertical get() = abs(n.y) < 0.35
    val horizontal get() = abs(n.y) > 0.85
}

/** Co ARCore widzi w tej klatce pod celownikiem. Wszystko opcjonalne – silnik wybiera najlepsze źródło. */
data class FrameInput(
    val camPos: V3,
    val camDir: V3,
    /** JEDNA wspólna wysokość podłogi (FloorEstimator); null = podłoga jeszcze niepewna */
    val floorY: Double? = null,
    /** trafienie w pionową płaszczyznę ARCore: punkt + normalna */
    val wallHit: Plane3? = null,
    /** trafienie w sufit (pozioma płaszczyzna skierowana w dół) */
    val ceilHit: V3? = null,
    /** płaszczyzna dopasowana z mapy głębi wokół celownika */
    val depthPlane: Plane3? = null,
    /** prędkość ruchu telefonu (m/s) i obrotu (rad/s) – do blokady stuknięć w ruchu */
    val speed: Double = 0.0, val rotSpeed: Double = 0.0,
)

/** Promień, którym wskazano punkt podłogi. Trzymamy promień, nie punkt: gdy ARCore poprawi wysokość podłogi, narożniki przeliczają się same. */
class Ray(var o: V3, var d: V3, var tag: Any? = null, /** wysokość podłogi W TYM MIEJSCU (posadzka garażu ma spadki) */ var fy: Double = Double.NaN) {
    fun atFloor(y: Double): V3? { if (d.y > -0.03) return null; val t = (y - o.y) / d.y; return if (t <= 0.05 || t > 15) null else V3(o.x + d.x * t, y, o.z + d.z * t) }
}

/** ARCore zgłasza kilka poziomych płaszczyzn na różnych wysokościach. Wybieramy jedną: największą (przy podobnych – najniższą), stabilną w czasie. */
class FloorEstimator {
    var y: Double? = null; private set
    var ready = false; private set
    private var cand = Double.NaN; private var since = 0L
    fun update(now: Long, camY: Double, planes: List<Pair<Double, Double>>) { // (wysokość, pole m2)
        val ps = planes.filter { camY - it.first in 0.5..2.3 && it.second > 0.02 }.sortedBy { it.first }
        if (ps.isEmpty()) return
        val cl = ArrayList<DoubleArray>() // [suma y*pole, pole]
        for ((py, a) in ps) { val c = cl.lastOrNull(); if (c != null && py - c[0] / c[1] < 0.05) { c[0] += py * a; c[1] += a } else cl.add(doubleArrayOf(py * a, a)) }
        val big = cl.maxOf { it[1] }; val best = cl.first { it[1] >= 0.4 * big }; val by = best[0] / best[1]
        if (cand.isNaN() || abs(by - cand) > 0.03) { cand = by; since = now } else cand += (by - cand) * 0.2
        val stable = now - since > 700
        if (!ready) { if (stable && best[1] >= 0.6) { ready = true; y = cand } } else if (stable) y = y!! + (cand - y!!) * 0.3
    }
}

enum class Mode { CORNERS, HEIGHT, ELEMENTS }

/** Typ elementu – zgodny z aplikacją webową (klucze TYPES). */
data class ElType(val key: String, val name: String, val rect: Boolean, val w: Double, val h: Double, val floor: Boolean = false, val ceil: Boolean = false, /** od podłogi po sufit */ val full: Boolean = false)

val EL_TYPES = listOf(
    ElType("okno", "Okno", true, 120.0, 140.0), ElType("drzwi", "Drzwi", true, 90.0, 205.0), ElType("otwor", "Otwór / wnęka", true, 100.0, 100.0),
    ElType("grzejnik", "Grzejnik", true, 80.0, 60.0), ElType("wentylacja", "Kratka wentylacyjna", true, 14.0, 14.0),
    ElType("gniazdko", "Gniazdko", false, 8.0, 8.0), ElType("wlacznik", "Włącznik", false, 8.0, 8.0),
    ElType("odplyw", "Odpływ / kanalizacja", false, 11.0, 11.0, floor = true), ElType("woda", "Przyłącze wody", false, 5.0, 5.0), ElType("gaz", "Przyłącze gazu", false, 5.0, 5.0),
    ElType("slup", "Słup prostokątny", true, 40.0, 40.0, floor = true, full = true), ElType("kolumna", "Kolumna okrągła", false, 40.0, 40.0, floor = true, full = true),
    ElType("rura", "Rura / pion", false, 11.0, 11.0), ElType("lampa", "Punkt świetlny (sufit)", false, 8.0, 8.0, ceil = true), ElType("inne", "Inne", true, 50.0, 50.0),
)

data class Element(val type: String, val surf: String, val name: String, val note: String, val x: Double, val y: Double, val w: Double, val h: Double, val raw: List<V3>)

/** Cel pod celownikiem w tej klatce. */
data class Target(val kind: String, val p: V3, val plane: Plane3? = null, val wallK: Int = -1, val along: Double = 0.0, val wallLen: Double = 0.0, val fit: Boolean = false, val dist: Double = 0.0, val cam: V3? = null) {
    /** kolor celownika: good (zielony – podłoga/baza), model (pomarańczowy – ściana/element), bad */
    val cls get() = when (kind) { "floor", "base", "close", "short", "floorel" -> "good"; else -> "model" }
}

data class P2(val x: Double, val z: Double)

/**
 * Silnik pomiaru – czysta logika bez Androida (testowana na JVM).
 * Układ rzutu: cm, x w prawo, z w dół, narożnik 1 w (0,0), ściana 1 wzdłuż +x, obrys zgodnie z zegarem (jak w aplikacji webowej).
 */
class Measure {
    var mode = Mode.CORNERS; private set
    val rays = ArrayList<Ray>()
    private var closeRay: Ray? = null
    private var built: List<V3> = emptyList()
    var corners: List<V3> = emptyList(); private set
    var floorY: Double? = null; private set
    var closed = false; private set
    var roomPts: List<P2> = emptyList(); private set   // cm
    var H: Double? = null; private set                   // cm
    var hSrc = ""
    val elements = ArrayList<Element>()
    var typeKey = "okno"
    val type get() = EL_TYPES.first { it.key == typeKey }
    var heightBase: V3? = null; private set
    /** wyrównywanie szkieletu: 0 = nie, 1 = czekam na pierwszy narożnik, 2 = można stuknąć drugi (obrót) */
    var align = 0; private set
    private var alignK = -1
    private var refC: List<V3> = emptyList(); private var refO = V3(0.0, 0.0, 0.0); private var refTh = 0.0
    val pending = ArrayList<Target>()
    var spot: V3? = null; private set
    var walkWarned = false
    var lastInput: FrameInput? = null; private set
    var target: Target? = null; private set
    var ortho = true
    private var origin = V3(0.0, 0.0, 0.0); private var rotC = 1.0; private var rotS = 0.0
    private val hist = ArrayList<Pair<Long, Target>>()
    private var lastTapT = 0L
    var onMessage: (String) -> Unit = {}
    var onHaptic: (Int) -> Unit = {}

    // ---------- geometria pomocnicza ----------
    private fun rayPlane(o: V3, n: V3, inp: FrameInput): V3? {
        val den = inp.camDir.dot(n); if (abs(den) < 1e-6) return null
        val t = (o - inp.camPos).dot(n) / den; if (t <= 0.05 || t > 12) return null
        return inp.camPos + inp.camDir * t
    }
    private fun rayFloor(inp: FrameInput): V3? { val fy = floorY ?: return null; if (inp.camDir.y > -0.08) return null; return rayPlane(V3(0.0, fy, 0.0), V3(0.0, 1.0, 0.0), inp) }

    /** świat → rzut (cm) */
    fun toRoom(p: V3): P2 {
        val dx = p.x - origin.x; val dz = p.z - origin.z
        return P2((rotC * dx + rotS * dz) * 100, (-rotS * dx + rotC * dz) * 100)
    }
    /** rzut (cm) → świat (y = podłoga) */
    fun fromRoom(q: P2): V3 {
        val x = q.x / 100; val z = q.z / 100
        return V3(origin.x + rotC * x - rotS * z, floorY ?: 0.0, origin.z + rotS * x + rotC * z)
    }
    data class WallFrame(val o: P2, val ux: Double, val uz: Double, val nx: Double, val nz: Double, val len: Double)
    fun wallFrame(k: Int): WallFrame {
        val a = roomPts[k]; val b = roomPts[(k + 1) % roomPts.size]; val dx = b.x - a.x; val dz = b.z - a.z; val len = max(1e-6, hypot(dx, dz))
        val ux = dx / len; val uz = dz / len
        // n = u × y  (do środka pokoju przy obrysie zgodnym z zegarem w układzie x-prawo, z-dół)
        return WallFrame(a, ux, uz, -uz, ux, len)
    }
    /** kierunek ściany k w świecie (poziomy, jednostkowy) */
    fun wallDirWorld(k: Int): V3 { val f = wallFrame(k); val a = fromRoom(f.o); val b = fromRoom(P2(f.o.x + f.ux * 100, f.o.z + f.uz * 100)); return (b - a).horiz() }
    fun wallNormalWorld(k: Int): V3 { val f = wallFrame(k); val a = fromRoom(f.o); val b = fromRoom(P2(f.o.x + f.nx * 100, f.o.z + f.nz * 100)); return (b - a).horiz() }
    fun wallName(k: Int): String {
        val n = roomPts.size; if (n == 4) return listOf("tylna", "prawa", "przednia", "lewa")[k % 4]
        return "ściana ${k + 1}"
    }

    /** Najbliższa ściana szkieletu do punktu świata, zgodna kierunkiem z płaszczyzną (jeśli podano). */
    data class WallMatch(val k: Int, val along: Double, val dist: Double, val len: Double)
    fun matchWall(p: V3, plane: Plane3?): WallMatch? {
        if (roomPts.size < 3) return null
        val q = toRoom(p); var best: WallMatch? = null
        val uD = plane?.let { it.n.cross(V3(0.0, 1.0, 0.0)).horiz() }
        for (k in roomPts.indices) {
            val f = wallFrame(k); if (f.len < 8) continue
            if (uD != null) { val par = abs(wallDirWorld(k).dot(uD)); if (par < 0.8) continue }
            val rx = q.x - f.o.x; val rz = q.z - f.o.z; val along = rx * f.ux + rz * f.uz
            val dist = abs(rx * f.nx + rz * f.nz) + max(0.0, max(-along - 30, along - f.len - 30))
            if (best == null || dist < best.dist) best = WallMatch(k, along, dist, f.len)
        }
        return best?.takeIf { it.dist < 120 }
    }

    // ---------- klatka ----------
    fun onFrame(now: Long, inp: FrameInput): Target? {
        lastInput = inp; if (inp.floorY != null) floorY = inp.floorY
        refreshCorners(); target = chooseTarget(inp)
        target?.let { hist.add(now to it) }; hist.removeAll { now - it.first > 350 }
        return target
    }

    /** Narożniki z promieni i aktualnej podłogi; po zamknięciu (dopóki brak elementów) szkielet podąża za poprawkami ARCore. */
    private fun refreshCorners() {
        val fy = floorY ?: return; val cam = lastInput?.camPos
        for (r in rays) if (r.fy.isNaN() || (cam != null && cam.hdist(r.o) < 6.0)) r.fy = fy // poprawka podłogi dotyczy tylko okolicy, w której stoję
        corners = rays.map { it.atFloor(it.fy) ?: it.o.copy(y = it.fy) }
        if (closed && elements.isEmpty() && built.size == corners.size && corners.indices.any { (corners[it] - built[it]).len() > 0.02 }) { val cb = onMessage; onMessage = {}; buildRoom(); onMessage = cb }
        else if (closed) followAnchors()
    }

    /** Mała ścianka (do 60 cm): prowadzimy ją dokładnie pod kątem prostym do poprzedniej, więc drżenie ręki nie zmienia jej kierunku – liczy się tylko długość. */
    private fun snapShort(p: V3): V3? {
        if (!ortho || corners.size < 2 || p.hdist(corners.last()) > 0.6) return null
        // kierunek pokoju ze wszystkich dotychczasowych ścian, ważony długością
        var sx = 0.0; var sy = 0.0; for (i in max(1, corners.size - 8) until corners.size) { val a = corners[i - 1]; val b = corners[i]; val l2 = a.hdist(b).let { it * it }; val an = 4 * atan2(b.z - a.z, b.x - a.x); sx += l2 * cos(an); sy += l2 * sin(an) }
        val l = corners.last(); val pr = corners[corners.size - 2]; val m = atan2(sy, sx) / 4; val q = PI / 2; val th = m + Math.round((atan2(l.z - pr.z, l.x - pr.x) - m) / q) * q
        val vx = -sin(th); val vz = cos(th); val t = (p.x - l.x) * vx + (p.z - l.z) * vz
        return V3(l.x + vx * t, p.y, l.z + vz * t)
    }
    private fun setRef() { refC = corners; refO = origin; refTh = atan2(rotS, rotC) }
    /** Szkielet z elementami jest sztywny, ale jedzie za kotwicami: gdy ARCore poprawi swoją mapę, przesuwa się i obraca razem z nią. */
    private fun followAnchors() {
        if (refC.size != corners.size || refC.isEmpty()) return; val n = refC.size
        val ax = refC.sumOf { it.x } / n; val az = refC.sumOf { it.z } / n; val bx = corners.sumOf { it.x } / n; val bz = corners.sumOf { it.z } / n
        var a = 0.0; var b = 0.0
        for (i in 0 until n) { val rx = refC[i].x - ax; val rz = refC[i].z - az; val cx = corners[i].x - bx; val cz = corners[i].z - bz; a += rx * cx + rz * cz; b += rx * cz - rz * cx }
        val d = atan2(b, a); val c = cos(d); val s = sin(d); val ox = refO.x - ax; val oz = refO.z - az
        origin = V3(bx + c * ox - s * oz, origin.y, bz + s * ox + c * oz); rotC = cos(refTh + d); rotS = sin(refTh + d)
    }
    fun toggleAlign() { if (!closed) return; align = if (align == 0) 1 else 0; alignK = -1; pending.clear() }
    private fun alignTap(p: V3): Boolean {
        val k = roomPts.indices.filter { it != alignK }.minByOrNull { fromRoom(roomPts[it]).hdist(p) } ?: return false
        val c = fromRoom(roomPts[k])
        if (align == 1) {
            if (c.hdist(p) > 2.0) { onMessage("To za daleko od narożników szkieletu – celuj w prawdziwy narożnik pokoju."); onHaptic(2); return false }
            origin = V3(origin.x + p.x - c.x, origin.y, origin.z + p.z - c.z); setRef(); alignK = k; align = 2
            onMessage("Szkielet przesunięty. Jeśli jest przekręcony, stuknij drugi narożnik. Jeśli leży dobrze – „Gotowe”.")
        } else {
            val o = fromRoom(roomPts[alignK]); val d = atan2(p.z - o.z, p.x - o.x) - atan2(c.z - o.z, c.x - o.x); val dd = atan2(sin(d), cos(d))
            if (abs(dd) > 0.45 || p.hdist(o) < 0.8) { onMessage("Ten narożnik nie pasuje – wybierz inny, dalej od pierwszego."); onHaptic(2); return false }
            val ox = origin.x - o.x; val oz = origin.z - o.z; val th = atan2(rotS, rotC) + dd
            origin = V3(o.x + cos(dd) * ox - sin(dd) * oz, origin.y, o.z + sin(dd) * ox + cos(dd) * oz); rotC = cos(th); rotS = sin(th); setRef(); align = 0; alignK = -1
            onMessage("Szkielet wyrównany.")
        }
        onHaptic(1); return true
    }
    /** Śledzenie zgubione – żadnych stuknięć na starym obrazie. */
    fun lost() { target = null; lastInput = null; hist.clear() }

    private fun chooseTarget(inp: FrameInput): Target? {
        val fy = floorY
        val floorT: Target? = run {
            rayFloor(inp)?.let { Target("floor", it, dist = inp.camPos.hdist(it)) }
        }
        if (align > 0) return floorT?.copy(kind = "align")
        when (mode) {
            Mode.CORNERS -> {
                if (closed) return null
                val f = floorT ?: return null
                // zamykanie tylko tuż przy narożniku 1 – żeby drobna ścianka obok niego nie zamykała obrysu
                if (corners.size >= 3 && f.p.hdist(corners[0]) < (if (corners.last().hdist(corners[0]) < 0.7) 0.08 else 0.25)) return f.copy(kind = "close")
                return snapShort(f.p)?.let { f.copy(kind = "short", p = it) } ?: f
            }
            Mode.HEIGHT -> {
                if (fy == null) return floorT
                // sufit wprost: ARCore wykrył sufit albo płaszczyzna głębi pozioma nad aparatem
                inp.ceilHit?.let { if (it.y - fy in 1.5..4.5) return Target("ceil", it, fit = true) }
                val hb = heightBase
                if (hb == null) {
                    inp.depthPlane?.takeIf { it.horizontal && it.o.y > inp.camPos.y + 0.3 }?.let { dp -> rayPlane(dp.o, dp.n, inp)?.let { if (it.y - fy in 1.5..4.5) return Target("ceil", it, fit = true) } }
                    return floorT?.copy(kind = "base")
                }
                // ściana pionowa przez punkt bazowy, normalna w stronę aparatu; lepsza: prawdziwa ściana z ARCore/głębi
                // tylko ta ściana, która naprawdę przechodzi przez punkt bazowy (±25 cm)
                val real = listOfNotNull(inp.wallHit, inp.depthPlane).firstOrNull { it.vertical && abs((hb - it.o).dot(it.n)) < 0.25 }
                val n = (inp.camPos - hb).horiz(); val pv = rayPlane(hb, n, inp)
                if (real != null) { val pr = rayPlane(real.o, real.n, inp); if (pr != null && (pv == null || abs((pr - inp.camPos).len() - (pv - inp.camPos).len()) > 0.15)) return Target("height", pr, real, fit = true) }
                return pv?.let { Target("height", it) }
            }
            Mode.ELEMENTS -> {
                val T = type
                if (T.floor) return floorT?.copy(kind = "floorel")
                if (T.ceil) { val cy = (fy ?: return null) + (H ?: return null) / 100; return rayPlane(V3(0.0, cy, 0.0), V3(0.0, -1.0, 0.0), inp)?.let { Target("ceilel", it) } }
                if (fy == null || roomPts.size < 3) return null
                // drugi narożnik okna/drzwi leży zawsze na tej samej ścianie co pierwszy
                if (pending.isNotEmpty()) { val f = pending[0]; val n = wallNormalWorld(f.wallK); return rayPlane(f.p, n, inp)?.let { h -> onWall(h, f.wallK, Plane3(f.p, n), f.fit, inp) } }
                // 1) prawdziwa ściana widziana przez ARCore / głębię
                for (rp in listOfNotNull(inp.wallHit, inp.depthPlane)) { if (!rp.vertical) continue; val h = rayPlane(rp.o, rp.n, inp) ?: continue; if (h.y < fy - 0.05) continue
                    val a = assign(Target("wall", h, rp, fit = true, dist = (h - inp.camPos).len())); if (a.wallK >= 0 && a.along > -30 && a.along < a.wallLen + 30) return a }
                // 2) podłoga tuż przy ścianie szkieletu (np. dolny narożnik drzwi)
                floorT?.let { ft -> matchWall(ft.p, null)?.let { w -> if (w.dist < 30) return onWall(ft.p, w.k, Plane3(ft.p, wallNormalWorld(w.k)), false, inp) } }
                // 3) ściana szkieletu
                return modelWallHit(inp)
            }
        }
    }
    private fun onWall(p: V3, k: Int, pl: Plane3, fit: Boolean, inp: FrameInput): Target { val f = wallFrame(k); val q = toRoom(p); return Target("wall", p, pl, k, (q.x - f.o.x) * f.ux + (q.z - f.o.z) * f.uz, f.len, fit, (p - inp.camPos).len()) }
    private fun assign(t: Target): Target { val m = matchWall(t.p, t.plane) ?: return t; return t.copy(wallK = m.k, along = m.along, wallLen = m.len) }
    /** promień ∩ ściany szkieletu (pomarańczowy model) – gdy nic lepszego nie ma */
    private fun modelWallHit(inp: FrameInput): Target? {
        if (roomPts.size < 3) return null; var best: Target? = null
        for (k in roomPts.indices) {
            val f = wallFrame(k); if (f.len < 8) continue
            val o = fromRoom(f.o); val n = wallNormalWorld(k); val h = rayPlane(o, n, inp) ?: continue
            val q = toRoom(h); val along = (q.x - f.o.x) * f.ux + (q.z - f.o.z) * f.uz
            if (along < -20 || along > f.len + 20) continue
            val hh = h.y - (floorY ?: 0.0); if (hh < -0.1 || hh > ((H ?: 300.0) / 100 + 0.3)) continue
            val d = (h - inp.camPos).len(); if (best == null || d < best.dist) best = Target("model", h, Plane3(o, n), wallK = k, along = along, wallLen = f.len, dist = d)
        }
        return best
    }

    private fun stable(now: Long): V3 { val t = target ?: return V3(0.0, 0.0, 0.0); val h = hist.filter { it.second.kind == t.kind }.map { it.second.p }; if (h.size < 3) return t.p
        val m = V3(h.sumOf { it.x } / h.size, h.sumOf { it.y } / h.size, h.sumOf { it.z } / h.size); return if (h.all { (it - m).len() < 0.03 }) m else t.p }

    // ---------- stuknięcie ----------
    fun tap(now: Long): Boolean {
        val inp = lastInput ?: return false; val t = target
        if (t == null) { onMessage(if (mode == Mode.CORNERS && floorY == null) "Jeszcze skanuję podłogę – powoli poruszaj telefonem, pokaż ok. 1 m² podłogi." else "Brak celu – nakieruj celownik na ścianę lub podłogę."); return false }
        if (now - lastTapT < 400) return false; lastTapT = now
        if (inp.speed > 0.6 || inp.rotSpeed > 1.2) { onMessage("⏸ Zatrzymaj telefon i stuknij ponownie."); onHaptic(2); return false }
        val p = stable(now)
        if (align > 0) return alignTap(p)
        if (t.plane != null && abs(inp.camDir.dot(t.plane.n)) < 0.3) { onMessage("Za ostry kąt do ściany – stań bardziej na wprost."); onHaptic(2); return false }
        when (mode) {
            Mode.CORNERS -> {
                if (closed) { onMessage("Obrys już zamknięty. Wybierz 2 Wysokość lub 3 Elementy."); return false }
                if (t.kind == "close") { closeRay = Ray(inp.camPos, (p - inp.camPos).norm(), fy = p.y); val err = p.hdist(corners[0]) * 100; buildRoom(); closed = true; onMessage("Obrys zamknięty: ${roomPts.size} ścian, różnica ${fmt(err)} cm wyrównana."); onHaptic(1); return true }
                if (corners.isNotEmpty() && p.hdist(corners.last()) < 0.025) { onMessage("Ten punkt leży na tej samej ścianie co poprzedni. Celuj tam, gdzie ściana skręca. Wypustkę poniżej 5 cm dodasz potem na rzucie."); onHaptic(2); return false }
                if (t.kind == "short") onMessage("Mała ścianka: ok. ${fmt(p.hdist(corners.last()) * 100)} cm ✓")
                if (corners.isEmpty()) spot = inp.camPos else spot?.let { if (!walkWarned && perimeter() < 15 && inp.camPos.hdist(it) in 1.5..3.0) { walkWarned = true; onMessage("Jeśli widzisz narożniki ze środka – nie chodź, obracaj się. Chodzenie = dryf szkieletu.") } }
                rays.add(Ray(inp.camPos, (p - inp.camPos).norm())); refreshCorners(); onHaptic(1); return true
            }
            Mode.HEIGHT -> {
                val fy = floorY ?: return false
                if (t.kind == "ceil" || t.kind == "height") {
                    val base = if (t.kind == "ceil") fy else (heightBase?.y ?: fy); val h = (p.y - base) * 100
                    if (h < 150 || h > 420) { onMessage("Zmierzono ${fmt(h)} cm – to nie wygląda na sufit."); onHaptic(2); return false }
                    H = r1(h); hSrc = if (t.fit) "ar-głębia" else "ar"; heightBase = null; onMessage("Wysokość: ${fmt(h)} cm (AR)"); onHaptic(1); return true
                }
                if (t.kind == "base") { heightBase = p; onHaptic(1); return true }
                return false
            }
            Mode.ELEMENTS -> {
                val T = type; val fy = floorY ?: return false
                if (T.full) {
                    if (t.kind != "floorel") return false
                    if (pending.isNotEmpty() && p.hdist(pending.last().p) < 0.04) { onMessage("Za blisko poprzedniego punktu."); onHaptic(2); return false }
                    pending.add(t.copy(p = p, cam = inp.camPos)); onHaptic(1); if (pending.size == (if (T.rect) 3 else 2)) finishColumn(); return true
                }
                if (T.floor) { if (t.kind != "floorel") return false; val q = toRoom(p); elements.add(Element(T.key, "floor", name(T), "AR", r1(q.x), r1(q.z), T.w, T.h, listOf(p))); onMessage("${name(T)} → podłoga (AR)"); onHaptic(1); return true }
                if (T.ceil) { if (t.kind != "ceilel") { onMessage("Najpierw zmierz wysokość (2)."); return false }; val q = toRoom(p); elements.add(Element(T.key, "ceil", name(T), "AR", r1(q.x), r1(q.z), T.w, T.h, listOf(p))); onMessage("${name(T)} → sufit (AR)"); onHaptic(1); return true }
                if (t.kind != "wall" && t.kind != "model") return false
                val k = t.wallK
                if (k < 0) { onMessage("Ta ściana nie pasuje do szkieletu – użyj „Wyrównaj szkielet”."); onHaptic(2); return false }
                val hh = (p.y - fy) * 100
                if (t.along < -60 || t.along > t.wallLen + 60 || hh < -40 || hh > (H ?: 300.0) + 60) { onMessage("Punkt poza ścianą (od lewej ${fmt(t.along)}, od podłogi ${fmt(hh)} cm) – nie dodano."); onHaptic(2); return false }
                if (pending.isNotEmpty() && pending[0].wallK != k) { pending.clear(); onMessage("Drugi narożnik na innej ścianie – zaczynam od nowa.") }
                pending.add(t.copy(p = p, wallK = k)); onHaptic(1)
                if (!T.rect || pending.size == 2) { finishWallElement(T, k); pending.clear() }
                return true
            }
        }
    }

    /** Słup: 2 narożniki widocznego boku + 3. narożnik głębokości (bez niego: kwadrat). Kolumna: lewa i prawa widoczna krawędź przy podłodze. */
    fun finishColumn() {
        val T = type; if (!T.full || pending.size < 2) return
        val q = pending.map { toRoom(it.p) }; val cam = toRoom(pending[0].cam ?: pending[0].p); var x: Double; var y: Double; val w: Double; val h: Double
        if (T.rect) {
            val alongX = abs(q[1].x - q[0].x) >= abs(q[1].z - q[0].z)
            fun a(p: P2): Double = if (alongX) p.x else p.z
            fun b(p: P2): Double = if (alongX) p.z else p.x
            val a0 = min(a(q[0]), a(q[1])); val wd = abs(a(q[1]) - a(q[0])); val b0 = (b(q[0]) + b(q[1])) / 2
            val away = if (b(cam) > b0) -1.0 else 1.0 // słup leży za widocznym bokiem
            val dp = if (q.size > 2) b(q[2]) - b0 else away * wd; val bm = min(b0, b0 + dp)
            if (alongX) { x = a0; y = bm; w = wd; h = abs(dp) } else { x = bm; y = a0; w = abs(dp); h = wd }
        } else {
            val g1 = pending[0].cam!!; val g2 = pending[1].cam!!; val p1 = pending[0].p; val p2 = pending[1].p; val c: P2; val d: Double
            val l1 = p1.hdist(g1); val l2 = p2.hdist(g2); val u1 = (p1 - g1).horiz(); val u2 = (p2 - g1).horiz(); val al = kotlin.math.acos(min(1.0, max(-1.0, u1.dot(u2)))) / 2
            if (g1.hdist(g2) < 0.3 && al < 0.7) { // stoję w miejscu: oba promienie są styczne do kolumny
                val t = (l1 + l2) / 2; val o = g1 + (u1 + u2).horiz() * (t / cos(al)); c = toRoom(o); d = 2 * t * kotlin.math.tan(al) * 100
            } else { c = P2((q[0].x + q[1].x) / 2, (q[0].z + q[1].z) / 2); d = p1.hdist(p2) * 100 } // obszedłem kolumnę: punkty po obu stronach
            x = c.x; y = c.z; w = d; h = d
        }
        pending.clear()
        if (w < 4 || h < 4 || w > 300 || h > 300) { onMessage("Wyszło ${fmt(w)}×${fmt(h)} cm – to nie wygląda na słup. Spróbuj jeszcze raz."); onHaptic(2); return }
        val nm = name(T); elements.add(Element(T.key, "floor", nm, "AR", r1(x), r1(y), r1(w), r1(h), emptyList())); onHaptic(1)
        onMessage("$nm: ${if (T.rect) "${fmt(w)}×${fmt(h)}" else "średnica ${fmt(w)}"} cm, od podłogi po sufit (AR)")
    }

    private fun finishWallElement(T: ElType, k: Int) {
        val fy = floorY ?: return; val f = wallFrame(k)
        val pts = pending.map { q -> val r = toRoom(q.p); Triple((r.x - f.o.x) * f.ux + (r.z - f.o.z) * f.uz, (q.p.y - fy) * 100, q.p) }
        var x: Double; var y: Double; var w: Double; var h: Double
        if (!T.rect) { x = pts[0].first; y = pts[0].second; w = T.w; h = T.h }
        else { w = pts[0].third.hdist(pts[1].third) * 100; h = abs(pts[0].second - pts[1].second); x = min(pts[0].first, pts[1].first); y = min(pts[0].second, pts[1].second) }
        val notes = ArrayList<String>(); notes.add(if (pending.all { it.fit }) "AR głębia/ściana" else "AR szkielet")
        if (T.rect && T.key == "drzwi" && abs(y) < 12) { h += y; y = 0.0; notes.add("dół = podłoga") }
        val warn = ArrayList<String>(); if (T.rect && (w < 5 || h < 5)) warn.add("bardzo mały wymiar"); if (x < -15 || x + (if (T.rect) w else 0.0) > f.len + 15) warn.add("poza ścianą szkieletu"); if (y + (if (T.rect) h else 0.0) > (H ?: 300.0) + 15) warn.add("powyżej sufitu"); if (y < -15) warn.add("poniżej podłogi")
        var nm = name(T); if (warn.isNotEmpty()) { nm += " ?"; notes.addAll(warn) }
        elements.add(Element(T.key, "w$k", nm, notes.joinToString(", "), r1(x), r1(y), r1(w), r1(h), pending.map { it.p }))
        onMessage("$nm → ${wallName(k)}: od lewej ${fmt(x)}, od podłogi ${fmt(y)}${if (T.rect) ", ${fmt(w)}×${fmt(h)}" else ""} cm" + if (warn.isNotEmpty()) " – sprawdź: ${warn.joinToString()}" else "")
    }
    private fun name(T: ElType) = "${T.name.substringBefore(" (").substringBefore(" /")} ${elements.count { it.type == T.key } + 1}"

    // ---------- obrys ----------
    fun closeOutline(): Boolean { if (corners.size < 3) { onMessage("Potrzeba min. 3 narożników."); return false }; closeRay = null; buildRoom(); closed = true; onMessage("Obrys zamknięty: ${roomPts.size} ścian."); return true }

    fun perimeter(): Double { var a = 0.0; for (i in 1 until corners.size) a += corners[i].hdist(corners[i - 1]); return a }
    /** Duży obiekt: stoję przy narożniku 1 i celuję w niego, ale przez dryf apka widzi go w innym miejscu – zamykamy tym stuknięciem. */
    fun closeAtTarget(): Boolean {
        val t = target; val inp = lastInput; if (closed || corners.size < 3 || t == null || inp == null) { onMessage("Nakieruj celownik na narożnik 1 i spróbuj jeszcze raz."); return false }
        closeRay = Ray(inp.camPos, (t.p - inp.camPos).norm(), fy = t.p.y); val gap = t.p.hdist(corners[0]) * 100; buildRoom(); closed = true
        onMessage("Obrys zamknięty: ${roomPts.size} ścian. Dryf ${fmt(gap)} cm rozłożony na ściany."); onHaptic(1); return true
    }
    /**
     * Obrys z DŁUGOŚCI i SKRĘTÓW ścian zamiast z położeń narożników. Długość ściany mierzona lokalnie prawie nie czuje dryfu,
     * a skręty zaokrąglone do 90° kasują powolny obrót mapy. Różnica domknięcia idzie głównie na długie ściany.
     */
    private fun buildOrtho(cs: List<V3>, closeP: V3?): Boolean {
        var q: List<V3> = cs + (closeP ?: cs[0]); if (polyArea(q.map { P2(it.x, it.z) }) < 0) q = q.reversed()
        val ex = ArrayList<Double>(); val ez = ArrayList<Double>(); val at = ArrayList<V3>(); val last = q.size - 2
        for (i in 0..last) { ex.add((q[i + 1].x - q[i].x) * 100); ez.add((q[i + 1].z - q[i].z) * 100); at.add(q[i]) }
        var guess = if (closeP == null) (if (q[0] === cs[0]) last else 0) else -1 // bez stuknięcia w narożnik 1 ostatnia ściana jest tylko domyślna
        fun turn(i: Int): Int { val p = (i + ex.size - 1) % ex.size; val d = atan2(ez[i], ex[i]) - atan2(ez[p], ex[p]); return Math.round(atan2(sin(d), cos(d)) / (PI / 2)).toInt() }
        while (true) { // usuń mikro-odcinki i punkty na prostej
            if (ex.size < 4) return false
            val k = ex.indices.firstOrNull { hypot(ex[it], ez[it]) < 2.0 || turn(it) == 0 } ?: break
            val p = (k + ex.size - 1) % ex.size; ex[p] += ex[k]; ez[p] += ez[k]; ex.removeAt(k); ez.removeAt(k); at.removeAt(k); if (guess == k) guess = if (p > k) p - 1 else p else if (guess > k) guess--
        }
        val n = ex.size; val t = (0 until n).map { turn(it) }; if (t.any { abs(it) != 1 } || t.sum() != 4) return false
        val dir = IntArray(n); for (i in 1 until n) dir[i] = Math.floorMod(dir[i - 1] + t[i], 4)
        val dx = intArrayOf(1, 0, -1, 0); val dz = intArrayOf(0, 1, 0, -1)
        val len = DoubleArray(n) { hypot(ex[it], ez[it]) }; val w = DoubleArray(n) { val e = 0.01 * len[it]; (e * e + 9.0) * (if (it == guess) 1e4 else 1.0) }
        for (ax in 0..1) { var r = 0.0; var sw = 0.0; for (i in 0 until n) { val s = if (ax == 0) dx[dir[i]] else dz[dir[i]]; if (s != 0) { r += s * len[i]; sw += w[i] } }
            for (i in 0 until n) { val s = if (ax == 0) dx[dir[i]] else dz[dir[i]]; if (s != 0) len[i] -= s * r * w[i] / sw } }
        if (len.any { it < 1.0 }) return false
        val pts = ArrayList<P2>(); var x = 0.0; var z = 0.0; for (i in 0 until n) { pts.add(P2(x, z)); x += dx[dir[i]] * len[i]; z += dz[dir[i]] * len[i] }
        val mx = pts.minOf { it.x }; val mz = pts.minOf { it.z }; val out = pts.map { P2(it.x - mx, it.z - mz) }
        // ułóż szkielet w świecie tak, by najlepiej pasował do narożników w pobliżu telefonu
        val cam = lastInput?.camPos ?: at[0]; val g = at.map { kotlin.math.exp(-it.hdist(cam) / 8.0) + 1e-6 }; val sg = g.sum()
        val ax = out.indices.sumOf { out[it].x / 100 * g[it] } / sg; val az = out.indices.sumOf { out[it].z / 100 * g[it] } / sg; val bx = at.indices.sumOf { at[it].x * g[it] } / sg; val bz = at.indices.sumOf { at[it].z * g[it] } / sg
        var a = 0.0; var b = 0.0; for (i in 0 until n) { val rx = out[i].x / 100 - ax; val rz = out[i].z / 100 - az; val cx = at[i].x - bx; val cz = at[i].z - bz; a += g[i] * (rx * cx + rz * cz); b += g[i] * (rx * cz - rz * cx) }
        val th = atan2(b, a); rotC = cos(th); rotS = sin(th); origin = V3(bx - (rotC * ax - rotS * az), at[0].y, bz - (rotS * ax + rotC * az))
        roomPts = out.map { P2(r1(it.x), r1(it.z)) }; return true
    }

    private fun buildRoom() {
        built = corners; var cs = corners; val n0 = cs.size
        val closeP = closeRay?.let { r -> r.atFloor(if (r.fy.isNaN()) floorY ?: 0.0 else r.fy) }
        if (ortho && buildOrtho(cs, closeP)) { setRef(); return }
        closeP?.let { p -> val e = p - cs[0]; cs = cs.mapIndexed { i, c -> val w = 1.0 - i.toDouble() / n0; c + V3(e.x * w, 0.0, e.z * w) } }
        // obejście w lewo: odwracamy kolejność (NIE odbijamy planu)
        if (polyArea(cs.map { P2(it.x, it.z) }) < 0) cs = listOf(cs[0]) + cs.drop(1).reversed()
        var th = atan2(cs[1].z - cs[0].z, cs[1].x - cs[0].x)
        if (ortho) { // kierunek główny ze wszystkich ścian ważonych długością
            var sx = 0.0; var sy = 0.0
            for (i in cs.indices) { val a = cs[i]; val b = cs[(i + 1) % n0]; val l2 = a.hdist(b).let { it * it }; val an = 4 * atan2(b.z - a.z, b.x - a.x); sx += l2 * cos(an); sy += l2 * sin(an) }
            val q = PI / 2; val m = atan2(sy, sx) / 4; th = m + Math.round((th - m) / q) * q
        }
        origin = cs[0]; rotC = cos(th); rotS = sin(th)
        val pts = cs.map { toRoom(it) }
        val mp = ArrayList(pts)
        var merged = 0
        fun mergeShort() { var guard = 0; while (guard++ < 12 && mp.size > 4) { var k = -1; var best = 2.0; for (i in mp.indices) { val q = mp[(i + 1) % mp.size]; val L = hypot(q.x - mp[i].x, q.z - mp[i].z); if (L < best) { best = L; k = i } }; if (k < 0) break; val q = mp[(k + 1) % mp.size]; mp[k] = P2((mp[k].x + q.x) / 2, (mp[k].z + q.z) / 2); mp.removeAt((k + 1) % mp.size); merged++ } }
        fun dropCollinear() { var guard = 0; while (guard++ < 12 && mp.size > 4) { var k = -1; var best = 1.5; for (i in mp.indices) { val a = mp[(i - 1 + mp.size) % mp.size]; val b = mp[(i + 1) % mp.size]; val p = mp[i]; val L = max(1e-9, hypot(b.x - a.x, b.z - a.z)); val d = abs((b.x - a.x) * (a.z - p.z) - (a.x - p.x) * (b.z - a.z)) / L; if (d < best) { best = d; k = i } }; if (k < 0) break; mp.removeAt(k); merged++ } }
        var out: List<P2> = mp
        for (iter in 0 until 3) {
            mergeShort(); dropCollinear(); out = mp
            if (ortho) { val r = rectify(mp); if (r != null) { out = r; mp.clear(); mp.addAll(r) } else break }
            val minL = mp.indices.minOf { i -> val q = mp[(i + 1) % mp.size]; hypot(q.x - mp[i].x, q.z - mp[i].z) }
            if (minL >= 2 || mp.size <= 4) break
        }
        if (merged > 0) onMessage("Usunięto zbędne punkty: $merged.")
        // normalizacja: zgodnie z zegarem, min x/z = 0 – ale zachowujemy transformację świata (origin/rot), więc przesuwamy przez offset
        var pts2 = out
        if (polyArea(pts2) < 0) pts2 = pts2.reversed()
        val minx = pts2.minOf { it.x }; val minz = pts2.minOf { it.z }
        if (abs(minx) > 1e-6 || abs(minz) > 1e-6) {
            // przesunięcie w układzie rzutu = przesunięcie origin w świecie
            val sh = fromRoom(P2(minx, minz)); origin = V3(sh.x, origin.y, sh.z)
            pts2 = pts2.map { P2(it.x - minx, it.z - minz) }
        }
        roomPts = pts2.map { P2(r1(it.x), r1(it.z)) }
        setRef()
    }

    fun undo() {
        if (align > 0) { align = 0; alignK = -1; return }
        when (mode) {
            Mode.CORNERS -> if (closed) { closed = false; closeRay = null; roomPts = emptyList(); elements.clear(); onMessage("Obrys otwarty – możesz poprawić narożniki.") } else if (rays.isNotEmpty()) { rays.removeAt(rays.size - 1); refreshCorners(); if (rays.isEmpty()) corners = emptyList() }
            Mode.HEIGHT -> if (heightBase != null) heightBase = null else { H = null; hSrc = ""; onMessage("Wysokość usunięta.") }
            Mode.ELEMENTS -> if (pending.isNotEmpty()) pending.removeAt(pending.size - 1) else if (elements.isNotEmpty()) { val e = elements.removeAt(elements.size - 1); onMessage("Usunięto ${e.name}.") } 
        }
    }
    fun setMode(m: Mode) { mode = m; pending.clear(); heightBase = null; align = 0 }

    /** Daleko i pod małym kątem drobny ruch ręki to duży błąd: ~0,2° przy wysokości telefonu nad podłogą. */
    private fun farNote(t: Target): String { val h = (lastInput?.camPos?.y ?: return "") - t.p.y; val e = t.dist * t.dist / max(0.5, h) * 0.0035 * 100; return if (e > 12) "\n⚠ daleko (${"%.0f".format(t.dist)} m), błąd ±${"%.0f".format(e)} cm – podejdź" else "" }
    /** Tekst na żywo pod celownikiem. */
    fun liveText(): String {
        val t = target ?: return when { mode == Mode.CORNERS && floorY == null -> "skanuję podłogę – poruszaj telefonem nad podłogą"; mode == Mode.HEIGHT && heightBase != null -> "unieś telefon – celuj w sufit nad punktem"; mode == Mode.CORNERS && closed -> "obrys gotowy ✓"; mode == Mode.ELEMENTS && align == 0 -> "celuj w ścianę"; else -> "celuj w podłogę przy ścianie" }
        val fy = floorY
        if (t.kind == "align") return "narożnik szkieletu · stuknij prawdziwy narożnik"
        return when (mode) {
            Mode.CORNERS -> if (t.kind == "close") "zamknij obrys – stuknij" else if (corners.isEmpty()) "narożnik 1 – stuknij" else "${if (t.kind == "short") "mała ścianka" else "ściana"} ${corners.size}: ${fmt(t.p.hdist(corners.last()) * 100)} cm · narożnik ${corners.size + 1}${farNote(t)}"
            Mode.HEIGHT -> when (t.kind) { "ceil" -> "wysokość: ${fmt((t.p.y - (fy ?: 0.0)) * 100)} cm · sufit ✓ – stuknij"; "height" -> "wysokość: ${fmt((t.p.y - (heightBase?.y ?: fy ?: 0.0)) * 100)} cm${if (t.fit) " · ściana ✓" else ""}"; else -> "krok 1: podłoga przy ścianie · ${"%.1f".format(t.dist)} m" }
            Mode.ELEMENTS -> when (t.kind) {
                "wall", "model" -> (if (t.wallK >= 0) "${wallName(t.wallK)}: od lewej ${fmt(t.along)} · " else "poza szkieletem · ") + "od podłogi ${fmt((t.p.y - (fy ?: 0.0)) * 100)} cm · ${"%.1f".format(t.dist)} m" + (if (t.fit) " · ściana ✓" else " · szkielet") + (if (t.plane != null && lastInput != null && abs(lastInput!!.camDir.dot(t.plane.n)) < 0.5) " · ⚠ ostry kąt" else "")
                "floorel" -> if (type.full && pending.isNotEmpty()) "${fmt(t.p.hdist(pending.last().p) * 100)} cm" else "podłoga – stuknij"; "ceilel" -> "sufit – stuknij"; else -> ""
            }
        }
    }
    fun hintText(): String = if (align == 1) "Wyrównaj szkielet: celuj w dowolny prawdziwy narożnik podłogi i stuknij – szkielet wskoczy na miejsce." else if (align == 2) "Szkielet krzywo? Stuknij drugi narożnik. Leży dobrze? „Gotowe”." else when (mode) {
        Mode.CORNERS -> if (closed) "Obrys zamknięty ✓. Przejdź do 2 Wysokość lub 3 Elementy." else if (corners.isEmpty()) "Mały pokój: stój i obracaj się. Duży: idź spokojnie wzdłuż ścian, stukaj z 2–5 m. Celownik w pierwszy narożnik podłogi (lewy narożnik głównej ściany), stuknij. Małe ścianki i wypustki też stukaj, ościeżnice pomijaj." else "Obróć się i celuj w narożnik ${corners.size + 1}, stuknij.${if (corners.size >= 3) " Po ostatnim stuknij jeszcze raz narożnik 1 – obrys się zamknie." else ""}"
        Mode.HEIGHT -> if (heightBase != null) "Krok 2: stój w miejscu, unieś telefon i celuj w styk ściany z sufitem nad zielonym punktem, stuknij." else "Celuj w sufit i stuknij (gdy apka go widzi), albo: krok 1 – styk podłogi ze ścianą z bliska, krok 2 – sufit nad tym punktem."
        Mode.ELEMENTS -> { val T = type; if (T.full && T.rect) when (pending.size) { 0 -> "Słup: celuj przy podłodze w jeden narożnik widocznego boku i stuknij."; 1 -> "Teraz drugi narożnik tego samego boku."; else -> "Teraz narożnik w głąb (drugi bok). Nie widać go? Stuknij „Kwadratowy”." }
            else if (T.full) (if (pending.isEmpty()) "Kolumna: nie ruszaj się z miejsca. Celuj przy podłodze w jej LEWĄ widoczną krawędź i stuknij." else "Teraz PRAWA widoczna krawędź przy podłodze.")
            else if (T.floor) "Celuj w ${T.name.lowercase()} na podłodze i stuknij." else if (T.ceil) "Celuj w ${T.name.lowercase()} na suficie i stuknij." else if (T.rect) (if (pending.isEmpty()) "Celuj w dowolny narożnik (${T.name.lowercase()}) – górny albo dolny – i stuknij." else "Teraz przeciwległy narożnik po skosie i stuknij.") else "Celuj w środek (${T.name.lowercase()}) i stuknij – ściana wybierze się sama." }
    }

    companion object {
        fun r1(v: Double) = Math.round(v * 10) / 10.0
        fun fmt(v: Double) = if (v.isNaN()) "–" else String.format(java.util.Locale("pl"), "%.1f", r1(v)).removeSuffix(",0")
        fun polyArea(p: List<P2>): Double { var a = 0.0; for (i in p.indices) { val q = p[i]; val r = p[(i + 1) % p.size]; a += q.x * r.z - r.x * q.z }; return a / 2 }
        /** dopasowanie do kątów prostych (ściana 1 wzdłuż x) – port z aplikacji webowej */
        fun rectify(pts: List<P2>): List<P2>? {
            val P = ArrayList(pts); fun axisOf(a: P2, b: P2) = if (abs(b.x - a.x) >= abs(b.z - a.z)) 'h' else 'v'
            var guard = 0
            while (guard++ < 20) { val n = P.size; if (n < 4) return null; var merged = false
                for (k in 0 until n) { if (axisOf(P[k], P[(k + 1) % n]) == axisOf(P[(k + 1) % n], P[(k + 2) % n])) { P.removeAt((k + 1) % n); merged = true; break } }
                if (!merged) break }
            val n = P.size; if (n % 2 == 1 || n < 4) return null
            val out = ArrayList(P)
            for (k in 0 until n) { val a = P[k]; val b = P[(k + 1) % n]; val k1 = (k + 1) % n
                if (axisOf(a, b) == 'h') { val z = (a.z + b.z) / 2; out[k] = P2(out[k].x, z); out[k1] = P2(out[k1].x, z) } else { val x = (a.x + b.x) / 2; out[k] = P2(x, out[k].z); out[k1] = P2(x, out[k1].z) } }
            return out
        }
    }
}
