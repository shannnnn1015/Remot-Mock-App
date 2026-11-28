package com.routemock.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import java.util.Calendar
import kotlin.math.*
import kotlin.random.Random

data class Waypoint(
    val timeMinutes: Int, // 00:00 起的分鐘數
    val name: String,
    val lat: Double,
    val lon: Double,
    val mode: String // WALK, BUS, MRT
)

class MockLocationService : Service() {

    private lateinit var locationManager: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var isRunning = false
    private var waypoints = listOf<Waypoint>()

    private var currentLat = 25.0143
    private var currentLon = 121.4637

    companion object {
        var statusText = "待機中"
        var isServiceActive = false
        const val CHANNEL_ID = "mock_gps_channel"
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopMocking()
            stopSelf()
            return START_NOT_STICKY
        }

        val jsonStr = intent?.getStringExtra("waypoints_json") ?: "[]"
        waypoints = parseWaypoints(jsonStr).sortedBy { it.timeMinutes }

        if (waypoints.isNotEmpty()) {
            currentLat = waypoints[0].lat
            currentLon = waypoints[0].lon
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("行程假定位執行中")
            .setContentText("正在背景模擬 GPS 移動軌跡...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()

        startForeground(101, notification)
        setupTestProviders()
        isRunning = true
        isServiceActive = true
        handler.post(tickRunnable)
        return START_STICKY
    }

    private fun parseWaypoints(jsonStr: String): List<Waypoint> {
        val list = mutableListOf<Waypoint>()
        val arr = JSONArray(jsonStr)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                Waypoint(
                    timeMinutes = obj.getInt("timeMinutes"),
                    name = obj.getString("name"),
                    lat = obj.getDouble("lat"),
                    lon = obj.getDouble("lon"),
                    mode = obj.getString("mode")
                )
            )
        }
        return list
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            updateSimulatedPosition()
            pushLocation(currentLat, currentLon)
            handler.postDelayed(this, 1000L) // 每秒更新一次定位
        }
    }

    private fun updateSimulatedPosition() {
        if (waypoints.isEmpty()) return
        val cal = Calendar.getInstance()
        val nowSec = cal.get(Calendar.HOUR_OF_DAY) * 3600 +
                cal.get(Calendar.MINUTE) * 60 +
                cal.get(Calendar.SECOND)

        // 找出目前時間點所在的行程區間
        var activeIdx = 0
        for (i in waypoints.indices) {
            if (nowSec >= waypoints[i].timeMinutes * 60) {
                activeIdx = i
            }
        }

        val target = waypoints[activeIdx]
        val distMeters = haversineMeters(currentLat, currentLon, target.lat, target.lon)

        // 速度設定 (公尺/秒)
        val speedMps = when (target.mode) {
            "WALK" -> 1.3   // 約 4.7 km/h
            "BUS" -> 8.0    // 約 28.8 km/h
            "MRT" -> 15.5   // 約 55.8 km/h
            else -> 1.3
        }

        val modeLabel = when (target.mode) {
            "WALK" -> "走路"
            "BUS" -> "公車"
            "MRT" -> "捷運"
            else -> "移動"
        }

        if (distMeters <= speedMps * 1.5) {
            // 已抵達目標點，加入極微幅自然 GPS 呼吸漂移 (約 1~2 公尺)
            val jitterLat = (Random.nextDouble() - 0.5) * 0.000018
            val jitterLon = (Random.nextDouble() - 0.5) * 0.000018
            currentLat = target.lat + jitterLat
            currentLon = target.lon + jitterLon
            statusText = "已抵達：${target.name}（停留中）"
        } else {
            // 朝目標點以對應交通工具速度前進
            val ratio = speedMps / distMeters
            currentLat += (target.lat - currentLat) * ratio
            currentLon += (target.lon - currentLon) * ratio
            statusText = "前往：${target.name}（${modeLabel}中，剩餘 ${distMeters.toInt()}m）"
        }
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    private fun setupTestProviders() {
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        for (p in providers) {
            try {
                locationManager.removeTestProvider(p)
            } catch (_: Exception) {}
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    locationManager.addTestProvider(
                        p, false, false, false, false, true, true, true,
                        ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_FINE
                    )
                } else {
                    @Suppress("DEPRECATION")
                    locationManager.addTestProvider(
                        p, false, false, false, false, true, true, true, 1, 1
                    )
                }
                locationManager.setTestProviderEnabled(p, true)
            } catch (e: SecurityException) {
                statusText = "錯誤：請先到開發人員選項選取本 App 為模擬位置程式"
            } catch (_: Exception) {}
        }
    }

    private fun pushLocation(lat: Double, lon: Double) {
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        for (p in providers) {
            try {
                val loc = Location(p).apply {
                    latitude = lat
                    longitude = lon
                    altitude = 15.0
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    accuracy = 3.0f
                }
                locationManager.setTestProviderLocation(p, loc)
            } catch (_: Exception) {}
        }
    }

    private fun stopMocking() {
        isRunning = false
        isServiceActive = false
        statusText = "已停止模擬"
        handler.removeCallbacks(tickRunnable)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        for (p in providers) {
            try {
                locationManager.removeTestProvider(p)
            } catch (_: Exception) {}
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "行程假定位服務", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopMocking()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
