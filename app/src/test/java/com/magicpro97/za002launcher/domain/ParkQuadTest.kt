package com.magicpro97.za002launcher.domain

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipInputStream
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.detect.QuadAdmission
import com.magicpro97.za002launcher.detect.QuadPlane
import com.magicpro97.za002launcher.detect.packI420
import com.magicpro97.za002launcher.detect.surroundBmp
import com.magicpro97.za002launcher.domain.camera.CameraMap
import javax.imageio.ImageIO

class ParkQuadTest {
    @get:Rule val temp = TemporaryFolder()
    private val park = DrivingSample("P", 0, true, 2000, 1, quadSinceMs = 1000)

    @Test fun admission() {
        assertTrue(park.quadReady(2499))
        assertFalse(park.quadReady(2500))
        assertFalse(park.quadReady(1999))
        assertFalse(park.copy(quadSinceMs = 1001).quadReady(2000))
        assertFalse(park.copy(speedKmh = 1).quadReady(2000))
        assertFalse(park.copy(gear = "R").quadReady(2000))
        assertFalse(park.copy(parkedConfirmed = false).quadReady(2000))
        assertFalse(park.copy(parkGeneration = 0).quadReady(2000))
    }

    @Test fun continuousAndOneShot() {
        val driving = DrivingLock()
        val frame = Vf3CanFrame(0, "P", true, 0, false, false, null, null, false, false,
            false, null, null, null, false, false, false, false, false, false)
        fun sample(time: Long, raw: Vf3CanFrame = frame): DrivingSample {
            driving.updateDriving(raw, frame, time)
            return driving.driving.value!!
        }
        val gate = QuadAdmission()
        for (t in 0L..800L step 200L) assertFalse(sample(t).quadReady(t))
        val start = sample(1000)
        assertTrue(start.quadReady(1000))
        fun claim(s: DrivingSample, exposure: Long, drain: Long, realtime: Boolean = true, session: Long = 1) =
            gate.claim(s, exposure * 1000000, drain * 1000000, realtime, session * 1000000)
        assertFalse(claim(start, 980, 1010))
        assertFalse(claim(start, 1005, 1010, realtime = false))
        assertFalse(claim(start, 1011, 1010))
        assertFalse(claim(start, 1005, 1010, session = 1006))
        assertFalse(claim(start, 0, 1010))
        assertTrue(claim(start, 1005, 1010))
        assertFalse(claim(start, 1005, 1010))
        assertTrue(gate.matches(start, sample(1100), 1110))
        assertFalse(gate.matches(start, sample(1600), 1600))
        for (t in 1800L..2600L step 200L) sample(t)
        assertFalse(gate.matches(start, sample(2700), 2700))
        gate.release()
        val resumed = sample(2800)
        assertFalse(claim(resumed, 2550, 2810))
        assertTrue(claim(resumed, 2800, 2810))
        gate.saved(resumed)
        gate.release()
        assertFalse(claim(resumed, 2800, 2810))
        assertFalse(sample(2900, frame.copy(speedKmh = 1)).quadReady(2900))
        for (t in 3000L..4000L step 200L) sample(t)
        val next = sample(4100)
        assertTrue(next.quadReady(4100))
        assertFalse(claim(next, 2800, 4110))
        assertTrue(claim(next, 4100, 4110))
        assertFalse(gate.matches(start, next, 4100))
    }

    @Test fun interruptedPublicationCanRetryOnce() {
        val gate = QuadAdmission()
        val store = QuadStore(temp.root) { 1800000000000L }
        fun attempt(s: DrivingSample) = gate.claim(s, s.atMs * 1000000, s.atMs * 1000000, true, 1)
        assertTrue(attempt(park))
        assertFalse(store.save(1800000000000L, "{}", ByteArray(24)) {
            gate.matches(park, park.copy(gear = "R"), 2010)
        })
        gate.release()
        assertTrue(store.files().isEmpty())
        assertFalse(attempt(park.copy(atMs = 2500)))
        assertTrue(attempt(park.copy(atMs = 3000)))
        gate.release()
        assertFalse(attempt(park.copy(atMs = 4000)))
    }

    @Test fun reserveTemporaryZipBeforeWriting() {
        val floor = 32L * 1024 * 1024
        var free = floor + 4096
        val store = QuadStore(temp.root, space = { free }) { 1800000000000L }
        fun save() = store.save(1800000000000L, "{}", ByteArray(1382400)) { true }
        assertFalse(save())
        assertTrue(temp.root.resolve("park-quad").listFiles()!!.isEmpty())
        free = floor + 2L * 1024 * 1024
        assertTrue(save())
        assertEquals(1, store.files().size)
    }

    @Test fun preserveChannelsAndRemovePadding() {
        val y = QuadPlane(byteArrayOf(1,2,3,4,0,5,6,7,8), 5, 1)
        val u = QuadPlane(byteArrayOf(9,0,10), 4, 2)
        val v = QuadPlane(byteArrayOf(11,0,12), 4, 2)
        assertArrayEquals(ByteArray(12) { (it+1).toByte() }, packI420(4,2,listOf(y,u,v)))
        assertTrue(runCatching { packI420(4,2,listOf(y,u,v.copy(bytes = byteArrayOf()))) }.isFailure)
    }

    @Test fun sameFrameSurroundAndCancellation() {
        val source = ByteArray(24) { 128.toByte() }
        repeat(16) { source[it] = (16 + (it / 8 * 2 + it % 4 / 2) * 60).toByte() }
        val original = source.copyOf()
        val map = CameraMap.from(listOf(0,1,2,3), listOf(0,0,270,90))
        var calls = 0
        assertNull(surroundBmp(source, 4, 4, map, emptyMap(), emptyMap()) { ++calls < 3 })
        val bmp = surroundBmp(source, 4, 4, map, emptyMap(), emptyMap()) { true }!!
        assertEquals(288054, bmp.size)
        val image = ImageIO.read(bmp.inputStream())
        assertEquals(266, image.width)
        assertEquals(360, image.height)
        fun gray(x: Int, y: Int) = image.getRGB(x,y) and 255
        assertEquals(0, gray(133, 20))
        assertEquals(70, gray(133, 335))
        assertEquals(140, gray(15, 200))
        assertEquals(210, gray(251, 200))
        assertTrue((0..359).any { gray(15,it) in 1..139 })
        assertArrayEquals(original, source)
    }

    @Test fun fullBundleFitsReservationAndIsRetrievable() {
        val store = QuadStore(temp.root, space = { 34L * 1024 * 1024 }) { 1800000000000L }
        val frame = ByteArray(1382400)
        val preview = ByteArray(288054)
        assertTrue(store.save(1800000000000L, "a".repeat(65536), frame, preview) { true })
        store.open(store.files().single()).use {
            assertTrue(it.channel.size() in 1735990L..1800000L)
        }
        assertTrue(runCatching {
            store.save(1800000000000L, "{}", frame, ByteArray(288055)) { true }
        }.isFailure)
        assertEquals(1, store.files().size)
    }

    @Test fun boundedAndPrivate() {
        var now = 1800000000000L
        val store = QuadStore(temp.root) { now }
        val ssh = SshDiagnostics(emptyMap(), mapOf("quad" to store), { emptyList() }, { "" }, {})
        fun read(cmd: String) = ByteArrayOutputStream().also { ssh.execute(cmd, it) }.toByteArray()
        val pixels = ByteArray(24) { it.toByte() }
        val bmp = ByteArray(288054) { it.toByte() }
        repeat(4) { now++; assertTrue(store.save(now, "{}", pixels, bmp) { true }) }
        assertEquals(3, store.files().size)
        val names = read("ls quad").decodeToString().trim().lines()
        assertEquals(3, names.size)
        val path = "quad/" + names.last()
        ZipInputStream(read("cat " + path).inputStream()).use {
            assertEquals("frame.i420", it.nextEntry.name)
            assertArrayEquals(pixels, it.readBytes())
            assertEquals("metadata.json", it.nextEntry.name)
            assertEquals("{}", it.readBytes().decodeToString())
            assertEquals("surround.bmp", it.nextEntry.name)
            assertArrayEquals(bmp, it.readBytes())
            assertNull(it.nextEntry)
        }
        now++
        assertFalse(store.save(now, "{}", pixels) { false })
        assertEquals(names, store.files())
        for (cmd in listOf("cat quad/../file", "cat quad/.pending", "cat quad/other", "tail " + path))
            assertTrue(runCatching { read(cmd) }.isFailure)
        temp.root.resolve("park-quad/" + names.first()).appendText("truncated")
        assertEquals(2, store.files().size)
        now += 86400000
        assertTrue(read("ls quad").isEmpty())
        assertTrue(runCatching { read("cat " + path) }.isFailure)
    }
}
