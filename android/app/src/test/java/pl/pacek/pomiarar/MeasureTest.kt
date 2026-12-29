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

    @Test fun socketWithBasePoint() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "gniazdko"
        val near = V3(1.2, 0.0, 0.8)
        assertTrue(tapAt(m, near, wallPoint(0, 0.0, 0.0)))        // punkt bazowy w narożniku ściany 0 (bez płaszczyzn ARCore)
        assertNotNull(m.work); assertEquals(0, m.workK)
        val c = V3(1.2, 0.0, 2.5)
        assertTrue(tapAt(m, c, wallPoint(0, 1.2, 0.3), floor = false))   // gniazdko 120 cm od lewej, 30 cm od podłogi – tylko ściana robocza
        val e = m.elements.last(); assertEquals("w0", e.surf); assertEquals(120.0, e.x, 3.0); assertEquals(30.0, e.y, 3.0)
    }

    @Test fun doorBottomSnapsToFloor() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "drzwi"
        val c = V3(2.1, 0.0, 1.5)
        val p1 = wallPoint(2, 0.3, 2.05); val p2 = wallPoint(2, 1.2, 0.03)
        assertTrue(tapAt(m, c, p1, floor = false, wall = wallPlane(2, p1)))
        assertTrue(tapAt(m, c, p2, floor = true, wall = wallPlane(2, p2)))
        val e = m.elements.last(); assertEquals("w2", e.surf); assertEquals(0.0, e.y, 0.01); assertEquals(205.0, e.h, 4.0); assertEquals(90.0, e.w, 3.0)
    }

    @Test fun garbageRejected() {
        val m = Measure(); buildRoom(m); m.setMode(Mode.ELEMENTS); m.typeKey = "gniazdko"
        val c = V3(2.1, 0.0, 1.5); val p = wallPoint(0, 1.0, 0.4)
        // płaszczyzna "ściany" 3 m za prawdziwą ścianą – punkt poza obrysem → odrzucony
        val far = Plane3(V3(p.x, p.y, p.z - 3.0), V3(0.0, 0.0, 1.0))
        tapAt(m, c, p, floor = false, wall = far)
        assertTrue(m.elements.isEmpty())
    }

    @Test fun microWallsMerged() {
        val m = Measure()
        val taps = listOf(0.0 to 0.0, 1.0 to 0.0, 1.12 to 0.0, 1.12 to 0.15, 3.0 to 0.0, 3.0 to 1.2, 2.0 to 1.2, 1.85 to 1.2, 1.85 to 1.05, 0.0 to 1.2)
        val c = V3(1.5, 0.0, 0.6)
        for ((x, z) in taps) tapAt(m, c, V3(x, floorY, z))
        assertTrue(tapAt(m, c, V3(0.0, floorY, 0.0)))
        assertEquals(4, m.roomPts.size)
        assertEquals(300.0, m.wallFrame(0).len, 3.0); assertEquals(120.0, m.wallFrame(1).len, 3.0)
    }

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
    /** domknięcie ma wyrównać różnicę, nie podwoić jej */
    @Test fun closureMovesTowardLastTap() {
        val m = Measure(); for ((x, z) in room) tapAt(m, cam(), V3(x, floorY, z)); assertTrue(tapAt(m, cam(), V3(0.2, floorY, 0.0)))
        assertTrue(m.roomPts.minOf { m.fromRoom(it).hdist(V3(0.2, floorY, 0.0)) } < 0.12)
    }
    @Test fun floorEstimatorPicksRealFloor() {
        val f = FloorEstimator(); f.update(0, 0.0, listOf(-1.30 to 0.3)); f.update(900, 0.0, listOf(-1.30 to 0.3)); assertTrue(!f.ready)
        for (i in 1..20) f.update(1000L + i * 100, 0.0, listOf(-1.30 to 0.4, -1.50 to 2.0, -1.52 to 0.5, -0.75 to 1.0))
        assertTrue(f.ready); assertEquals(-1.504, f.y!!, 0.01)
    }
}
