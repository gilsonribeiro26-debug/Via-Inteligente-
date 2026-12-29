package br.com.viainteligente

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class NavigationActivity : Activity(), LocationListener {
    private lateinit var map: MapView
    private lateinit var locationManager: LocationManager
    private lateinit var instruction: TextView
    private lateinit var distanceLabel: TextView
    private lateinit var speedLabel: TextView
    private lateinit var etaLabel: TextView
    private val worker = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var currentLocation: Location? = null
    private var routeLine: Polyline? = null
    private var myMarker: Marker? = null
    private var destinationMarker: Marker? = null
    private var routePoints: List<GeoPoint> = emptyList()
    private var steps: List<NavStep> = emptyList()
    private var stepIndex = 0
    private var destinationLat = 0.0
    private var destinationLon = 0.0
    private var destinationTitle = ""
    private var routeActive = false
    private var voiceEnabled = true
    private var speechReady = false
    private var firstFix = true
    private var lastRerouteAt = 0L
    private var rerouting = false
    private var lastInstruction = ""
    private var tts: TextToSpeech? = null
    private data class NavStep(val point: GeoPoint, val instruction: String)
    private val prefs by lazy { getSharedPreferences("via_navigation", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        voiceEnabled = prefs.getBoolean("voice", true)
        tts = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val language = tts?.setLanguage(Locale("pt", "BR"))
                speechReady = language != null && language >= TextToSpeech.LANG_AVAILABLE
            }
        }
        buildScreen()
        requestGps()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(8, 20, 34))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 12, 18, 10)
            setBackgroundColor(Color.rgb(8, 25, 43))
        }
        header.addView(TextView(this).apply {
            text = "VIA INTELIGENTE"
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        header.addView(TextView(this).apply {
            text = "Navegação inteligente • mapas OpenStreetMap"
            textSize = 11f
            setTextColor(Color.rgb(166, 195, 218))
        })
        root.addView(header)

        val mapFrame = FrameLayout(this)
        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            setBuiltInZoomControls(true)
        }
        mapFrame.addView(map, FrameLayout.LayoutParams(-1, -1))
        val topCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 12)
            background = rounded(Color.rgb(10, 48, 78), 18f)
            elevation = 9f
        }
        instruction = TextView(this).apply {
            text = "Pronto para navegar"
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        distanceLabel = TextView(this).apply {
            text = "Pesquise um destino para começar"
            textSize = 13f
            setTextColor(Color.rgb(204, 226, 242))
        }
        topCard.addView(instruction)
        topCard.addView(distanceLabel)
        mapFrame.addView(topCard, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(12, 12, 12, 0)
        })
        speedLabel = TextView(this).apply {
            text = "--\nkm/h"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = rounded(Color.rgb(10, 35, 57), 18f)
            elevation = 8f
            setPadding(12, 8, 12, 8)
        }
        mapFrame.addView(speedLabel, FrameLayout.LayoutParams(100, 76, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, 14, 14)
        })
        root.addView(mapFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        val tripInfo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 9, 16, 9)
            setBackgroundColor(Color.rgb(12, 31, 49))
        }
        etaLabel = TextView(this).apply {
            text = "Aguardando GPS"
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        tripInfo.addView(etaLabel, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(tripInfo)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(7, 7, 7, 9)
            setBackgroundColor(Color.rgb(8, 20, 34))
        }
        addAction(actions, "Destino", Color.rgb(0, 132, 210)) { searchDestination() }
        addAction(actions, "Centralizar", Color.rgb(35, 66, 91)) { centerOnMe() }
        addAction(actions, if (voiceEnabled) "Voz ligada" else "Voz desligada", Color.rgb(35, 66, 91)) { toggleVoice() }
        addAction(actions, "Relatar", Color.rgb(35, 66, 91)) { reportHazard() }
        root.addView(actions)
        setContentView(root)
        map.controller.setZoom(12.0)
        map.controller.setCenter(GeoPoint(-23.55, -46.63))
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun addAction(parent: LinearLayout, label: String, color: Int, action: () -> Unit) {
        val button = Button(this).apply {
            text = label
            textSize = 10.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(color)
            setOnClickListener { action() }
            minHeight = 46
            minimumHeight = 46
            setPadding(2, 0, 2, 0)
        }
        parent.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(3, 0, 3, 0) })
    }

    private fun searchDestination() {
        val field = EditText(this).apply {
            hint = "Ex.: Avenida Paulista, São Paulo"
            setSingleLine(true)
            setPadding(22, 18, 22, 18)
        }
        AlertDialog.Builder(this).setTitle("Para onde vamos?")
            .setMessage("Digite o endereço ou nome do destino.")
            .setView(field)
            .setPositiveButton("Iniciar rota") { _, _ ->
                val query = field.text.toString().trim()
                if (query.isBlank()) toast("Digite um destino.")
                else {
                    val origin = currentLocation
                    if (origin == null) toast("Aguardando o GPS localizar você.")
                    else findDestination(query, origin.latitude, origin.longitude)
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun findDestination(query: String, originLat: Double, originLon: Double) {
        instruction.text = "Buscando destino…"
        distanceLabel.text = query
        worker.execute {
            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val search = JSONArray(httpGet("https://nominatim.openstreetmap.org/search?q=" + encoded + "&format=json&limit=1&countrycodes=br"))
                if (search.length() == 0) throw Exception("Destino não encontrado. Inclua cidade e estado.")
                val place = search.getJSONObject(0)
                calculateRoute(originLat, originLon, place.getDouble("lat"), place.getDouble("lon"), place.optString("display_name", query))
            } catch (error: Exception) {
                main.post {
                    instruction.text = "Não foi possível buscar o destino"
                    distanceLabel.text = "Verifique a internet e tente novamente"
                    toast(error.message ?: "Erro ao buscar destino.")
                }
            }
        }
    }

    private fun calculateRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, title: String) {
        try {
            val address = "https://router.project-osrm.org/route/v1/driving/" + fromLon + "," + fromLat + ";" + toLon + "," + toLat + "?overview=full&geometries=geojson&steps=true"
            val response = JSONObject(httpGet(address))
            if (response.optString("code") != "Ok") throw Exception("O serviço não encontrou uma rota de carro.")
            val route = response.getJSONArray("routes").getJSONObject(0)
            val geometry = route.getJSONObject("geometry").getJSONArray("coordinates")
            val points = ArrayList<GeoPoint>(geometry.length())
            for (i in 0 until geometry.length()) {
                val coordinate = geometry.getJSONArray(i)
                points.add(GeoPoint(coordinate.getDouble(1), coordinate.getDouble(0)))
            }
            val parsedSteps = parseSteps(route)
            val km = route.getDouble("distance") / 1000.0
            val minutes = (route.getDouble("duration") / 60.0).roundToInt()
            main.post {
                routePoints = points
                steps = parsedSteps
                stepIndex = 0
                destinationLat = toLat
                destinationLon = toLon
                destinationTitle = title
                routeActive = true
                rerouting = false
                lastInstruction = ""
                drawRoute()
                destinationMarker?.let { map.overlays.remove(it) }
                destinationMarker = Marker(map).apply {
                    position = GeoPoint(toLat, toLon)
                    this.title = "Destino"
                    snippet = title
                }
                map.overlays.add(destinationMarker)
                map.zoomToBoundingBox(org.osmdroid.util.BoundingBox.fromGeoPoints(points), true, 90)
                etaLabel.text = String.format(Locale("pt", "BR"), "%.1f km • cerca de %d min", km, minutes)
                instruction.text = "Rota pronta"
                distanceLabel.text = title
                announceCurrentStep()
                map.invalidate()
                toast("Rota calculada. Siga as orientações na tela.")
            }
        } catch (error: Exception) {
            main.post {
                rerouting = false
                instruction.text = "Falha ao calcular rota"
                distanceLabel.text = "Tente novamente em instantes"
                toast(error.message ?: "Erro no serviço de rotas.")
            }
        }
    }

    private fun parseSteps(route: JSONObject): List<NavStep> {
        val result = mutableListOf<NavStep>()
        val legs = route.optJSONArray("legs") ?: return result
        for (legIndex in 0 until legs.length()) {
            val legSteps = legs.getJSONObject(legIndex).optJSONArray("steps") ?: continue
            for (i in 0 until legSteps.length()) {
                val step = legSteps.getJSONObject(i)
                val maneuver = step.optJSONObject("maneuver") ?: continue
                val location = maneuver.optJSONArray("location") ?: continue
                if (location.length() < 2) continue
                val type = maneuver.optString("type", "continue")
                val modifier = maneuver.optString("modifier", "")
                val road = step.optString("name", "").ifBlank { "via" }
                result.add(NavStep(GeoPoint(location.getDouble(1), location.getDouble(0)), instructionFor(type, modifier, road)))
            }
        }
        return result
    }

    private fun instructionFor(type: String, modifier: String, road: String): String {
        val direction = when (modifier) {
            "left" -> "à esquerda"
            "slight left" -> "levemente à esquerda"
            "sharp left" -> "acentuadamente à esquerda"
            "right" -> "à direita"
            "slight right" -> "levemente à direita"
            "sharp right" -> "acentuadamente à direita"
            "straight" -> "em frente"
            "uturn" -> "faça o retorno"
            else -> ""
        }
        val action = when (type) {
            "depart" -> "Siga"
            "arrive" -> "Você chegou ao destino"
            "turn" -> "Vire"
            "merge" -> "Entre"
            "on ramp" -> "Acesse a alça"
            "off ramp" -> "Saia pela alça"
            "fork" -> "Mantenha-se"
            "roundabout", "rotary" -> "Na rotatória, siga"
            "end of road" -> "No fim da via, vire"
            else -> "Continue"
        }
        if (type == "arrive") return action
        return listOf(action, direction, "na " + road).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun drawRoute() {
        routeLine?.let { map.overlays.remove(it) }
        routeLine = Polyline(map).apply {
            setPoints(routePoints)
            outlinePaint.color = Color.rgb(0, 145, 230)
            outlinePaint.strokeWidth = 13f
            title = "Rota ativa"
        }
        map.overlays.add(routeLine)
        map.invalidate()
    }

    private fun httpGet(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12000
            connection.readTimeout = 18000
            connection.setRequestProperty("User-Agent", "ViaInteligenteAndroid/1.1")
            val code = connection.responseCode
            if (code !in 200..299) throw Exception("Serviço de mapas indisponível (HTTP " + code + ").")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }

    private fun requestGps() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 41)
            return
        }
        try {
            val provider = if (fine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            locationManager.requestLocationUpdates(provider, 1000L, 2f, this)
            etaLabel.text = "Localizando GPS…"
        } catch (_: Exception) { etaLabel.text = "Ative a localização do aparelho" }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41 && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) requestGps()
        else etaLabel.text = "Permissão de localização necessária"
    }

    override fun onLocationChanged(location: Location) {
        currentLocation = location
        val here = GeoPoint(location.latitude, location.longitude)
        if (myMarker == null) {
            myMarker = Marker(map).apply {
                title = "Minha posição"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            map.overlays.add(myMarker)
        }
        myMarker?.position = here
        speedLabel.text = (location.speed * 3.6f).roundToInt().toString() + "\nkm/h"
        if (firstFix) {
            map.controller.setZoom(16.5)
            map.controller.setCenter(here)
            firstFix = false
        }
        if (routeActive && steps.isNotEmpty()) updateNavigation(location)
        map.invalidate()
    }

    private fun updateNavigation(location: Location) {
        if (stepIndex >= steps.size) {
            instruction.text = "Você chegou ao destino"
            distanceLabel.text = destinationTitle
            routeActive = false
            speak("Você chegou ao seu destino.")
            return
        }
        val step = steps[stepIndex]
        val result = FloatArray(1)
        Location.distanceBetween(location.latitude, location.longitude, step.point.latitude, step.point.longitude, result)
        val meters = result[0]
        instruction.text = step.instruction
        distanceLabel.text = if (meters >= 1000) String.format(Locale("pt", "BR"), "Em %.1f km", meters / 1000.0) else "Em " + meters.roundToInt() + " metros"
        if (meters < 500 && lastInstruction != step.instruction) {
            speak(step.instruction)
            lastInstruction = step.instruction
        }
        if (meters < 32f) {
            stepIndex++
            lastInstruction = ""
            if (stepIndex < steps.size) announceCurrentStep()
        }
        checkOffRoute(location)
    }

    private fun announceCurrentStep() {
        if (stepIndex < steps.size) {
            val next = steps[stepIndex]
            instruction.text = next.instruction
            distanceLabel.text = "Prepare-se para a próxima orientação"
            speak(next.instruction)
            lastInstruction = next.instruction
        }
    }

    private fun checkOffRoute(location: Location) {
        if (routePoints.isEmpty() || rerouting) return
        var nearest = Float.MAX_VALUE
        for (point in routePoints) {
            val result = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, point.latitude, point.longitude, result)
            if (result[0] < nearest) nearest = result[0]
        }
        val now = System.currentTimeMillis()
        if (nearest > 120f && now - lastRerouteAt > 20000L) {
            lastRerouteAt = now
            rerouting = true
            instruction.text = "Recalculando rota…"
            distanceLabel.text = "Você saiu do trajeto"
            worker.execute { calculateRoute(location.latitude, location.longitude, destinationLat, destinationLon, destinationTitle) }
        }
    }

    private fun centerOnMe() {
        val location = currentLocation
        if (location == null) toast("Ainda aguardando o GPS.")
        else {
            map.controller.animateTo(GeoPoint(location.latitude, location.longitude))
            map.controller.setZoom(17.0)
        }
    }

    private fun toggleVoice() {
        voiceEnabled = !voiceEnabled
        prefs.edit().putBoolean("voice", voiceEnabled).apply()
        if (!voiceEnabled) tts?.stop()
        toast(if (voiceEnabled) "Orientações por voz ativadas" else "Orientações por voz desativadas")
    }

    private fun speak(text: String) {
        if (voiceEnabled && speechReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "via_navigation")
    }

    private fun reportHazard() {
        val location = currentLocation
        if (location == null) { toast("Aguardando GPS para registrar o alerta."); return }
        val types = arrayOf("Acidente", "Obras", "Congestionamento", "Perigo na via", "Via interditada", "Radar")
        AlertDialog.Builder(this).setTitle("Relatar ocorrência")
            .setMessage("Faça isso somente com o veículo parado.")
            .setItems(types) { _, index ->
                val reports = JSONArray(prefs.getString("reports", "[]"))
                reports.put(JSONObject().put("type", types[index]).put("lat", location.latitude).put("lon", location.longitude).put("time", System.currentTimeMillis()))
                prefs.edit().putString("reports", reports.toString()).apply()
                map.overlays.add(Marker(map).apply {
                    position = GeoPoint(location.latitude, location.longitude)
                    title = types[index]
                    snippet = "Relato salvo neste aparelho"
                })
                map.invalidate()
                toast("Relato salvo neste aparelho.")
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onResume() {
        super.onResume()
        if (::map.isInitialized) map.onResume()
        if (::locationManager.isInitialized) requestGps()
    }

    override fun onPause() {
        if (::locationManager.isInitialized) locationManager.removeUpdates(this)
        if (::map.isInitialized) map.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        tts?.stop()
        tts?.shutdown()
        if (::map.isInitialized) map.onDetach()
        super.onDestroy()
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
