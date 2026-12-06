package dev.aodlyrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** One road from OpenStreetMap, in metres east/north of [RoadData.originLat]/[RoadData.originLon]. */
class Road(val path: Path, val widthM: Float, val name: String, val pts: FloatArray, val major: Boolean = widthM >= 9f)

/** A named place to label: a chowk or junction, an area, or a landmark. Lower [rank] = shown first. */
class Place(val x: Float, val y: Float, val name: String, val rank: Int)

class MapData(val roads: List<Road>, val places: List<Place>)

/**
 * Roads around the phone, fetched from OpenStreetMap (Overpass API) about once per kilometre
 * travelled. Only road shapes, classes and names are downloaded: no tiles, no images.
 */
object RoadData {
    private const val TAG = "AodLyrics"
    private const val RADIUS_M = 700
    /** Fetch again once the phone is this far from the last fetch centre. */
    private const val REFETCH_M = 320.0
    private val BUILT_IN = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )
    private val CLASSES = mapOf(
        "motorway" to 16f, "trunk" to 14f, "primary" to 12f, "secondary" to 11f, "tertiary" to 10f,
        "motorway_link" to 8f, "trunk_link" to 8f, "primary_link" to 8f, "secondary_link" to 8f,
        "tertiary_link" to 8f, "unclassified" to 8f, "residential" to 7f, "living_street" to 6f,
        "road" to 7f, "service" to 5f,
    )

    @Volatile var roads: List<Road> = emptyList(); private set
    @Volatile var places: List<Place> = emptyList(); private set
    @Volatile var originLat = 0.0; private set
    @Volatile var originLon = 0.0; private set
    @Volatile private var loading = false
    private var lastAttempt = 0L
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()

    @Volatile private var needsRefresh = false
    private var retryMs = 30_000L
    private var retryLat = 0.0
    private var retryLon = 0.0
    @Volatile private var nextAttemptAt = 0L
    private val retry = Runnable { nextAttemptAt = 0L; ensureAround(retryLat, retryLon) }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private var cacheFile: java.io.File? = null

    /** Where the last download is kept, so the map appears at once next time (and offline). */
    fun init(context: Context) {
        if (cacheFile == null) cacheFile = java.io.File(context.filesDir, "roads.json")
    }

    /** Call on every location fix; downloads roads when there are none near this point. */
    fun ensureAround(lat: Double, lon: Double) {
        val near = roads.isNotEmpty() && !needsRefresh && distanceM(lat, lon, originLat, originLon) < REFETCH_M
        if (near || loading) return
        val now = SystemClock.elapsedRealtime()
        // Don't hammer the servers (or keep the phone's radio busy) when they're down: after a
        // failure wait 30 s, 1 min, 2 min... before trying again, however far you drive.
        if (now < nextAttemptAt) return
        nextAttemptAt = now + 20_000
        lastAttempt = now
        loading = true
        Thread {
            // A saved area that covers this spot first (no network, no battery for the radio),
            // then the servers.
            val saved = savedNear(lat, lon)
            val savedCovers = saved != null && distanceM(lat, lon, saved.second.first, saved.second.second) < REFETCH_M
            var fromSaved = savedCovers
            var centre = if (savedCovers) saved!!.second else lat to lon
            val result = if (savedCovers) saved!!.first else {
                runCatching { fetch(lat, lon).also { save(it.second, lat, lon) }.first }
                    .onFailure { Log.w(TAG, "Road download failed: $it") }
                    .getOrNull()
                    // Offline or servers down: a saved area that still reaches here beats nothing.
                    ?: saved?.let { fromSaved = true; centre = it.second; it.first }
            }
            main.post {
                loading = false
                if (result == null) {
                    // Servers are often busy: try again by itself, waiting longer each time
                    // (30 s, 1 min, 2 min, up to 5 min), even if no new location arrives.
                    val wait = retryMs
                    retryMs = (retryMs * 2).coerceAtMost(300_000L)
                    nextAttemptAt = SystemClock.elapsedRealtime() + wait
                    main.removeCallbacks(retry)
                    retryLat = lat; retryLon = lon
                    main.postDelayed(retry, wait)
                    Log.i(TAG, "Roads: retrying in ${wait / 1000} s")
                    return@post
                }
                if (!fromSaved) { needsRefresh = false; retryMs = 30_000L }
                else if (distanceM(lat, lon, centre.first, centre.second) >= REFETCH_M) {
                    // Fell back to a saved area because the download failed: back off too.
                    nextAttemptAt = SystemClock.elapsedRealtime() + retryMs
                    retryMs = (retryMs * 2).coerceAtMost(300_000L)
                }
                originLat = centre.first
                originLon = centre.second
                roads = result.roads
                places = result.places
                Log.i(TAG, "Roads: ${result.roads.size} roads, ${result.places.size} places (${if (fromSaved) "saved" else "downloaded"})")
                listeners.toList().forEach { it() }
            }
        }.start()
    }

    // ---- Saved areas -------------------------------------------------------------------------
    //
    // Every download is kept as one file per area (up to 30, newest kept), named by its centre.
    // Roads you drive often then never need the network again.

    private const val MAX_SAVED = 30

    private fun savedDir(): java.io.File? = cacheFile?.let { java.io.File(it.parentFile, "roads").apply { mkdirs() } }

    /** The saved area whose centre is nearest, if you're well inside it. */
    private fun savedNear(lat: Double, lon: Double): Pair<MapData, Pair<Double, Double>>? {
        val dir = savedDir() ?: return null
        // The old single file from earlier versions joins the others.
        cacheFile?.takeIf { it.exists() }?.let { old ->
            runCatching {
                val o = JSONObject(old.readText())
                if (o.optInt("v", 1) >= 2) save(o.getString("body"), o.getDouble("lat"), o.getDouble("lon"))
            }
            old.delete()
        }
        var best: java.io.File? = null; var bestD = (RADIUS_M - 200).toDouble()
        var bLat = 0.0; var bLon = 0.0
        for (f in dir.listFiles().orEmpty()) {
            val parts = f.name.removeSuffix(".json").split('_')
            val cLat = parts.getOrNull(0)?.toDoubleOrNull() ?: continue
            val cLon = parts.getOrNull(1)?.toDoubleOrNull() ?: continue
            val d = distanceM(lat, lon, cLat, cLon)
            if (d < bestD) { bestD = d; best = f; bLat = cLat; bLon = cLon }
        }
        val f = best ?: return null
        return runCatching {
            val data = parse(f.readText(), bLat, bLon)
            f.setLastModified(System.currentTimeMillis()) // recently used: keep it
            data to (bLat to bLon)
        }.getOrNull()
    }

    private fun save(body: String, lat: Double, lon: Double) {
        val dir = savedDir() ?: return
        runCatching {
            java.io.File(dir, String.format(java.util.Locale.US, "%.5f_%.5f.json", lat, lon)).writeText(body)
            dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(MAX_SAVED).forEach { it.delete() }
        }
    }

    /** Returns the roads and the raw server answer (for the cache). */
    private fun fetch(lat: Double, lon: Double): Pair<MapData, String> {
        val types = CLASSES.keys.joinToString("|")
        val a = "(around:$RADIUS_M,$lat,$lon)"
        // Just the roads: the part the map can't do without, and a light request for the server.
        val roadsQuery = "[out:json][timeout:20];way$a[\"highway\"~\"^($types)$\"];out tags geom qt;"
        val roads = request(roadsQuery)
        // Then named places worth reading on the road (chowks and junctions, areas, landmarks),
        // as their centre points only. Optional: the map works without them.
        val placesQuery = "[out:json][timeout:15];(" +
            "nw$a[\"name\"][\"junction\"];" +
            "node$a[\"name\"][\"highway\"=\"traffic_signals\"];" +
            "node$a[\"name\"][\"place\"~\"^(square|neighbourhood|suburb|quarter|village|hamlet|locality)$\"];" +
            "nw$a[\"name\"][\"amenity\"~\"^(fuel|hospital|school|college|university|place_of_worship|police|bus_station|marketplace)$\"];" +
            "nw$a[\"name\"][\"shop\"=\"mall\"];" +
            ");out tags center qt;"
        val places = runCatching { request(placesQuery) }.getOrNull()
        // Saved as one answer: the roads' elements followed by the places'.
        val body = if (places == null) roads else {
            val r = JSONObject(roads); val p = JSONObject(places)
            val els = r.getJSONArray("elements")
            p.optJSONArray("elements")?.let { pe -> for (i in 0 until pe.length()) els.put(pe.get(i)) }
            r.toString()
        }
        return parse(body, lat, lon) to body
    }

    private fun request(query: String): String {
        var lastError: Exception? = null
        // Servers chosen in the dashboard come first; the built-in ones remain as a fallback.
        val servers = (RemoteConfig.overpassServers + BUILT_IN).distinct()
        for (server in servers) {
            try {
                val res = Http.request(
                    server, method = "POST", body = "data=" + Http.enc(query),
                    headers = mapOf(
                        "Content-Type" to "application/x-www-form-urlencoded",
                        "User-Agent" to "AodLyrics (personal lock-screen map)",
                    ),
                    readTimeoutMs = 30_000, // the server can take a while to answer
                )
                if (res.code == 200 && res.body.trimStart().startsWith("{")) return res.body
                lastError = Exception("HTTP ${res.code}: ${res.body.take(120).replace('\n', ' ')}")
            } catch (e: Exception) {
                lastError = e
            }
            Log.w(TAG, "Roads: $server failed: $lastError")
            Telemetry.track("api_error", org.json.JSONObject().put("what", "overpass").put("server", server.substringAfter("://").substringBefore('/')))
        }
        throw lastError ?: Exception("no server")
    }

    private fun parse(json: String, lat0: Double, lon0: Double): MapData {
        val els = JSONObject(json).optJSONArray("elements") ?: return MapData(emptyList(), emptyList())
        val kx = metresPerDegLon(lat0)
        // Points used by more than one road (junctions) must survive simplifying.
        val uses = HashMap<Long, Int>()
        fun ptKey(la: Double, lo: Double) = (Math.round(la * 1e7) shl 32) xor (Math.round(lo * 1e7) and 0xffffffffL)
        for (i in 0 until els.length()) {
            val g = els.getJSONObject(i).optJSONArray("geometry") ?: continue
            for (j in 0 until g.length()) { val q = g.getJSONObject(j); uses.merge(ptKey(q.getDouble("lat"), q.getDouble("lon")), 1, Int::plus) }
        }
        val out = ArrayList<Road>(els.length())
        val places = ArrayList<Place>()
        for (i in 0 until els.length()) {
            val el = els.getJSONObject(i)
            val tags = el.optJSONObject("tags")
            val width = CLASSES[tags?.optString("highway")]
            if (width == null || el.optString("type") != "way") {
                // A place: a node's own point, or the middle of a way's outline.
                val name = tags?.optString("name").orEmpty()
                if (name.isEmpty()) continue
                var la = el.optDouble("lat", Double.NaN); var lo = el.optDouble("lon", Double.NaN)
                el.optJSONObject("center")?.let { c -> la = c.optDouble("lat", la); lo = c.optDouble("lon", lo) }
                el.optJSONArray("geometry")?.let { g ->
                    if (g.length() > 0) {
                        var sa = 0.0; var so = 0.0
                        for (j in 0 until g.length()) { sa += g.getJSONObject(j).getDouble("lat"); so += g.getJSONObject(j).getDouble("lon") }
                        la = sa / g.length(); lo = so / g.length()
                    }
                }
                if (la.isNaN()) continue
                val rank = when {
                    tags?.has("junction") == true || tags?.optString("place") == "square" -> 0
                    tags?.has("highway") == true -> 1
                    tags?.has("amenity") == true || tags?.has("shop") == true -> 2
                    else -> 3
                }
                places += Place(((lo - lon0) * kx).toFloat(), (-(la - lat0) * M_PER_DEG_LAT).toFloat(), name, rank)
                continue
            }
            val geom = el.optJSONArray("geometry") ?: continue
            if (geom.length() < 2) continue
            // Real width where the map says how many lanes; one side of a divided road (one-way)
            // is about half as wide as the whole road.
            val lanes = tags?.optString("lanes")?.toIntOrNull()
            val oneway = tags?.optString("oneway") == "yes" || tags?.optString("junction") == "roundabout"
            val roadWidth = when {
                lanes != null && lanes in 1..8 -> lanes * 3.4f + 1.2f
                oneway && width >= 9f -> width * 0.6f
                else -> width
            }
            val raw = FloatArray(geom.length() * 2)
            for (j in 0 until geom.length()) {
                val p = geom.getJSONObject(j)
                raw[2 * j] = ((p.getDouble("lon") - lon0) * kx).toFloat()
                raw[2 * j + 1] = (-(p.getDouble("lat") - lat0) * M_PER_DEG_LAT).toFloat()
            }
            // Fewer points (curves kept within 0.8 m): less to shape and draw, same look.
            val pts = simplify(raw, 0.8f) { j ->
                val q = geom.getJSONObject(j)
                (uses[ptKey(q.getDouble("lat"), q.getDouble("lon"))] ?: 0) > 1
            }
            val path = Path()
            for (j in 0 until pts.size / 2) {
                if (j == 0) path.moveTo(pts[0], pts[1]) else path.lineTo(pts[2 * j], pts[2 * j + 1])
            }
            val name = tags?.optString("name").orEmpty().ifEmpty { tags?.optString("ref").orEmpty() }
            out += Road(path, maxOf(roadWidth, if (width > 5.5f) 6f else width), name, pts, major = width >= 9f)
        }
        return MapData(out, places)
    }

    /** Douglas-Peucker: drops points that lie within [tol] metres of the line through their neighbours. Keeps both ends. */
    fun simplify(p: FloatArray, tol: Float, mustKeep: (Int) -> Boolean = { false }): FloatArray {
        val n = p.size / 2
        if (n <= 2) return p
        val keep = BooleanArray(n) { mustKeep(it) }; keep[0] = true; keep[n - 1] = true
        val stack = ArrayDeque<IntArray>(); stack.addLast(intArrayOf(0, n - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast().let { it[0] to it[1] }
            var far = -1; var farD = tol
            // A point that must stay (a junction) splits the stretch, whatever its distance.
            for (i in a + 1 until b) if (keep[i] && mustKeep(i)) { far = i; farD = Float.MAX_VALUE; break }
            if (far >= 0) { stack.addLast(intArrayOf(a, far)); stack.addLast(intArrayOf(far, b)); continue }
            val ax = p[2 * a]; val ay = p[2 * a + 1]; val bx = p[2 * b]; val by = p[2 * b + 1]
            val dx = bx - ax; val dy = by - ay; val len = sqrt(dx * dx + dy * dy)
            for (i in a + 1 until b) {
                val d = if (len < 1e-3f) sqrt((p[2 * i] - ax) * (p[2 * i] - ax) + (p[2 * i + 1] - ay) * (p[2 * i + 1] - ay))
                        else abs((p[2 * i] - ax) * dy - (p[2 * i + 1] - ay) * dx) / len
                if (d > farD) { farD = d; far = i }
            }
            if (far >= 0) { keep[far] = true; stack.addLast(intArrayOf(a, far)); stack.addLast(intArrayOf(far, b)) }
        }
        val out = FloatArray(keep.count { it } * 2)
        var k = 0
        for (i in 0 until n) if (keep[i]) { out[k++] = p[2 * i]; out[k++] = p[2 * i + 1] }
        return out
    }

    const val M_PER_DEG_LAT = 110_574.0
    fun metresPerDegLon(lat: Double) = 111_320.0 * cos(Math.toRadians(lat))

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dx = (lon1 - lon2) * metresPerDegLon((lat1 + lat2) / 2)
        val dy = (lat1 - lat2) * M_PER_DEG_LAT
        return sqrt(dx * dx + dy * dy)
    }
}

/**
 * The roads around you as outlines only, seen from behind and above like a driving view: the
 * road ahead runs up the screen and narrows into the distance. Grey edges on black for every
 * street; the way to go (your road up to the next turn, then the street the turn takes) in
 * white; a ring where you turn; your position as an outlined arrow near the bottom.
 * Drawn into its own layer and redrawn only when you have moved a few metres or turned.
 */
class RoadMapView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val edgePx = 1.4f * density
    /** Logs route guesses and frame times; off unless switched on over USB. */
    private val DEBUG get() = logFrames

    private var lat = Double.NaN
    private var lon = Double.NaN
    private var bearing = 0f
    private var street = ""
    private var drawnLat = Double.NaN
    private var drawnLon = Double.NaN
    private var drawnBearing = 0f
    private var lastDrawAt = 0L

    /** Metres of road visible ahead of you (worked out from [acrossM] and the tilt each frame). */
    private var aheadM = 160f
    /** Metres across the screen at your position. */
    private var acrossM = 40f
    /** Your speed for the speedometer, or -1 before the first fix. */
    private var speedKmh = -1
    /** Distance to the next turn in metres, or -1 if unknown. */
    private var turnM = -1f
    /** Direction of the next turn in degrees (-90 left, +90 right, 0 straight), or NaN if unknown. */
    private var turnAngle = Float.NaN

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(outline).apply { color = Color.BLACK }
    private val markerPath = Path()
    private val markerLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val markerBlack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val arrowPath = Path()
    private val full = android.graphics.Matrix()
    private val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val lineStroker = Paint().apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.BEVEL
    }
    private val strokeOut = Path()

    /**
     * Draws a thick line as a filled shape worked out here, flat, before the tilt. Letting the
     * graphics side stroke a line under a perspective tilt is many times more work.
     */
    private fun fillStroke(canvas: Canvas, src: Path, width: Float, paint: Paint) {
        lineStroker.strokeWidth = width
        strokeOut.reset()
        lineStroker.getFillPath(src, strokeOut)
        canvas.drawPath(strokeOut, paint)
    }
    private val tmpPath = Path()
    private val speedNum = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Fonts.weight(700)
        fontFeatureSettings = "tnum"
    }
    private val speedUnit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255)
        textAlign = Paint.Align.CENTER
    }

    /** Speedometer: an outlined circle, bottom left, with your speed from the GPS. */
    private fun drawSpeed(canvas: Canvas) {
        if (speedKmh < 0) return
        val r = 24f * density
        val x = r + 6f * density
        val y = height - r - 6f * density
        canvas.drawCircle(x, y, r, markerBlack)
        canvas.drawCircle(x, y, r, markerLine)
        speedNum.textSize = 19f * resources.displayMetrics.scaledDensity
        speedUnit.textSize = 9f * resources.displayMetrics.scaledDensity
        canvas.drawText(speedKmh.toString(), x, y + 4f * density, speedNum)
        canvas.drawText("km/h", x, y + 15f * density, speedUnit)
    }
    private val fade = Paint()
    private val routePath = Path()

    private val roadsChanged: () -> Unit = { invalidate() }

    init {
        // Draw the map into its own layer: the lyric glide below then reuses the finished picture
        // instead of drawing every road again on each of its frames.
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        RoadData.addListener(roadsChanged)
    }

    override fun onDetachedFromWindow() {
        RoadData.removeListener(roadsChanged)
        super.onDetachedFromWindow()
    }

    fun hasLocation() = !lat.isNaN()

    /** The next step from Google Maps: distance, turn direction and the street it names. */
    fun setTurn(distanceM: Float, angle: Float, streetName: String) {
        val n = normalizeStreet(streetName)
        val changed = abs(distanceM - turnM) >= 5f || (distanceM < 0) != (turnM < 0) ||
            !(angle == turnAngle || (angle.isNaN() && turnAngle.isNaN())) || n != street
        turnM = distanceM; turnAngle = angle; street = n; streetRaw = streetName
        if (changed) invalidate()
    }

    fun setLocation(newLat: Double, newLon: Double, newBearing: Float?, speedMps: Float = 0f) {
        lat = newLat
        lon = newLon
        if (newBearing != null) bearing = newBearing
        // How wide a slice of the world the screen shows at your position: ~40 m in town, up to
        // ~80 m on a highway (zooming out as you speed up so turns come into view in time).
        val across = (40f + speedMps * 1.6f).coerceIn(40f, 80f)
        if (abs(across - acrossM) > 4f) acrossM = across
        val kmh = if (speedMps.isNaN()) -1 else (speedMps * 3.6f).roundToInt()
        if (kmh != speedKmh) { speedKmh = kmh; invalidate() }
        RoadData.ensureAround(lat, lon)
        // Skip the redraw for GPS jitter: under 3 m and under 4 degrees changes nothing visible.
        val dist = if (drawnLat.isNaN()) Double.MAX_VALUE else RoadData.distanceM(lat, lon, drawnLat, drawnLon)
        val turned = abs(angleDiff(bearing, drawnBearing)) > 4f
        // Going straight with no turn coming up: every 2 s is enough (the picture barely changes).
        // Near a turn, turning, or after a jump: every fix.
        val calm = !turned && dist < 40.0 && (turnM < 0f || turnM > 200f)
        val due = android.os.SystemClock.uptimeMillis() - lastDrawAt >= (if (calm) 1900L else 0L)
        if ((dist > 3.0 || turned) && due) invalidate()
    }

    // ---- Perspective -------------------------------------------------------------------------
    //
    // The map is drawn flat ("top-down", heading up) on a virtual sheet twice as tall as the view,
    // and that sheet is tilted away from you with one perspective matrix: its far edge shrinks
    // towards a horizon near the top, its near edge spreads past the sides of the view.

    private val persp = android.graphics.Matrix()
    private var perspFor = 0L

    private fun sheetHeight() = height * 2f
    private fun userY() = sheetHeight() * 0.97f

    private fun updatePerspective() {
        val key = (width.toLong() shl 32) or height.toLong()
        if (key == perspFor) return
        perspFor = key
        val w = width.toFloat(); val h = height.toFloat(); val hv = sheetHeight()
        val src = floatArrayOf(0f, 0f, w, 0f, w, hv, 0f, hv)
        val dst = floatArrayOf(
            w * 0.5f - w * 0.14f, h * 0.03f, w * 0.5f + w * 0.14f, h * 0.03f, // far edge: narrow, high
            w * 0.5f + w * 1.3f, h * 1.0f, w * 0.5f - w * 1.3f, h * 1.0f,     // near edge: very wide (a low, driver's-eye tilt); you sit ~78% down
        )
        persp.setPolyToPoly(src, 0, dst, 0, 4)
        fade.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.22f, Color.BLACK, Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (lat.isNaN() || width == 0) return
        val t0 = System.nanoTime()
        lastDrawAt = android.os.SystemClock.uptimeMillis()
        val roads = RoadData.roads
        drawnLat = lat; drawnLon = lon; drawnBearing = bearing
        updatePerspective()

        val w = width.toFloat()
        val hv = sheetHeight()
        val uyScreen = userY()
        // Sheet pixels per metre, so that the screen is [acrossM] wide at your position whatever
        // the size of the map (half the screen with lyrics, all of it without).
        val m1 = floatArrayOf(w / 2f, uyScreen, w / 2f + 100f, uyScreen)
        persp.mapPoints(m1)
        val mag = (m1[2] - m1[0]) / 100f // how much the tilt widens things at your position
        val scale = (w / acrossM) / mag
        aheadM = uyScreen / scale
        // Your position in the road data's metre grid.
        val ux = ((lon - RoadData.originLon) * RoadData.metresPerDegLon(RoadData.originLat)).toFloat()
        val uy = (-(lat - RoadData.originLat) * RoadData.M_PER_DEG_LAT).toFloat()

        if (roads.isNotEmpty()) {
            val route = routeAhead(roads, ux, uy)
            val edgeM = edgePx / scale
            val cs = chunksFor(roads, edgeM)
            // Only the squares of map that can be on screen (the view reaches ~aheadM ahead).
            val reach = aheadM * 1.3f
            flat.reset()
            flat.preTranslate(w / 2f, uyScreen); flat.preRotate(-bearing); flat.preScale(scale, scale); flat.preTranslate(-ux, -uy)
            val visible = cs.filter { inView(it) }
            val mode = debugMode
            edgeFill.isAntiAlias = mode != 2; blackFill.isAntiAlias = mode != 2
            if (mode == 3) {
                // Project the road shapes ourselves, then draw them flat.
                full.set(persp)
                full.preTranslate(w / 2f, uyScreen); full.preRotate(-bearing); full.preScale(scale, scale); full.preTranslate(-ux, -uy)
                for (c in visible) { tmpPath.set(c.outline); tmpPath.transform(full); canvas.drawPath(tmpPath, edgeFill) }
                for (c in visible) { tmpPath.set(c.minor); tmpPath.transform(full); canvas.drawPath(tmpPath, minorFill) }
                for (c in visible) { tmpPath.set(c.inner); tmpPath.transform(full); canvas.drawPath(tmpPath, blackFill) }
            }
            canvas.save()
            canvas.concat(persp)
            if (mode != 1) canvas.clipRect(0f, 0f, w, hv)
            canvas.translate(w / 2f, uyScreen)
            canvas.rotate(-bearing)
            canvas.scale(scale, scale)
            canvas.translate(-ux, -uy)
            if (mode != 3) {
                // Every road as a slightly wider band (main roads grey, lanes faint), the road you're
                // on in white, then black over all the middles: only edges stay, and side streets
                // keep their openings where they meet your road.
                for (c in visible) canvas.drawPath(c.outline, edgeFill)
                for (c in visible) canvas.drawPath(c.minor, minorFill)
                if (route != null) {
                    // Your road up to the turn, then the street you turn into, each at its own width.
                    fillStroke(canvas, bandPath, route.second + 2 * edgeM * 1.4f, whiteFill)
                    if (!branchBand.isEmpty) fillStroke(canvas, branchBand, branchWidth + 2 * edgeM * 1.4f, whiteFill)
                }
                for (c in visible) canvas.drawPath(c.inner, blackFill)
                if (route != null) {
                    // Black down the middle of your route too, in case it runs over a piece of
                    // road that isn't drawn (a short link or service lane).
                    fillStroke(canvas, bandPath, route.second, blackFill)
                    if (!branchBand.isEmpty) fillStroke(canvas, branchBand, branchWidth, blackFill)
                }
            }
            // The way to go: one thin white line down the middle of the road, into the turn,
            // ending in an open arrowhead.
            if (route != null) {
                val lineW = 2.6f * density / scale
                fillStroke(canvas, route.first, lineW, whiteFill)
                routeTip?.let { t ->
                    val dx = t[2] - t[0]; val dy = t[3] - t[1]
                    val len = sqrt(dx * dx + dy * dy)
                    if (len > 0.01f) {
                        val ux2 = dx / len; val uy2 = dy / len
                        val back = 6f; val side = 4f
                        arrowPath.reset()
                        arrowPath.moveTo(t[2] - ux2 * back - uy2 * side, t[3] - uy2 * back + ux2 * side)
                        arrowPath.lineTo(t[2], t[3])
                        arrowPath.lineTo(t[2] - ux2 * back + uy2 * side, t[3] - uy2 * back - ux2 * side)
                        fillStroke(canvas, arrowPath, lineW, whiteFill)
                    }
                }
            }
            canvas.restore()
            // Let the far distance melt into black instead of ending at a hard line.
            canvas.drawRect(0f, 0f, w, height * 0.22f, fade)
        }

        // You: a plain white arrow pointing up (the way you're heading), not tilted.
        val pt = floatArrayOf(w / 2f, uyScreen)
        persp.mapPoints(pt)
        val cx = pt[0]; val cy = pt[1]
        // You: an outlined arrow in an outlined circle, black inside so road lines don't show through.
        val s = 9f * density
        canvas.drawCircle(cx, cy, 20f * density, markerBlack)
        canvas.drawCircle(cx, cy, 20f * density, markerLine)
        markerPath.reset()
        markerPath.moveTo(cx, cy - s)
        markerPath.lineTo(cx + s * 0.72f, cy + s * 0.75f)
        markerPath.lineTo(cx, cy + s * 0.32f)
        markerPath.lineTo(cx - s * 0.72f, cy + s * 0.75f)
        markerPath.close()
        canvas.drawPath(markerPath, markerLine)

        drawSpeed(canvas)

        if (roads.isNotEmpty()) drawLabels(canvas, roads, ux, uy, scale, cx, cy)
        if (DEBUG) Log.i("AodLyrics", "Map frame: ${(System.nanoTime() - t0) / 100_000 / 10f} ms, places=${RoadData.places.size}")
    }

    // ---- Names ---------------------------------------------------------------------------------
    //
    // Street and place names are written flat (not tilted), at the spot where they'd sit on the
    // map, smaller further away, each with a thin black outline so it reads over the road lines.
    // At most ~10, nearest and most useful first, never overlapping.

    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT }
    private val labelHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
        typeface = android.graphics.Typeface.DEFAULT
    }
    private val flat = android.graphics.Matrix()
    private val taken = ArrayList<android.graphics.RectF>()
    private val sp = resources.displayMetrics.scaledDensity

    /** Sheet position (before the tilt) of a map point, or null if it's outside the view. */
    private fun toSheet(x: Float, y: Float, out: FloatArray): Boolean {
        out[0] = x; out[1] = y
        flat.mapPoints(out)
        return out[0] in 0f..width.toFloat() && out[1] in 0f..sheetHeight()
    }

    private fun drawLabels(canvas: Canvas, roads: List<Road>, ux: Float, uy: Float, scale: Float, mx: Float, my: Float) {
        val w = width.toFloat(); val hv = sheetHeight()
        flat.reset()
        flat.preTranslate(w / 2f, userY())
        flat.preRotate(-bearing)
        flat.preScale(scale, scale)
        flat.preTranslate(-ux, -uy)
        taken.clear()
        // Keep clear of your arrow.
        taken += android.graphics.RectF(mx - 14 * density, my - 14 * density, mx + 14 * density, my + 14 * density)
        val q = FloatArray(2)
        var count = 0

        val q2 = FloatArray(2)
        val rot = android.graphics.Matrix()

        /**
         * Writes [text] at map point x,y. With a road direction (dx,dy) it's written along the
         * road, turned to follow it on screen (and kept the right way up); otherwise flat.
         */
        fun place(x: Float, y: Float, text: String, color: Int, sizeSp: Float, bold: Boolean, center: Boolean, dx: Float = 0f, dy: Float = 0f): Boolean {
            if (text.isBlank() || count >= 10 || !toSheet(x, y, q)) return false
            val depth = q[1] / hv // 0 far .. 1 near
            if (depth < 0.18f) return false // too close to the horizon to read
            var angle = 0f
            if (dx != 0f || dy != 0f) {
                toSheet(x + dx * 10f, y + dy * 10f, q2)
                persp.mapPoints(q2)
            }
            persp.mapPoints(q)
            if (dx != 0f || dy != 0f) {
                angle = Math.toDegrees(kotlin.math.atan2((q2[1] - q[1]).toDouble(), (q2[0] - q[0]).toDouble())).toFloat()
                if (angle > 90f) angle -= 180f
                if (angle < -90f) angle += 180f
            }
            val size = sizeSp * sp * (0.7f + 0.3f * depth)
            labelText.textSize = size; labelHalo.textSize = size
            labelText.isFakeBoldText = bold
            val tw = labelText.measureText(text)
            val along = dx != 0f || dy != 0f
            val left = if (center || along) q[0] - tw / 2 else q[0] + 6 * density
            val base = if (along) q[1] + size * 0.35f else q[1] // centred on the road line
            val r = android.graphics.RectF(left - 3, base - size, left + tw + 3, base + size * 0.3f)
            if (angle != 0f) { rot.setRotate(angle, q[0], q[1]); rot.mapRect(r) }
            if (r.left < 0 || r.right > w || r.top < height * 0.06f || r.bottom > height * 0.92f) return false
            if (taken.any { android.graphics.RectF.intersects(it, r) }) return false
            taken += r
            canvas.save()
            if (angle != 0f) canvas.rotate(angle, q[0], q[1])
            // A black plate behind the name (cheap) instead of an outlined halo (drawn as shapes).
            canvas.drawRect(left - 3 * density, base - size * 0.95f, left + tw + 3 * density, base + size * 0.28f, markerBlack)
            labelText.color = color
            labelText.alpha = (Color.alpha(color) * (0.55f + 0.45f * depth)).toInt()
            canvas.drawText(text, left, base, labelText)
            canvas.restore()
            count++
            return true
        }

        // 1. The street you turn onto, in white, along it a little way in.
        turnLabel?.let { (name, p) ->
            val d = directionAt(roads, p[0], p[1])
            place(p[0], p[1], name, Color.WHITE, 14f, true, false, d[0], d[1])
        }
        // 2. The road you're on, along it just ahead of you.
        currentRoad?.let { r ->
            if (r.name.isNotEmpty()) labelAlong(r, ux, uy, 35f)?.let { p ->
                val d = directionAt(roads, p[0], p[1])
                // Beside the route line, on the right half of the road, not on top of it.
                val sx = -d[1]; val sy = d[0]
                val sign = if (sx * cos(Math.toRadians(bearing.toDouble())).toFloat() + sy * sin(Math.toRadians(bearing.toDouble())).toFloat() >= 0) 1f else -1f
                val off = r.widthM * 0.28f * sign
                place(p[0] + sx * off, p[1] + sy * off, r.name, Color.argb(220, 255, 255, 255), 12.5f, false, true, d[0], d[1])
            }
        }
        // 3. Chowks, junctions and signals, then other named places, nearest first.
        val near = RoadData.places.filter { abs(it.x - ux) < aheadM && abs(it.y - uy) < aheadM }
            .sortedWith(compareBy({ it.rank }, { (it.x - ux) * (it.x - ux) + (it.y - uy) * (it.y - uy) }))
        for (pl in near) {
            if (count >= 10) break
            val c = if (pl.rank <= 1) Color.argb(230, 255, 255, 255) else Color.argb(170, 255, 255, 255)
            place(pl.x, pl.y, pl.name, c, if (pl.rank <= 1) 13f else 12f, false, true)
        }
        // 4. Other street names, each once, at their point nearest the middle of the view ahead.
        val seen = HashSet<String>()
        turnLabel?.let { seen += normalizeStreet(it.first) }
        currentRoad?.let { seen += normalizeStreet(it.name) }
        val tx = ux + sin(Math.toRadians(bearing.toDouble())).toFloat() * aheadM * 0.35f
        val ty = uy - cos(Math.toRadians(bearing.toDouble())).toFloat() * aheadM * 0.35f
        val named = roads.filter { it.name.isNotEmpty() }
            .map { r -> r to nearestPoint(r, tx, ty) }
            .sortedBy { (_, p) -> (p[0] - tx) * (p[0] - tx) + (p[1] - ty) * (p[1] - ty) }
        for ((r, p) in named) {
            if (count >= 10) break
            if (!seen.add(normalizeStreet(r.name))) continue
            val d = directionAt(roads, p[0], p[1])
            place(p[0], p[1], r.name, Color.argb(170, 255, 255, 255), 12f, false, true, d[0], d[1])
        }
    }

    /** Unit direction of the road segment nearest x,y. */
    private fun directionAt(roads: List<Road>, x: Float, y: Float): FloatArray {
        var best = Float.MAX_VALUE; var dx = 0f; var dy = -1f
        for (road in roads) {
            val p = road.pts
            for (k in 0 until p.size / 2 - 1) {
                val d = segDistance(x, y, p[2 * k], p[2 * k + 1], p[2 * k + 2], p[2 * k + 3])
                if (d < best) {
                    best = d
                    val sx = p[2 * k + 2] - p[2 * k]; val sy = p[2 * k + 3] - p[2 * k + 1]
                    val l = sqrt(sx * sx + sy * sy)
                    if (l > 0f) { dx = sx / l; dy = sy / l }
                }
            }
        }
        return floatArrayOf(dx, dy)
    }

    private fun nearestPoint(r: Road, x: Float, y: Float): FloatArray {
        var best = 0; var bd = Float.MAX_VALUE
        for (i in 0 until r.pts.size / 2) {
            val d = (r.pts[2 * i] - x) * (r.pts[2 * i] - x) + (r.pts[2 * i + 1] - y) * (r.pts[2 * i + 1] - y)
            if (d < bd) { bd = d; best = i }
        }
        return floatArrayOf(r.pts[2 * best], r.pts[2 * best + 1])
    }

    /** A point [ahead] metres along road [r] from its point nearest you, in your direction. */
    private fun labelAlong(r: Road, ux: Float, uy: Float, ahead: Float): FloatArray? {
        val p = r.pts; val n = p.size / 2
        if (n < 2) return null
        var k = 0; var bd = Float.MAX_VALUE
        for (i in 0 until n) {
            val d = (p[2 * i] - ux) * (p[2 * i] - ux) + (p[2 * i + 1] - uy) * (p[2 * i + 1] - uy)
            if (d < bd) { bd = d; k = i }
        }
        val hx = sin(Math.toRadians(bearing.toDouble())).toFloat()
        val hy = -cos(Math.toRadians(bearing.toDouble())).toFloat()
        val dir = if (k + 1 < n && (p[2 * k + 2] - p[2 * k]) * hx + (p[2 * k + 3] - p[2 * k + 1]) * hy >= 0) 1 else -1
        var x = p[2 * k]; var y = p[2 * k + 1]; var left = ahead
        var i = k + dir
        while (i in 0 until n) {
            val nx = p[2 * i]; val ny = p[2 * i + 1]
            val seg = sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y))
            if (seg >= left) { val f = left / seg; return floatArrayOf(x + (nx - x) * f, y + (ny - y) * f) }
            left -= seg; x = nx; y = ny; i += dir
        }
        return floatArrayOf(x, y)
    }

    // ---- Roads, pre-drawn in squares -------------------------------------------------------------
    //
    // Turning a thick line into its outline is the costly part of drawing under perspective, so
    // it's done once per road download (and per zoom step): each road's grey band and black
    // middle become plain filled shapes, merged per 300 m square of map. A frame then only fills
    // the squares near you.

    /** A square of map: grey edges of main roads, faint edges of small lanes, black middles. */
    private class Chunk(val bounds: android.graphics.RectF, val outline: Path, val minor: Path, val inner: Path) {
        fun near(x: Float, y: Float, r: Float) =
            bounds.right >= x - r && bounds.left <= x + r && bounds.bottom >= y - r && bounds.top <= y + r
    }
    private val CELL_M = 150.0
    private val corners = FloatArray(8)

    /** Whether any part of a square can show in the tilted view (tested on the flat sheet). */
    private fun inView(c: Chunk): Boolean {
        val b = c.bounds
        corners[0] = b.left; corners[1] = b.top; corners[2] = b.right; corners[3] = b.top
        corners[4] = b.right; corners[5] = b.bottom; corners[6] = b.left; corners[7] = b.bottom
        flat.mapPoints(corners)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            minX = minOf(minX, corners[2 * i]); maxX = maxOf(maxX, corners[2 * i])
            minY = minOf(minY, corners[2 * i + 1]); maxY = maxOf(maxY, corners[2 * i + 1])
        }
        return maxX >= 0f && minX <= width && maxY >= 0f && minY <= sheetHeight()
    }
    private var chunks: List<Chunk> = emptyList()
    private var chunkRoads: List<Road>? = null
    private var chunkEdge = -1f
    private val edgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EDGE }
    private val minorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EDGE_MINOR }
    private val blackFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

    private fun chunksFor(roads: List<Road>, edgeM: Float): List<Chunk> {
        val e = (edgeM * 20f).roundToInt() / 20f // steps of 5 cm: rebuild only when the zoom really changes
        if (roads === chunkRoads && e == chunkEdge) return chunks
        // Square ends and bevelled corners: a fraction of the points round ones make, and with
        // edges this thin the difference doesn't show.
        val stroker = Paint().apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
            strokeJoin = Paint.Join.BEVEL
        }
        val cells = HashMap<Long, Chunk>()
        val tmp = Path()
        val b = android.graphics.RectF()
        for (r in roads) {
            r.path.computeBounds(b, true)
            val k = (Math.floor(b.centerX() / CELL_M).toLong() shl 32) xor (Math.floor(b.centerY() / CELL_M).toLong() and 0xffffffffL)
            // Driveways, parking lanes and back alleys ("service" roads) are left out: they're most
            // of the clutter and nobody gets directions along them.
            if (r.widthM <= 5.5f) continue
            val c = cells.getOrPut(k) { Chunk(android.graphics.RectF(b), Path(), Path(), Path()) }
            c.bounds.union(b)
            stroker.strokeWidth = r.widthM + 2 * e
            tmp.reset(); stroker.getFillPath(r.path, tmp)
            if (r.major) c.outline.addPath(tmp) else c.minor.addPath(tmp)
            stroker.strokeWidth = r.widthM
            tmp.reset(); stroker.getFillPath(r.path, tmp); c.inner.addPath(tmp)
        }
        for (c in cells.values) c.bounds.inset(-(e + 10f), -(e + 10f))
        chunks = cells.values.toList()
        chunkRoads = roads
        chunkEdge = e
        return chunks
    }

    // ---- Roads, merged ---------------------------------------------------------------------------

    /**
     * All roads of one width merged into one path, so a frame is a handful of draw calls instead
     * of hundreds. Rebuilt only when new roads arrive.
     */
    private class Group(val widthM: Float, val path: Path)
    private var groups: List<Group> = emptyList()
    private var groupedRoads: List<Road>? = null
    /** Junctions: road points shared by more than one road (OpenStreetMap ways share them exactly). */
    private var junctions: HashMap<Long, MutableList<Pair<Int, Int>>> = HashMap()

    private fun groupsFor(roads: List<Road>): List<Group> {
        if (roads === groupedRoads) return groups
        val byWidth = LinkedHashMap<Float, Path>()
        val at = HashMap<Long, MutableList<Pair<Int, Int>>>()
        roads.forEachIndexed { r, road ->
            byWidth.getOrPut(road.widthM) { Path() }.addPath(road.path)
            for (i in 0 until road.pts.size / 2) at.getOrPut(key(road.pts[2 * i], road.pts[2 * i + 1])) { ArrayList(2) } += r to i
        }
        groups = byWidth.map { Group(it.key, it.value) }
        junctions = at
        groupedRoads = roads
        return groups
    }

    private fun key(x: Float, y: Float) = (Math.round(x * 10.0) shl 32) xor (Math.round(y * 10.0) and 0xffffffffL)

    // ---- The way to go -----------------------------------------------------------------------------

    private var turnPoint: FloatArray? = null
    /** Your road ahead (for its white edges) and the street the turn takes, with its width. */
    private val bandPath = Path()
    private val branchBand = Path()
    private var branchWidth = 0f
    /** Last two points of the route line (for its arrowhead), when it ends in a turn. */
    private var routeTip: FloatArray? = null
    private var currentRoad: Road? = null
    /** Name of the street the turn takes and a point ~60 m along it. */
    private var turnLabel: Pair<String, FloatArray>? = null
    private var streetRaw = ""

    /**
     * Best guess at the route (Google Maps doesn't share it): along the road you're on up to the
     * announced turn, then about 200 m along the street at that junction that best matches the
     * turn's direction (and its name, when Maps gives one). Returns the path and its road width.
     */
    private fun routeAhead(roads: List<Road>, ux: Float, uy: Float): Pair<Path, Float>? {
        groupsFor(roads)
        turnPoint = null
        routeTip = null
        currentRoad = null
        turnLabel = null
        val hx = sin(Math.toRadians(bearing.toDouble())).toFloat()
        val hy = -cos(Math.toRadians(bearing.toDouble())).toFloat()
        var bestR = -1; var bestK = -1; var bestD = 25f
        for ((r, road) in roads.withIndex()) {
            val p = road.pts
            for (k in 0 until p.size / 2 - 1) {
                val d = segDistance(ux, uy, p[2 * k], p[2 * k + 1], p[2 * k + 2], p[2 * k + 3])
                if (d < bestD) { bestD = d; bestR = r; bestK = k }
            }
        }
        if (bestR < 0) return null // not on a known road
        currentRoad = roads[bestR]
        val p0 = roads[bestR].pts
        val fwd = (p0[2 * bestK + 2] - p0[2 * bestK]) * hx + (p0[2 * bestK + 3] - p0[2 * bestK + 1]) * hy >= 0
        val limit = if (turnM > 0f) turnM + 60f else aheadM
        // Walk ahead along your road. OpenStreetMap splits a street into pieces at junctions, so at
        // the end of a piece carry on into the piece that continues it (straightest, same name).
        val ax = ArrayList<Float>(); val ay = ArrayList<Float>(); val ad = ArrayList<Float>()
        val aRoad = ArrayList<Int>()
        var r = bestR
        var dir = if (fwd) 1 else -1
        var i = if (fwd) bestK + 1 else bestK
        var x = ux; var y = uy; var px = ux - hx; var py = uy - hy
        var walked = 0f
        var steps = 0
        while (walked < limit && steps++ < 400) {
            val pts = roads[r].pts
            if (i !in 0 until pts.size / 2) {
                val inB = bearingOf(px, py, x, y)
                var next: Triple<Int, Int, Int>? = null; var bestTurn = 50f
                for ((r2, j) in junctions[key(x, y)].orEmpty()) {
                    if (r2 == r) continue
                    for (d2 in intArrayOf(1, -1)) {
                        val nj = j + d2
                        if (nj !in 0 until roads[r2].pts.size / 2) continue
                        var t = abs(angleDiff(bearingOf(x, y, roads[r2].pts[2 * nj], roads[r2].pts[2 * nj + 1]), inB))
                        if (roads[r2].name == roads[r].name && roads[r].name.isNotEmpty()) t -= 20f
                        if (t < bestTurn) { bestTurn = t; next = Triple(r2, nj, d2) }
                    }
                }
                val n2 = next ?: break
                r = n2.first; i = n2.second; dir = n2.third
                continue
            }
            val nx = pts[2 * i]; val ny = pts[2 * i + 1]
            walked += sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y))
            ax += nx; ay += ny; ad += walked; aRoad += r
            px = x; py = y; x = nx; y = ny
            i += dir
        }
        // The turn: the real crossing (3 or more ways out) closest to Google Maps' distance.
        var jAt = -1; var jErr = 60f
        if (turnM > 0f) {
            for (k in ax.indices) {
                if (branchesAt(roads, ax[k], ay[k]) >= 3 && abs(ad[k] - turnM) < jErr) { jErr = abs(ad[k] - turnM); jAt = k }
            }
        }
        routePath.reset()
        routePath.moveTo(ux, uy)
        val endAt = if (jAt >= 0) jAt else ax.indices.lastOrNull { ad[it] <= (if (turnM > 0f) turnM + 5f else aheadM) } ?: -1
        for (k in 0..endAt) routePath.lineTo(ax[k], ay[k])
        bandPath.set(routePath)
        branchBand.reset()
        if (DEBUG) Log.i("AodLyrics", "Route: road='${roads[bestR].name}' turnM=$turnM angle=$turnAngle ahead=${ad.lastOrNull()?.toInt()} m jAt=$jAt jErr=${jErr.toInt()}")
        if (jAt >= 0) {
            val jx = ax[jAt]; val jy = ay[jAt]
            turnPoint = floatArrayOf(jx, jy)
            val fromX = if (jAt > 0) ax[jAt - 1] else ux
            val fromY = if (jAt > 0) ay[jAt - 1] else uy
            branch(roads, jx, jy, fromX, fromY, aRoad[jAt])?.let { b ->
                branchBand.moveTo(jx, jy)
                for (q in b.indices step 2) branchBand.lineTo(b[q], b[q + 1])
                branchWidth = branchRoadWidth
                // Only the first ~35 m into the new street, enough to show the turn.
                var lx = jx; var ly = jy; var len = 0f; var q = 0
                while (q < b.size && len < 35f) {
                    val seg = sqrt((b[q] - lx) * (b[q] - lx) + (b[q + 1] - ly) * (b[q + 1] - ly))
                    if (len + seg > 35f) {
                        val f = (35f - len) / seg
                        val ex = lx + (b[q] - lx) * f; val ey = ly + (b[q + 1] - ly) * f
                        routePath.lineTo(ex, ey); routeTip = floatArrayOf(lx, ly, ex, ey)
                        len = 35f; break
                    }
                    routePath.lineTo(b[q], b[q + 1]); routeTip = floatArrayOf(lx, ly, b[q], b[q + 1])
                    len += seg; lx = b[q]; ly = b[q + 1]; q += 2
                }
                // Name it: the map's name for that street, else the one Google Maps says.
                val name = branchName.ifEmpty { streetRaw }
                if (name.isNotEmpty() && b.size >= 2) {
                    val m = (b.size / 2 / 3) * 2 // about a third of the way along (~60 m)
                    turnLabel = name to floatArrayOf(b[m], b[m + 1])
                }
            }
        }
        return routePath to roads[bestR].widthM
    }

    private var branchName = ""
    private var branchRoadWidth = 0f

    /** How many ways lead out of a road point: 2 is just a street continuing, 3+ is a crossing. */
    private fun branchesAt(roads: List<Road>, x: Float, y: Float): Int {
        var n = 0
        for ((r, i) in junctions[key(x, y)].orEmpty()) {
            if (i > 0) n++
            if (i < roads[r].pts.size / 2 - 1) n++
        }
        return n
    }

    /** The street leaving the junction that best fits the turn: its first ~200 m. */
    private fun branch(roads: List<Road>, jx: Float, jy: Float, fromX: Float, fromY: Float, cur: Int): FloatArray? {
        branchName = ""
        val want = if (turnAngle.isNaN()) 0f else turnAngle
        val inB = bearingOf(fromX, fromY, jx, jy)
        var best: Pair<Int, Int>? = null; var bestDir = 0; var bestScore = Float.MAX_VALUE
        for ((r, i) in junctions[key(jx, jy)].orEmpty()) {
            for (d in intArrayOf(1, -1)) {
                val ni = i + d
                if (ni !in 0 until roads[r].pts.size / 2) continue
                val outB = bearingOf(jx, jy, roads[r].pts[2 * ni], roads[r].pts[2 * ni + 1])
                val turn = angleDiff(outB, inB)
                if (abs(turn) > 160f) continue // that's back the way you came
                var score = abs(angleDiff(turn, want))
                if (street.isNotEmpty() && normalizeStreet(roads[r].name).let { it.isNotEmpty() && (it.startsWith(street) || street.startsWith(it)) }) score -= 60f
                if (r == cur && abs(want) > 30f) score += 30f
                if (score < bestScore) { bestScore = score; best = r to i; bestDir = d }
            }
        }
        if (DEBUG) Log.i("AodLyrics", "Branch: want=$want options=${junctions[key(jx, jy)]?.size} best=$best score=$bestScore")
        val (r, i0) = best ?: return null
        branchName = roads[r].name
        branchRoadWidth = roads[r].widthM
        val pts = roads[r].pts
        val out = ArrayList<Float>()
        var x = jx; var y = jy; var len = 0f
        var i = i0 + bestDir
        while (i in 0 until pts.size / 2 && len < 200f) {
            val nx = pts[2 * i]; val ny = pts[2 * i + 1]
            len += sqrt((nx - x) * (nx - x) + (ny - y) * (ny - y))
            out += nx; out += ny
            x = nx; y = ny
            i += bestDir
        }
        return out.toFloatArray()
    }

    private fun bearingOf(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val b = Math.toDegrees(kotlin.math.atan2((x2 - x1).toDouble(), (y1 - y2).toDouble())).toFloat()
        return (b + 360f) % 360f
    }

    private fun segDistance(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0f, 1f)
        val qx = ax + t * dx - px; val qy = ay + t * dy - py
        return sqrt(qx * qx + qy * qy)
    }

    companion object {
        /** Drawing method, switchable over USB for measuring (0 normal, 1 no clip, 2 no smoothing, 3 projected). */
        @Volatile var debugMode = 0
        @Volatile var logFrames = false
        private val EDGE = Color.argb(90, 255, 255, 255)
        private val EDGE_MINOR = Color.argb(45, 255, 255, 255)

        private val ABBREVIATIONS = mapOf(
            "rd" to "road", "st" to "street", "ave" to "avenue", "hwy" to "highway",
            "ln" to "lane", "blvd" to "boulevard",
        )

        /** "Landran Rd" and "Landran Road" both become "landranroad". */
        fun normalizeStreet(s: String): String = s.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
            .joinToString("") { ABBREVIATIONS[it] ?: it }

        private fun angleDiff(a: Float, b: Float): Float {
            var d = (a - b) % 360f
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            return d
        }
    }
}
