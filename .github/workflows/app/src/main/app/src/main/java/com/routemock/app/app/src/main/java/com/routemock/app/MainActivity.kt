package com.routemock.app

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var selectedMarker: Marker
    private lateinit var tvSelectedCoord: TextView
    private lateinit var tvStatusBanner: TextView
    private lateinit var favoriteContainer: LinearLayout
    private lateinit var scheduleContainer: LinearLayout

    private var pickedLat = 25.0143
    private var pickedLon = 121.4637

    private val scheduleList = mutableListOf<JSONObject>()
    private val favoriteList = mutableListOf<JSONObject>()

    private val statusHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().load(
            applicationContext,
            getSharedPreferences("osmdroid", Context.MODE_PRIVATE)
        )
        Configuration.getInstance().userAgentValue = packageName

        requestNeededPermissions()
        loadSavedData()
        buildUI()
        refreshFavoriteChips()
        refreshScheduleList()

        statusHandler.post(object : Runnable {
            override fun run() {
                tvStatusBanner.text = "狀態：${MockLocationService.statusText}"
                statusHandler.postDelayed(this, 1000L)
            }
        })
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 100)
        }
    }

    private fun buildUI() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F5F6FA"))
        }

        // 頂部狀態列
        tvStatusBanner = TextView(this).apply {
            text = "狀態：待機中"
            setBackgroundColor(Color.parseColor("#1E272E"))
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(32, 24, 32, 24)
        }
        root.addView(tvStatusBanner)

        // 互動地圖區域
        mapView = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(15.0)
            controller.setCenter(GeoPoint(pickedLat, pickedLon))
        }
        val mapParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 520
        )
        root.addView(mapView, mapParams)

        selectedMarker = Marker(mapView).apply {
            position = GeoPoint(pickedLat, pickedLon)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = "目前選取位置"
        }
        mapView.overlays.add(selectedMarker)

        val mapEventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                selectMapPoint(p.latitude, p.longitude, "地圖自選點")
                return true
            }
            override fun longPressHelper(p: GeoPoint): Boolean = false
        })
        mapView.overlays.add(0, mapEventsOverlay)

        // 目前選點資訊 + 存為常用點按鈕
        val infoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 16, 24, 16)
            setBackgroundColor(Color.WHITE)
        }
        tvSelectedCoord = TextView(this).apply {
            text = String.format(Locale.US, "選取座標: %.5f, %.5f", pickedLat, pickedLon)
            textSize = 13f
            setTextColor(Color.DKGRAY)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSaveFav = Button(this).apply {
            text = "★ 存為常用點"
            textSize = 12f
            setOnClickListener { showSaveFavoriteDialog() }
        }
        infoBar.addView(tvSelectedCoord)
        infoBar.addView(btnSaveFav)
        root.addView(infoBar)

        // 常用地點橫向捲動列
        val favScroll = HorizontalScrollView(this).apply {
            setPadding(16, 8, 16, 8)
            setBackgroundColor(Color.parseColor("#ECEFF1"))
        }
        favoriteContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        favScroll.addView(favoriteContainer)
        root.addView(favScroll)

        // 操作按鈕列：加入行程 / 開始模擬 / 停止
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
        }
        val btnAddSchedule = Button(this).apply {
            text = "+ 加入行程點"
            setBackgroundColor(Color.parseColor("#0984E3"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply {
                marginEnd = 8
            }
            setOnClickListener { showAddScheduleDialog() }
        }
        val btnStart = Button(this).apply {
            text = "▶ 開始"
            setBackgroundColor(Color.parseColor("#00B894"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                marginEnd = 8
            }
            setOnClickListener { startMockService() }
        }
        val btnStop = Button(this).apply {
            text = "■ 停止"
            setBackgroundColor(Color.parseColor("#D63031"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
            setOnClickListener { stopMockService() }
        }
        actionRow.addView(btnAddSchedule)
        actionRow.addView(btnStart)
        actionRow.addView(btnStop)
        root.addView(actionRow)

        // 行程清單標題
        val listHeader = TextView(this).apply {
            text = "排程清單（支援 15+ 個節點，長按可刪除）"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(24, 8, 24, 8)
            setTextColor(Color.parseColor("#2D3436"))
        }
        root.addView(listHeader)

        // 行程清單捲動區域
        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        scheduleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 4, 20, 24)
        }
        scrollView.addView(scheduleContainer)
        root.addView(scrollView)

        setContentView(root)
    }

    private fun selectMapPoint(lat: Double, lon: Double, label: String) {
        pickedLat = lat
        pickedLon = lon
        val gp = GeoPoint(lat, lon)
        selectedMarker.position = gp
        selectedMarker.title = label
        mapView.controller.animateTo(gp)
        mapView.invalidate()
        tvSelectedCoord.text = String.format(Locale.US, "%s (%.5f, %.5f)", label, lat, lon)
    }

    private fun showSaveFavoriteDialog() {
        val input = EditText(this).apply {
            hint = "輸入常用點名稱（例如：學校、家、車站）"
        }
        AlertDialog.Builder(this)
            .setTitle("儲存目前地圖位置為常用點")
            .setView(input)
            .setPositiveButton("儲存") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "常用點 ${favoriteList.size + 1}" }
                val obj = JSONObject().apply {
                    put("name", name)
                    put("lat", pickedLat)
                    put("lon", pickedLon)
                }
                favoriteList.add(obj)
                saveData()
                refreshFavoriteChips()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshFavoriteChips() {
        favoriteContainer.removeAllViews()
        if (favoriteList.isEmpty()) {
            val hint = TextView(this).apply {
                text = "點擊地圖選位後，按「★ 存為常用點」可建立快捷標籤"
                textSize = 12f
                setTextColor(Color.GRAY)
                setPadding(12, 8, 12, 8)
            }
            favoriteContainer.addView(hint)
            return
        }
        for (i in favoriteList.indices) {
            val fav = favoriteList[i]
            val name = fav.getString("name")
            val lat = fav.getDouble("lat")
            val lon = fav.getDouble("lon")

            val chip = Button(this).apply {
                text = "📍 $name"
                textSize = 12f
                setOnClickListener {
                    selectMapPoint(lat, lon, name)
                }
                setOnLongClickListener 
