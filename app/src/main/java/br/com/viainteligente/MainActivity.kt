package br.com.viainteligente

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import android.os.Handler
import android.os.Looper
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

class MainActivity : Activity(), LocationListener {
    private lateinit var map: MapView
    private lateinit var status: TextView
    private lateinit var manager: LocationManager
    private var current: Location? = null
    private var position: Marker? = null
    private var routeOverlay: Polyline? = null
    private var firstFix = true
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private val announced = mutableSetOf<String>()
    private var lastAlertTime = 0L
    private val network = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val sharedMarkers = mutableListOf<Marker>()
    private var active = false
    private val refresh = object : Runnable {
        override fun run() { if (active) { syncShared(); handler.postDelayed(this, 60000L) } }
    }
    private fun request(base: String, token: String, body: JSONObject? = null): JSONArray {
        val conn = URL(base.trimEnd('/') + "/reports").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000; conn.readTimeout = 8000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code !in 200..299) throw Exception("HTTP $code")
            return JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
        } finally { conn.disconnect() }
    }
    private fun syncShared() {
        val base = prefs.getString("server", "") ?: ""
        val token = prefs.getString("token", "") ?: ""
        if (base.isBlank() || token.isBlank()) return
        network.execute {
            try {
                val reports = request(base, token)
                handler.post {
                    if (!active || base != prefs.getString("server", "")) return@post
                    sharedMarkers.forEach { map.overlays.remove(it) }; sharedMarkers.clear()
                    for (i in 0 until reports.length()) {
                        val o = reports.getJSONObject(i)
                        val m = Marker(map); m.position = GeoPoint(o.getDouble("lat"), o.getDouble("lon"))
                        m.title = o.getString("type"); m.snippet = "Comunidade"
                        map.overlays.add(m); sharedMarkers.add(m)
                    }
                    map.invalidate()
                }
            } catch (_: Exception) { /* Keep last visible data when offline. */ }
        }
    }
    private fun communitySettings() {
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24,8,24,8) }
        val server = EditText(this).apply { hint = "https://servidor.exemplo"; setText(prefs.getString("server", "")); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val token = EditText(this).apply { hint = "Chave de acesso do servidor"; setText(prefs.getString("token", "")); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        layout.addView(server); layout.addView(token)
        AlertDialog.Builder(this).setTitle("Comunidade de teste").setView(layout)
            .setMessage("Conecte um servidor HTTPS próprio. Ao compartilhar um relato, sua posição e o tipo serão enviados ao servidor.")
            .setPositiveButton("Salvar") { _, _ ->
                val url = server.text.toString().trim().trimEnd('/'); val key = token.text.toString().trim()
                if (url.isNotEmpty() && (!url.startsWith("https://") || key.isEmpty())) { Toast.makeText(this,"Informe URL HTTPS e chave",Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                prefs.edit().putString("server",url).putString("token",key).apply()
                sharedMarkers.forEach { map.overlays.remove(it) }; sharedMarkers.clear(); map.invalidate(); syncShared()
            }.setNegativeButton("Cancelar",null).show()
    }
    private fun shareReport(obj: JSONObject) {
        val base = prefs.getString("server", "") ?: ""; val token = prefs.getString("token", "") ?: ""
        if (base.isBlank() || token.isBlank()) { Toast.makeText(this,"Configure o servidor da comunidade",Toast.LENGTH_LONG).show(); return }
        network.execute {
            try { request(base, token, obj); handler.post { if (active) { Toast.makeText(this,"Relato compartilhado",Toast.LENGTH_SHORT).show(); syncShared() } } }
            catch (_: Exception) { handler.post { if (active) Toast.makeText(this,"Falha ao compartilhar; relato mantido localmente",Toast.LENGTH_LONG).show() } }
        }
    }
    private fun speak(message: String) {
        if (speechReady && prefs.getBoolean("voice", true)) speech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "via_alert")
    }
    private fun nearbyAlerts(location: Location) {
        if (!location.hasAccuracy() || location.accuracy > 50 || System.currentTimeMillis() - lastAlertTime < 15000) return
        val arr = JSONArray(prefs.getString("reports", "[]"))
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val type = obj.getString("type")
            val age = System.currentTimeMillis() - obj.getLong("time")
            if (type != "Radar fixo" && age > 3600000L) continue
            val key = obj.toString()
            val distance = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, obj.getDouble("lat"), obj.getDouble("lon"), distance)
            if (distance[0] <= 200 && !announced.contains(key)) {
                if (speechReady && prefs.getBoolean("voice", true)) {
                    speak("Atenção. $type registrado nas proximidades.")
                    announced.add(key); lastAlertTime = System.currentTimeMillis()
                }
                break
            }
        }
    }
    private val prefs get() = getSharedPreferences("via", MODE_PRIVATE)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName
        manager = getSystemService(LOCATION_SERVICE) as LocationManager
        speech = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val lang = speech?.setLanguage(Locale("pt", "BR"))
                speechReady = lang != null && lang >= TextToSpeech.LANG_AVAILABLE
            }
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(245,247,250)) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 14, 16, 14)
            setBackgroundColor(Color.rgb(13, 32, 55))
        }
        val brand = TextView(this).apply {
            text = "VIA INTELIGENTE"
            textSize = 19f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val tagline = TextView(this).apply {
            text = "Sua rota. Sua comunidade. Mais segurança."
            textSize = 12f
            setTextColor(Color.rgb(185, 205, 224))
        }
        header.addView(brand)
        header.addView(tagline)
        root.addView(header)
        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            setBuiltInZoomControls(true)
        }
        root.addView(map, LinearLayout.LayoutParams(-1,0,1f))
        map.controller.setZoom(12.0); map.controller.setCenter(GeoPoint(-23.55,-46.63))
        status = TextView(this).apply {
            text = "●  Aguardando localização GPS"
            textSize = 13f
            setTextColor(Color.rgb(31, 54, 77))
            setBackgroundColor(Color.WHITE)
            setPadding(18,12,18,12)
        }
        root.addView(status)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8, 4, 8, 4)
            setBackgroundColor(Color.WHITE)
        }
        fun add(label: String, action: () -> Unit) {
            val b = Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.rgb(13, 54, 85))
                backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(225, 237, 247))
                setOnClickListener { action() }
            }
            buttons.addView(b, LinearLayout.LayoutParams(0,-2,1f).apply { setMargins(3,2,3,2) })
        }
        add("Minha posição") { if (current != null) map.controller.animateTo(GeoPoint(current!!.latitude,current!!.longitude)) else requestGps() }
        add("Reportar") { report() }
        add("Voz") {
            val enabled = !prefs.getBoolean("voice", true)
            prefs.edit().putBoolean("voice", enabled).apply()
            if (!enabled) speech?.stop()
            Toast.makeText(this, if (enabled) "Avisos por voz ligados" else "Avisos por voz desligados", Toast.LENGTH_SHORT).show()
        }
        root.addView(buttons)
        val routeButton = Button(this).apply {
            text = "⌖  Para onde vamos?"
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 132, 210))
            setOnClickListener { startActivity(Intent(this@MainActivity, NavigationActivity::class.java)) }
        }
        root.addView(routeButton, LinearLayout.LayoutParams(-1, -2).apply { setMargins(12, 6, 12, 4) })
        val community = Button(this).apply {
            text = "Comunidade e configurações"
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.rgb(35, 62, 86))
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(235, 240, 245))
            setOnClickListener { communitySettings() }
        }
        root.addView(community, LinearLayout.LayoutParams(-1, -2).apply { setMargins(12, 0, 12, 10) })
        setContentView(root)
        loadReports()
        requestGps()
    }

    private fun planRoute() {
        val start = current ?: run {
            Toast.makeText(this, "Aguarde o GPS localizar sua posição", Toast.LENGTH_LONG).show(); return
        }
        val field = EditText(this).apply {
            hint = "Ex.: Avenida Paulista, São Paulo, SP"
            setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("Para onde vamos?").setMessage("Digite o endereço ou local de destino.")
            .setView(field).setPositiveButton("Buscar rota") { _, _ ->
                val destination = field.text.toString().trim()
                if (destination.isBlank()) { Toast.makeText(this, "Informe um destino", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                status.text = "Pesquisando destino…"
                val originLat = start.latitude; val originLon = start.longitude
                network.execute {
                    try {
                        val encoded = java.net.URLEncoder.encode(destination, "UTF-8")
                        val geoText = httpGet("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1&countrycodes=br")
                        val places = JSONArray(geoText)
                        if (places.length() == 0) throw Exception("Destino não encontrado. Tente informar cidade e estado.")
                        val place = places.getJSONObject(0)
                        val destLat = place.getDouble("lat"); val destLon = place.getDouble("lon")
                        val routeText = httpGet("https://router.project-osrm.org/route/v1/driving/$originLon,$originLat;$destLon,$destLat?overview=full&geometries=geojson")
                        val response = JSONObject(routeText)
                        if (response.optString("code") != "Ok") throw Exception("Não foi possível calcular uma rota para esse destino.")
                        val route = response.getJSONArray("routes").getJSONObject(0)
                        val coords = route.getJSONObject("geometry").getJSONArray("coordinates")
                        val points = ArrayList<GeoPoint>(coords.length())
                        for (i in 0 until coords.length()) {
                            val pair = coords.getJSONArray(i); points.add(GeoPoint(pair.getDouble(1), pair.getDouble(0)))
                        }
                        val distanceKm = route.getDouble("distance") / 1000.0
                        val minutes = (route.getDouble("duration") / 60.0).toInt()
                        val destinationName = place.optString("display_name", destination)
                        handler.post {
                            if (!active) return@post
                            routeOverlay?.let { map.overlays.remove(it) }
                            routeOverlay = Polyline(map).apply { setPoints(points); outlinePaint.color = Color.rgb(20, 111, 190); outlinePaint.strokeWidth = 12f; title = "Rota para $destination" }
                            map.overlays.add(routeOverlay); map.controller.setZoom(12.0); map.controller.animateTo(GeoPoint(destLat, destLon)); map.invalidate()
                            status.text = String.format(Locale("pt", "BR"), "Rota: %.1f km • estimativa: %d min", distanceKm, minutes)
                            Toast.makeText(this, "Destino: $destinationName", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        handler.post { if (active) { status.text = "Não foi possível calcular a rota"; Toast.makeText(this, e.message ?: "Erro de conexão", Toast.LENGTH_LONG).show() } }
                    }
                }
            }.setNegativeButton("Cancelar", null).show()
    }

    private fun httpGet(address: String): String {
        val conn = URL(address).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 12000; conn.readTimeout = 15000
            conn.setRequestProperty("User-Agent", "ViaInteligenteAndroid/1.0-alpha (prototipo de navegacao)")
            val code = conn.responseCode
            if (code !in 200..299) throw Exception("Falha no serviço de mapas (HTTP $code)")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
    }

    private fun requestGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION), 10); return
        }
        try {
            val provider = if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED && manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            manager.requestLocationUpdates(provider, 2000L, 3f, this)
            status.text = "Buscando posição…"
        } catch (_: Exception) { status.text = "Ative a localização do aparelho." }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); if (requestCode == 10 && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) requestGps() else status.text = "Permissão de localização necessária." }
    override fun onLocationChanged(location: Location) {
        nearbyAlerts(location)
        current = location; val p = GeoPoint(location.latitude,location.longitude)
        if (position == null) { position = Marker(map).apply { title = "Você"; setAnchor(Marker.ANCHOR_CENTER,Marker.ANCHOR_BOTTOM) }; map.overlays.add(position) }
        position!!.position = p; map.invalidate()
        if (firstFix) { map.controller.setZoom(16.0); map.controller.setCenter(p); firstFix = false }
        status.text = if (location.hasSpeed()) "GPS ativo • ${(location.speed * 3.6).toInt()} km/h" else "GPS ativo • velocidade indisponível"
    }
    private fun report() {
        val loc = current ?: run { Toast.makeText(this,"Aguarde a localização GPS",Toast.LENGTH_SHORT).show(); return }
        val labels = arrayOf("Acidente","Obras","Congestionamento","Via interditada","Perigo na via","Radar fixo","Radar móvel")
        AlertDialog.Builder(this).setTitle("Registrar ocorrência local")
            .setMessage("Use somente com o veículo parado. O relato fica neste aparelho.")
            .setPositiveButton("Escolher ocorrência") { _, _ -> chooseReport(loc, labels) }
            .setNegativeButton("Cancelar", null).show()
    }
    private fun chooseReport(loc: Location, labels: Array<String>) {
        AlertDialog.Builder(this).setTitle("Tipo de ocorrência").setItems(labels) { _, i ->
            val arr = JSONArray(prefs.getString("reports","[]")); val obj = JSONObject().put("lat",loc.latitude).put("lon",loc.longitude).put("type",labels[i]).put("time",System.currentTimeMillis()); arr.put(obj); prefs.edit().putString("reports",arr.toString()).apply(); addMarker(obj); if (!(prefs.getString("server", "") ?: "").isBlank()) {
                AlertDialog.Builder(this).setTitle("Compartilhar com a comunidade?").setMessage("Enviar tipo e localização deste relato ao servidor configurado?")
                    .setPositiveButton("Compartilhar") { _, _ -> shareReport(obj) }.setNegativeButton("Só neste aparelho",null).show()
            } else Toast.makeText(this,"Salvo apenas neste aparelho",Toast.LENGTH_SHORT).show()
        }.setNegativeButton("Cancelar",null).show()
    }
    private fun addMarker(o: JSONObject) {
        val m = Marker(map); m.position = GeoPoint(o.getDouble("lat"),o.getDouble("lon")); m.title = o.getString("type"); m.snippet = "Relato local"; map.overlays.add(m); map.invalidate()
    }
    private fun loadReports() { val arr = JSONArray(prefs.getString("reports","[]")); for (i in 0 until arr.length()) addMarker(arr.getJSONObject(i)) }
    override fun onResume() { super.onResume(); map.onResume(); active = true; handler.post(refresh); if (::manager.isInitialized && (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)) requestGps() }
    override fun onPause() { active = false; handler.removeCallbacks(refresh); manager.removeUpdates(this); map.onPause(); super.onPause() }
    override fun onDestroy() { network.shutdownNow(); speech?.stop(); speech?.shutdown(); map.onDetach(); super.onDestroy() }
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
