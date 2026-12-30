package pl.pacek.pomiarar

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** Symulacja pomiaru pokoju 4,2 × 3,5 m ze środka (bez chodzenia), jak w testach wersji webowej. Układ świata: y w górę, podłoga y = -1.5 (aparat w 0). */
class MeasureTest {
    private val floorY = -1.5
    private val room = listOf(0.0 to 0.0, 4.2 to 0.0, 4.2 to 3.5, 0.0 to 3.5) // (x, z) prawda w metrach, zgodnie z zegarem w układzie x-prawo z-dół
    private val H = 2.62
    private var t = 1000L
    private fun view(cam: V3, tgt: V3) = FrameInput(cam, (tgt - cam).norm())

    private fun tapAt(m: Measure, cam: V3, tgt: V3, floor: Boolean = true, wall: Plane3? = null, ceil: Boolean = false): Boolean {
        val inp = FrameInput(cam, (tgt - cam).norm(), floorY = floorY, wallHit = wall, ceilHit = if (ceil) tgt else null)
        t += 500; m.onFrame(t, inp); return m.tap(t)
    }
    private fun wallPoint(k: Int, along: Double, h: Double): V3 { val a = room[k]; val b = room[(k + 1) % 4]; val L = hypot(b.first - a.first, b.second - a.second); val ux = (b.first - a.first) / L; val uz = (b.second - a.second) / L
        return V3(a.first + ux * along, floorY + h, a.second + uz * along) }
    private fun wallPlane(k: Int, p: V3): Plane3 { val a = room[k]; val b = room[(k + 1) % 4]; val L = hypot(b.first - a.first, b.second - a.second); val ux = (b.first - a.first) / L; val uz = (b.second - a.second) / L
        return Plane3(p, V3(-uz, 0.0, ux)) } // n = u × y do środka
    private fun cam() = V3(2.1, 0.0, 1.75)

    private fun buildRoom(m: Measure) {
        for ((x, z) in room) assertTrue(tapAt(m, cam(), V3(x, floorY, z)))
        assertTrue(tapAt(m, cam(), V3(0.02, floorY, -0.01))) // domknięcie
        assertTrue(m.closed); assertEquals(4, m.roomPts.size)
    }

    @Test fun roomFromCenter() {
        val m = Measure(); buildRoom(m)
        val lens = (0 until 4).map { m.wallFrame(it).len }
        assertEquals(420.0, lens[0], 3.0); assertEquals(350.0, lens[1], 3.0); assertEquals(420.0, lens[2], 3.0); assertEquals(350.0, lens[3], 3.0)
    }

    @Test fun heightFromCeiling() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.HEIGHT)
        assertTrue(tapAt(m, cam(), V3(2.5, floorY + H, 2.0), floor = false, ceil = true))
        assertEquals(262.0, m.H!!, 1.0)
    }

    @Test fun heightTwoTaps() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.HEIGHT)
        val camNear = V3(2.1, 0.0, 0.9)
        assertTrue(tapAt(m, camNear, wallPoint(0, 2.1, 0.0)))            // baza przy ścianie
        assertNotNull(m.heightBase)
        assertTrue(tapAt(m, camNear, wallPoint(0, 2.1, H), floor = false)) // sufit nad punktem – płaszczyzna pionowa przez bazę
        assertEquals(262.0, m.H!!, 2.0)
    }

    @Test fun windowOnRealWall() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "okno"
        val c = V3(2.4, 0.0, 1.75)
        val p1 = wallPoint(1, 0.5, 0.9 + 1.4); val p2 = wallPoint(1, 1.7, 0.9)   // lewy górny, prawy dolny; ściana 1 = prawa
        assertTrue(tapAt(m, c, p1, floor = false, wall = wallPlane(1, p1)))
        assertEquals(1, m.pending.size)
        assertTrue(tapAt(m, c, p2, floor = false, wall = wallPlane(1, p2)))
        assertEquals(1, m.elements.size); val e = m.elements[0]
        assertEquals("w1", e.surf); assertEquals(50.0, e.x, 3.0); assertEquals(90.0, e.y, 3.0); assertEquals(120.0, e.w, 3.0); assertEquals(140.0, e.h, 3.0)
    }

    @Test fun socketWithoutBasePoint() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "gniazdko"
        assertTrue(tapAt(m, V3(1.2, 0.0, 2.5), wallPoint(0, 1.2, 0.3)))   // bez wykrytej ściany: sam szkielet
        val e = m.elements.last(); assertEquals("w0", e.surf); assertEquals(120.0, e.x, 3.0); assertEquals(30.0, e.y, 3.0)
    }
    /** jak na nagraniu: zaczynam od dołu drzwi, bez wykrytej ściany, na różnych ścianach po kolei */
    @Test fun doorsFromBottomOnEveryWall() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "drzwi"
        for (k in 0 until 4) { assertTrue(tapAt(m, cam(), wallPoint(k, 1.0, 0.0))); assertTrue(tapAt(m, cam(), wallPoint(k, 1.9, 2.05)))
            val e = m.elements.last(); assertEquals("w$k", e.surf); assertEquals(100.0, e.x, 3.0); assertEquals(0.0, e.y, 0.1); assertEquals(90.0, e.w, 3.0); assertEquals(205.0, e.h, 3.0) }
    }
    private fun moved(p: V3, a: Double, dx: Double, dz: Double) = V3(Math.cos(a) * p.x - Math.sin(a) * p.z + dx, p.y, Math.sin(a) * p.x + Math.cos(a) * p.z + dz)
    /** ARCore poprawia mapę (kotwice się przesuwają) – szkielet z elementami ma pojechać za nimi, bez zmiany wymiarów */
    @Test fun skeletonFollowsAnchors() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "gniazdko"; assertTrue(tapAt(m, cam(), wallPoint(0, 1.2, 0.3)))
        val before = m.roomPts.map { m.fromRoom(it) }; val dims = m.roomPts
        for (r in m.rays) { r.o = moved(r.o, 0.1, 0.5, -0.3); r.d = moved(r.d, 0.1, 0.0, 0.0) }
        t += 500; m.onFrame(t, FrameInput(cam(), V3(0.0, -1.0, 0.0), floorY = floorY))
        assertEquals(dims, m.roomPts)
        for (i in before.indices) assertTrue(m.fromRoom(m.roomPts[i]).hdist(moved(before[i], 0.1, 0.5, -0.3)) < 0.01)
    }
    /** szkielet odjechał o 50 cm i obrócił się: dwa stuknięcia ustawiają go z powrotem i zostaje tam w kolejnych klatkach */
    @Test fun alignWithTwoTaps() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "gniazdko"; assertTrue(tapAt(m, cam(), wallPoint(0, 1.2, 0.3)))
        val real = room.map { moved(V3(it.first, floorY, it.second), 0.08, 0.4, 0.3) }; val c = moved(cam(), 0.08, 0.4, 0.3)
        m.toggleAlign(); assertTrue(tapAt(m, c, real[0])); assertTrue(tapAt(m, c, real[2])); assertEquals(0, m.align)
        t += 500; m.onFrame(t, FrameInput(c, V3(0.0, -1.0, 0.0), floorY = floorY))
        for (q in real) assertTrue(m.roomPts.minOf { m.fromRoom(it).hdist(q) } < 0.05)
    }
    @Test fun noTapWhenTrackingLost() { val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.lost(); t += 500; assertTrue(!m.tap(t)); assertTrue(m.elements.isEmpty()) }

    @Test fun doorBottomSnapsToFloor() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "drzwi"
        val c = V3(2.1, 0.0, 1.5)
        val p1 = wallPoint(2, 0.3, 2.05); val p2 = wallPoint(2, 1.2, 0.03)
        assertTrue(tapAt(m, c, p1, floor = false, wall = wallPlane(2, p1)))
        assertTrue(tapAt(m, c, p2, floor = true, wall = wallPlane(2, p2)))
        val e = m.elements.last(); assertEquals("w2", e.surf); assertEquals(0.0, e.y, 0.01); assertEquals(205.0, e.h, 4.0); assertEquals(90.0, e.w, 3.0)
    }

    @Test fun bogusPlaneIgnored() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "gniazdko"
        val c = V3(2.1, 0.0, 1.5); val p = wallPoint(0, 1.0, 0.4)
        // płaszczyzna "ściany" 3 m za prawdziwą ścianą – punkt poza obrysem → pomijamy ją i mierzymy na szkielecie
        val far = Plane3(V3(p.x, p.y, p.z - 3.0), V3(0.0, 0.0, 1.0))
        tapAt(m, c, p, floor = false, wall = far)
        val e = m.elements.single(); assertEquals("w0", e.surf); assertEquals(100.0, e.x, 3.0); assertEquals(40.0, e.y, 3.0)
    }

    /** wypustki 15, 8 i 6 cm (też tuż przy narożniku 1), celowanie z błędem do 1,5 cm, pokój obrócony */
    @Test fun smallJogsKept() {
        for (d in listOf(0.15, 0.08, 0.06)) for (seed in 1..20) {
            val r = java.util.Random(seed.toLong()); val e = { (r.nextDouble() - 0.5) * 0.03 }
            val pts = listOf(0.0 to 0.0, 2.0 to 0.0, 2.0 to d, 2.3 to d, 2.3 to 0.0, 4.2 to 0.0, 4.2 to 3.5, d to 3.5, d to 0.3, 0.0 to 0.3)
            val w = pts.map { moved(V3(it.first, floorY, it.second), 0.6, 0.5, -1.0) }; val c = moved(cam(), 0.6, 0.5, -1.0)
            val m = Measure(); for ((i, q) in w.withIndex()) if (!tapAt(m, c, V3(q.x + e(), floorY, q.z + e()))) throw AssertionError("d=$d seed=$seed narożnik ${i + 1}: " + m.liveText())
            assertTrue(!m.closed); assertTrue(tapAt(m, c, w[0])); assertTrue(m.closed)
            assertEquals(10, m.roomPts.size); val err = w.maxOf { q -> m.roomPts.minOf { m.fromRoom(it).hdist(q) } }; if (err > 0.05) throw AssertionError("d=$d seed=$seed błąd $err")
        }
    }
    @Test fun pointOnSameWallRejected() { val m = Measure(); tapAt(m, cam(), V3(0.0, floorY, 0.0)); tapAt(m, cam(), V3(2.0, floorY, 0.0)); assertTrue(!tapAt(m, cam(), V3(2.2, floorY, 0.01))); assertEquals(2, m.corners.size) }

    @Test fun exportRoundTrip() {
        val m = Measure(); buildRoom(m)
        val f = m.wallFrame(0); assertEquals(0.0, m.roomPts[0].x, 0.01)
        val mx = m.roomPts.maxOf { it.x }; assertTrue(abs(mx - 420) < 3)
        // fromRoom(toRoom(p)) ≈ p
        val p = V3(1.0, floorY, 2.0); val q = m.fromRoom(m.toRoom(p)); assertEquals(p.x, q.x, 0.001); assertEquals(p.z, q.z, 0.001)
    }

    /** start z dowolnego narożnika, w obie strony, świat obrócony: szkielet musi leżeć na prawdziwych narożnikach i nie być lustrzany */
    @Test fun skeletonStaysOnCorners() {
        val base = listOf(0.0 to 0.0, 4.2 to 0.0, 4.2 to 1.9, 2.4 to 1.9, 2.4 to 3.5, 0.0 to 3.5); val c = Math.cos(0.7); val s = Math.sin(0.7)
        val w = base.map { (x, z) -> V3(c * x - s * z + 1, floorY, s * x + c * z - 2) }; val cam = V3(c * 1.2 - s * 1.2 + 1, 0.0, s * 1.2 + c * 1.2 - 2)
        for (rev in listOf(false, true)) for (st in 0 until 6) {
            var p = w.drop(st) + w.take(st); if (rev) p = listOf(p[0]) + p.drop(1).reversed()
            val m = Measure(); for (q in p) assertTrue(tapAt(m, cam, q)); assertTrue(tapAt(m, cam, p[0]))
            assertEquals(6, m.roomPts.size); assertTrue(Measure.polyArea(m.roomPts) > 0)
            for (q in w) assertTrue(m.roomPts.minOf { m.fromRoom(it).hdist(q) } < 0.03)
        }
    }
    /** podłoga na starcie zmierzona 20 cm za wysoko (jak na nagraniu) – po poprawce ARCore wszystkie narożniki wracają na miejsce */
    @Test fun floorCorrectionFixesCorners() {
        val m = Measure()
        for ((i, r) in room.withIndex()) { val q = V3(r.first, floorY, r.second); t += 500; m.onFrame(t, FrameInput(cam(), (q - cam()).norm(), floorY = if (i < 2) floorY + 0.2 else floorY)); assertTrue(m.tap(t)) }
        assertTrue(tapAt(m, cam(), V3(0.0, floorY, 0.0)))
        assertEquals(420.0, m.wallFrame(0).len, 1.0); assertEquals(350.0, m.wallFrame(1).len, 1.0)
    }
    /** rozjazd przy domknięciu (dryf 20 cm) nie może popsuć długości ścian */
    @Test fun closureKeepsLengths() {
        val m = Measure(); for ((x, z) in room) tapAt(m, cam(), V3(x, floorY, z)); assertTrue(tapAt(m, cam(), V3(0.2, floorY, 0.0)))
        for (k in 0 until 4) assertEquals(if (k % 2 == 0) 420.0 else 350.0, m.wallFrame(k).len, 3.0)
    }
    /** długi korytarz: mapa obraca się po drodze, każda okolica ma inną podłogę, na końcu 1 m rozjazdu – obrys ma zostać prostokątem 60×3 m */
    @Test fun longRoomWithDrift() {
        val m = Measure(); fun w(x: Double, z: Double, a: Double, y: Double) = V3(Math.cos(a) * x - Math.sin(a) * z, y, Math.sin(a) * x + Math.cos(a) * z)
        val c = listOf(0.0 to 0.0, 60.0 to 0.0, 60.0 to 3.0, 0.0 to 3.0, 0.0 to 0.0); val a = listOf(0.0, 0.03, 0.03, 0.06, 0.06)
        for (i in c.indices) { val y = floorY - c[i].first * 0.01; val p = w(c[i].first, c[i].second, a[i], y); val cm = w(if (c[i].first > 1) 58.0 else 2.0, 1.5, a[i], y + 1.5)
            t += 500; m.onFrame(t, FrameInput(cm, (p - cm).norm(), floorY = y)); if (i < 4) assertTrue(m.tap(t)) else assertTrue(m.closeAtTarget()) }
        assertEquals(4, m.roomPts.size); assertEquals(6000.0, m.wallFrame(0).len, 40.0); assertEquals(300.0, m.wallFrame(1).len, 15.0); assertEquals(300.0, m.wallFrame(3).len, 15.0)
    }
    @Test fun floorEstimatorPicksRealFloor() {
        val f = FloorEstimator(); f.update(0, 0.0, listOf(-1.30 to 0.3)); f.update(900, 0.0, listOf(-1.30 to 0.3)); assertTrue(!f.ready)
        for (i in 1..20) f.update(1000L + i * 100, 0.0, listOf(-1.30 to 0.4, -1.50 to 2.0, -1.52 to 0.5, -0.75 to 1.0))
        assertTrue(f.ready); assertEquals(-1.504, f.y!!, 0.01)
    }

    @Test fun columns() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); val c = V3(2.1, 0.0, 3.0)
        fun g(x: Double, z: Double) = V3(x, floorY, z)
        m.typeKey = "slup"; assertTrue(tapAt(m, c, g(1.0, 1.4))); assertTrue(tapAt(m, c, g(1.4, 1.4))); assertTrue(tapAt(m, c, g(1.4, 1.1)))
        var e = m.elements.last(); assertEquals("floor", e.surf); assertEquals(100.0, e.x, 1.5); assertEquals(110.0, e.y, 1.5); assertEquals(40.0, e.w, 1.0); assertEquals(30.0, e.h, 1.0)
        // drugi bok niewidoczny: kwadrat za widocznym bokiem; bok równoległy do osi z
        tapAt(m, c, g(3.0, 1.5)); tapAt(m, c, g(3.0, 1.8)); m.finishColumn(); e = m.elements.last(); assertEquals(300.0, e.x, 1.5); assertEquals(150.0, e.y, 1.5); assertEquals(30.0, e.w, 1.0); assertEquals(30.0, e.h, 1.0)
        // kolumna fi 36, środek (1.6, 1.2): stuknięcia w punkty styczności widziane z miejsca c
        m.typeKey = "kolumna"; val ox = 1.6; val oz = 1.2; val r = 0.18; val dx = ox - c.x; val dz = oz - c.z; val d = Math.hypot(dx, dz); val l = Math.sqrt(d * d - r * r); val al = Math.asin(r / d); val b = Math.atan2(dz, dx)
        for (s in listOf(-1, 1)) assertTrue(tapAt(m, c, g(c.x + l * Math.cos(b + s * al), c.z + l * Math.sin(b + s * al))))
        e = m.elements.last(); assertEquals(160.0, e.x, 1.5); assertEquals(120.0, e.y, 1.5); assertEquals(36.0, e.w, 0.5); assertEquals(3, m.elements.size)
    }
}
