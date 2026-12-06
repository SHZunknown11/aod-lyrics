package dev.aodlyrics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Test drive for the directions page (started over USB, see DebugReceiver). Drives along the
 * real streets already downloaded from OpenStreetMap at a steady speed, one position a second
 * like GPS, turning at junctions now and then and announcing each turn the way Google Maps'
 * notification does. Only this app sees the fake positions; the phone's GPS is not touched.
 */
object SimDrive {
    private const val TAG = "AodLyrics"
    private const val ROUTE_M = 3000f

    @Volatile var active = false; private set
    var listener: ((Location) -> Unit)? = null

    private class Turn(val atM: Float, val text: String, val angle: Float)

    private val handler = Handler(Looper.getMainLooper())
    private var oLat = 0.0
    private var oLon = 0.0
    private var xs = FloatArray(0)
    private var ys = FloatArray(0)
    private var along = FloatArray(0) // distance from the start to each route point
    private var turns: List<Turn> = emptyList()
    private var startName = ""
    private var travelled = 0f
    private var speed = 9f // m/s, about 32 km/h

    /** Starts a drive from the street point nearest the last road download's centre. */
    private var waitingKmh = 0f
    private val roadsArrived: () -> Unit = {
        if (waitingKmh > 0f && RoadData.roads.isNotEmpty()) {
            val kmh = waitingKmh
            waitingKmh = 0f
            Log.i(TAG, "Test drive: roads arrived, " + start(kmh))
        }
    }

    fun start(speedKmh: Float = 32f): String {
        val roads = RoadData.roads
        if (roads.isEmpty()) {
            // Show the directions half so the page downloads roads around you, then drive.
            waitingKmh = speedKmh
            RoadData.addListener(roadsArrived)
            NavState.active = true
            NavState.tripEnabled = true
            NavState.key = "sim"
            NavState.title = "Test drive"
            NavState.text = "Waiting for the map"
            LyricsListenerService.engine?.onNavChanged()
            return "waiting for roads"
        }
        handler.removeCallbacks(tick)
        RoadData.removeListener(roadsArrived)
        waitingKmh = 0f
        speed = speedKmh / 3.6f
        if (!build(roads)) return "could not build a route"
        travelled = 0f
        active = true
        NavState.active = true
        NavState.tripEnabled = true
        NavState.key = "sim"
        handler.post(tick)
        return "driving ${along.last().toInt()} m with ${turns.size} turns"
    }

    fun stop() {
        val wasWaiting = waitingKmh > 0f
        waitingKmh = 0f
        RoadData.removeListener(roadsArrived)
        handler.removeCallbacks(tick)
        if (!active && !wasWaiting) return
        active = false
        NavState.end()
        LyricsListenerService.engine?.onNavChanged()
    }

    // ---- Route ---------------------------------------------------------------------------------

    private fun key(x: Float, y: Float) = (Math.round(x * 10.0) shl 32) xor (Math.round(y * 10.0) and 0xffffffffL)

    /** Tries several starting points and random routes; keeps the first one that's long enough. */
    private fun build(roads: List<Road>): Boolean {
        oLat = RoadData.originLat
        oLon = RoadData.originLon
        var bestTotal = 0f
        var keep: Triple<FloatArray, FloatArray, Pair<FloatArray, List<Turn>>>? = null
        var keepName = ""
        for (attempt in 0 until 16) {
            if (!buildOnce(roads, attempt)) continue
            val total = along.last()
            if (total > bestTotal) {
                bestTotal = total
                keep = Triple(xs, ys, along to turns)
                keepName = startName
            }
            if (total >= 900f) break
        }
        val k = keep ?: return false
        xs = k.first; ys = k.second; along = k.third.first; turns = k.third.second; startName = keepName
        Log.i(TAG, "Test drive: ${bestTotal.toInt()} m, ${turns.size} turns, from '$startName'")
        return true
    }

    private fun buildOnce(roads: List<Road>, attempt: Int): Boolean {
        // Junctions: OpenStreetMap ways share their crossing points exactly.
        val at = HashMap<Long, MutableList<Pair<Int, Int>>>()
        roads.forEachIndexed { r, road ->
            for (i in 0 until road.pts.size / 2) {
                at.getOrPut(key(road.pts[2 * i], road.pts[2 * i + 1])) { ArrayList(2) } += r to i
            }
        }
        // First try: the bigger road nearest the centre (where the phone was). Later tries:
        // a random point on a bigger road within 500 m.
        var best = Triple(-1, -1, Float.MAX_VALUE)
        val big = roads.indices.filter { roads[it].widthM >= 7f || roads[it].name.isNotEmpty() }
        if (attempt == 0) {
            // Prefer a named road for the first try, so street names show during a test.
            val named = big.filter { roads[it].name.isNotEmpty() }
            for (r in named.ifEmpty { big }) {
                val road = roads[r]
                for (i in 0 until road.pts.size / 2) {
                    val d = hypot(road.pts[2 * i], road.pts[2 * i + 1])
                    if (d < best.third) best = Triple(r, i, d)
                }
            }
        } else if (big.isNotEmpty()) {
            repeat(20) {
                val r = big.random()
                val i = Random.nextInt(roads[r].pts.size / 2)
                if (hypot(roads[r].pts[2 * i], roads[r].pts[2 * i + 1]) < 500f) { best = Triple(r, i, 0f); return@repeat }
            }
        }
        if (best.first < 0) return false
        var r = best.first
        var i = best.second
        var dir = if (i < roads[r].pts.size / 2 - 1 - i) 1 else -1
        val px = ArrayList<Float>(); val py = ArrayList<Float>(); val dist = ArrayList<Float>()
        val tl = ArrayList<Turn>()
        fun x(r: Int, i: Int) = roads[r].pts[2 * i]
        fun y(r: Int, i: Int) = roads[r].pts[2 * i + 1]
        px += x(r, i); py += y(r, i); dist += 0f
        startName = roads[r].name
        var total = 0f
        var lastTurn = 0f
        var steps = 0
        while (total < ROUTE_M && steps++ < 5000) {
            val n = roads[r].pts.size / 2
            val ni = i + dir
            val vx = x(r, i); val vy = y(r, i)
            // Possible turns at this point: other roads through it that lead somewhere.
            val options = at[key(vx, vy)].orEmpty()
                .filter { (r2, _) -> r2 != r }
                .flatMap { (r2, j) -> listOf(r2 to j + 1, r2 to j - 1).filter { it.second in 0 until roads[r2].pts.size / 2 }.map { Triple(r2, j, it.second - j) } }
            val atEnd = ni !in 0 until n
            val wantTurn = options.isNotEmpty() && (atEnd || (total - lastTurn > 180f && Random.nextFloat() < 0.3f))
            if (wantTurn && px.size >= 2) {
                val inB = bearing(px[px.size - 2], py[py.size - 2], vx, vy)
                val choices = options.map { (r2, j, d2) ->
                    val outB = bearing(vx, vy, x(r2, j + d2), y(r2, j + d2))
                    Triple(Triple(r2, j, d2), angle(outB - inB), roads[r2].name)
                }.filter { abs(it.second) < 150f }
                if (choices.isNotEmpty()) {
                    val pick = choices.random()
                    val (r2, j, d2) = pick.first
                    if (roads[r2].name != roads[r].name || abs(pick.second) > 30f) {
                        tl += Turn(total, describe(pick.second, roads[r2].name), pick.second)
                    }
                    lastTurn = total
                    r = r2; i = j; dir = d2
                    continue
                }
            }
            if (atEnd) break
            val nx = x(r, ni); val ny = y(r, ni)
            total += hypot(nx - vx, ny - vy)
            px += nx; py += ny; dist += total
            i = ni
        }
        if (total < 300f) return false
        xs = px.toFloatArray(); ys = py.toFloatArray(); along = dist.toFloatArray()
        turns = tl
        return true
    }

    private fun describe(a: Float, name: String): String {
        val onto = if (name.isNotEmpty()) " onto $name" else ""
        return when {
            abs(a) < 25f -> if (name.isNotEmpty()) "Continue onto $name" else "Continue straight"
            a > 0 && a < 60f -> "Slight right$onto"
            a < 0 && a > -60f -> "Slight left$onto"
            a > 0 -> "Turn right$onto"
            else -> "Turn left$onto"
        }
    }

    /** Compass bearing in degrees for a step in the road grid (x east, y south). */
    private fun bearing(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val b = Math.toDegrees(atan2((x2 - x1).toDouble(), (y1 - y2).toDouble())).toFloat()
        return (b + 360f) % 360f
    }

    private fun angle(d: Float): Float {
        var a = d % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    // ---- Driving -------------------------------------------------------------------------------

    private var lastTitle = ""
    private var lastText = ""

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            travelled += speed
            val end = along.last()
            if (travelled >= end) { Log.i(TAG, "Test drive: arrived"); stop(); return }
            var k = along.indexOfFirst { it > travelled }.coerceAtLeast(1)
            val f = (travelled - along[k - 1]) / (along[k] - along[k - 1])
            val x = xs[k - 1] + (xs[k] - xs[k - 1]) * f
            val y = ys[k - 1] + (ys[k] - ys[k - 1]) * f
            val loc = Location("sim").apply {
                latitude = oLat - y / RoadData.M_PER_DEG_LAT
                longitude = oLon + x / RoadData.metresPerDegLon(oLat)
                bearing = bearing(xs[k - 1], ys[k - 1], xs[k], ys[k])
                this.speed = this@SimDrive.speed
                accuracy = 4f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            listener?.invoke(loc)
            announce(end)
            handler.postDelayed(this, 1000)
        }
    }

    /** Fills NavState like Google Maps' notification: "250 m" / "Turn left onto X". */
    private fun announce(end: Float) {
        val next = turns.firstOrNull { it.atM > travelled }
        val title: String
        val text: String
        if (next != null && next.atM - travelled < 1000f) {
            val d = next.atM - travelled
            title = if (d < 30f) "Now" else "${(if (d < 300f) (d / 10).toInt() * 10 else (d / 50).toInt() * 50)} m"
            text = next.text
            arrowFor(next.angle)
        } else {
            title = if (startName.isNotEmpty()) "Continue on $startName" else "Continue straight"
            text = ""
            arrowFor(0f)
        }
        NavState.remainingM = (end - travelled).toInt()
        val eta = System.currentTimeMillis() + ((end - travelled) / speed * 1000).toLong()
        NavState.eta = "Arrive " + SimpleDateFormat("h:mm a", Locale.US).format(Date(eta))
        if (title != lastTitle || text != lastText) {
            lastTitle = title; lastText = text
            NavState.title = title
            NavState.text = text
            LyricsListenerService.engine?.onNavChanged()
        }
    }

    private var arrowAngle = Float.NaN

    /** A plain turn arrow, since a test drive has no Google Maps icon. */
    private fun arrowFor(a: Float) {
        val q = when { abs(a) < 25f -> 0f; abs(a) < 60f -> 45f * Math.signum(a); else -> 90f * Math.signum(a) }
        if (q == arrowAngle && NavState.arrow != null) return
        arrowAngle = q
        val size = 144
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 14f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        c.save()
        c.translate(size / 2f, size / 2f)
        val stem = Path().apply { moveTo(0f, 56f); lineTo(0f, 0f) }
        c.drawPath(stem, p)
        c.rotate(q)
        c.drawPath(Path().apply { moveTo(0f, 0f); lineTo(0f, -50f) }, p)
        c.drawPath(Path().apply { moveTo(-20f, -30f); lineTo(0f, -52f); lineTo(20f, -30f) }, p)
        c.restore()
        NavState.arrow = b
    }
}
