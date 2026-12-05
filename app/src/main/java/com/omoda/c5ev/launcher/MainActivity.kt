package com.omoda.c5ev.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var webViewMap: WebView
    private lateinit var tvSpeed: TextView
    private lateinit var tvObdStatus: TextView
    private lateinit var tvBatterySoc: TextView
    private lateinit var tvBatteryTemp: TextView
    private lateinit var locationManager: LocationManager
    private lateinit var obd2Manager: Obd2Manager
    private var isMapLoaded = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        enableFullScreen()

        tvSpeed = findViewById(R.id.tvSpeed)
        tvObdStatus = findViewById(R.id.tvObdStatus)
        tvBatterySoc = findViewById(R.id.tvBatterySoc)
        tvBatteryTemp = findViewById(R.id.tvBatteryTemp)
        webViewMap = findViewById(R.id.realtimeMapWebView)

        setupRealtimeMap()
        requestAllPermissions()
        setupObd2Connection()

        findViewById<Button>(R.id.btnPlayPause).setOnClickListener { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        findViewById<Button>(R.id.btnNext).setOnClickListener { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
        findViewById<Button>(R.id.btnPrev).setOnClickListener { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }

        findViewById<Button>(R.id.btnNavMaps).setOnClickListener {
            packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")?.let { startActivity(it) }
        }
        findViewById<Button>(R.id.btnNavSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun enableFullScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupRealtimeMap() {
        webViewMap.settings.javaScriptEnabled = true
        webViewMap.settings.domStorageEnabled = true
        webViewMap.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                isMapLoaded = true
            }
        }
        webViewMap.webChromeClient = WebChromeClient()

        val mapHtml = """
            <!DOCTYPE html>
            <html>
            <head>
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
                <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
                <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
                <style>
                    body, html, #map { margin: 0; padding: 0; width: 100%; height: 100%; background: #0f172a; }
                    .car-dot {
                        width: 18px; height: 18px; background: #34d399;
                        border: 3px solid #ffffff; border-radius: 50%;
                        box-shadow: 0 0 15px #34d399;
                    }
                </style>
            </head>
            <body>
                <div id="map"></div>
                <script>
                    var map = L.map('map', { zoomControl: false }).setView([13.7563, 100.5018], 16);
                    L.tileLayer('https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png', { maxZoom: 19 }).addTo(map);
                    var carIcon = L.divIcon({ className: 'car-dot', iconSize: [18, 18] });
                    var marker = L.marker([13.7563, 100.5018], { icon: carIcon }).addTo(map);
                    function updateLocation(lat, lng) {
                        var pos = new L.LatLng(lat, lng);
                        marker.setLatLng(pos);
                        map.panTo(pos);
                    }
                </script>
            </body>
            </html>
        """.trimIndent()
        webViewMap.loadDataWithBaseURL("https://unpkg.com", mapHtml, "text/html", "UTF-8", null)
    }

    private fun setupObd2Connection() {
        val bluetoothManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        obd2Manager = Obd2Manager { evData ->
            if (evData.isConnected) {
                tvObdStatus.text = "🟢 Vgate iCar Pro: Connected"
                tvSpeed.text = "${evData.speedKmh} km/h"
                tvBatterySoc.text = "SOC: ${String.format("%.1f", evData.socPercent)}% (${String.format("%.0f", evData.hvVoltage)}V)"
                tvBatteryTemp.text = "Bat: ${evData.batteryTemp}°C | 12V: ${evData.aux12vVoltage}V"
            } else {
                tvObdStatus.text = "🔌 Vgate iCar Pro: Reconnecting..."
            }
        }
        obd2Manager.connectAndStart(bluetoothManager.adapter)
    }

    private fun requestAllPermissions() {
        val permissions = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), 101)
        startGpsTracking()
    }

    private fun startGpsTracking() {
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
        }
    }

    override fun onLocationChanged(location: Location) {
        if (isMapLoaded) {
            webViewMap.evaluateJavascript("updateLocation(${location.latitude}, ${location.longitude});", null)
        }
    }

    private fun sendMediaKey(keyCode: Int) {
        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    override fun onDestroy() {
        super.onDestroy()
        obd2Manager.stop()
    }
}
