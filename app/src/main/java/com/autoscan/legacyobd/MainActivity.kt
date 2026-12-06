package com.autoscan.legacyobd

import android.Manifest
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue

class MainActivity : AppCompatActivity() {

    private var bluetoothSocket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var isPolling = false
    private var isReconnecting = false
    private var lastConnectedDevice: BluetoothDevice? = null
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val dataMap = mutableMapOf<String, Float>()
    private lateinit var contentContainer: FrameLayout

    // 仪表板控件
    private lateinit var tvRpm: TextView
    private lateinit var tvBoost: TextView
    private lateinit var tvAfr: TextView
    private lateinit var tvEct: TextView
    private lateinit var tvIat: TextView
    private lateinit var tvLoad: TextView
    private lateinit var tvThrottle: TextView
    private lateinit var tvStft: TextView
    private lateinit var tvMap: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvMaf: TextView
    private lateinit var tvLtft: TextView
    private lateinit var tvIgn: TextView
    private lateinit var tvIatEff: TextView

    // 故障页控件
    private lateinit var tvFaultResult: TextView

    // 底部状态栏
    private lateinit var tvElmStatus: TextView
    private lateinit var tvEcuStatus: TextView
    private lateinit var tvBattery: TextView
    private lateinit var tvConnect: TextView

    // 涡轮波形
    private lateinit var boostWaveView: BoostWaveView

    // ========== 新增功能变量 ==========
    // 1. 故障码中文释义库
    private val dtcMap = mapOf(
        "P0100" to "空气流量传感器电路故障",
        "P0101" to "空气流量传感器性能异常",
        "P0102" to "空气流量传感器信号电压过低",
        "P0103" to "空气流量传感器信号电压过高",
        "P0110" to "进气温度传感器电路故障",
        "P0115" to "冷却液温度传感器电路故障",
        "P0116" to "冷却液温度传感器性能异常",
        "P0120" to "节气门位置传感器电路故障",
        "P0130" to "前氧传感器电路故障",
        "P0131" to "前氧传感器信号电压过低",
        "P0132" to "前氧传感器信号电压过高",
        "P0133" to "前氧传感器响应慢",
        "P0140" to "后氧传感器电路故障",
        "P0141" to "后氧传感器加热器故障",
        "P0171" to "系统过稀（空燃比偏高）",
        "P0172" to "系统过浓（空燃比偏低）",
        "P0200" to "喷油器电路故障",
        "P0300" to "随机失火",
        "P0301" to "1缸失火",
        "P0302" to "2缸失火",
        "P0303" to "3缸失火",
        "P0304" to "4缸失火",
        "P0400" to "EGR废气再循环系统故障",
        "P0420" to "三元催化器效率过低",
        "P0430" to "后三元催化器效率过低",
        "P0500" to "车速传感器故障",
        "P0505" to "怠速控制系统故障",
        "P0560" to "电瓶电压异常",
        "P0600" to "ECU内部控制故障",
        "P0700" to "变速箱控制系统故障",
        "P2263" to "涡轮增压器压力异常"
    )

    // 2. 行程峰值记录
    private var tripMaxRpm = 0f
    private var tripMaxBoost = 0f
    private var tripMaxEct = 0f
    private var tripMaxLoad = 0f
    private val tripStartTime = System.currentTimeMillis()

    // 3. 爆震监测
    private var lastIgnAdvance = 0f
    private var knockRetardCount = 0

    // 4. 告警与提示音
    private lateinit var toneGenerator: ToneGenerator
    private var warnEct = false
    private var warnBoost = false
    private var warnKnock = false

    // 5. 夜间模式
    private var nightMode = false

    // 6. CSV日志记录
    private var logWriter: FileWriter? = null
    private val logTimeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA)
    private var isLogging = false

    // 7. 涡轮迟滞测试
    private var lastThrottle = 0f
    private var boostStartTs = 0L
    private var lagTestResult = 0f
    private var isLagTesting = false

    private val REQUEST_BLUETOOTH_PERM = 1001
    private val REQUEST_ENABLE_BLUETOOTH = 1002
    private val REQUEST_STORAGE_PERM = 1003
    private val bluetoothAdapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }

    // 告警阈值
    private val WARN_ECT = 105f
    private val WARN_BOOST = 1.2f
    private val WARN_KNOCK_RETARD = 3f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 80)

        setContentView(buildMainUI())
        showDashboard()

        if (checkBluetoothPermissions()) {
            checkBluetoothEnabled()
        } else {
            requestBluetoothPermissions()
        }

        // 初始化日志
        checkStorageAndInitLog()
    }

    // ---------- 权限处理 ----------
    private fun checkBluetoothPermissions(): Boolean {
        val permissions = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return permissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestBluetoothPermissions() {
        val permissions = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), REQUEST_BLUETOOTH_PERM)
    }

    private fun checkStorageAndInitLog() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            == PackageManager.PERMISSION_GRANTED) {
            initCsvLog()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_STORAGE_PERM
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_BLUETOOTH_PERM -> {
                if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                    checkBluetoothEnabled()
                } else {
                    Toast.makeText(this, "蓝牙权限未授予", Toast.LENGTH_SHORT).show()
                    tvElmStatus.text = "ELM：权限不足"
                }
            }
            REQUEST_STORAGE_PERM -> {
                if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                    initCsvLog()
                }
            }
        }
    }

    // ---------- 蓝牙开关检测 ----------
    private fun checkBluetoothEnabled() {
        if (bluetoothAdapter == null) {
            tvElmStatus.text = "ELM：设备不支持"
            return
        }
        if (bluetoothAdapter?.isEnabled == true) {
            autoConnectElm()
        } else {
            val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            startActivityForResult(enableIntent, REQUEST_ENABLE_BLUETOOTH)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_ENABLE_BLUETOOTH) {
            if (resultCode == RESULT_OK) {
                autoConnectElm()
            } else {
                tvElmStatus.text = "ELM：蓝牙未开启"
                Toast.makeText(this, "请先打开蓝牙", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------- 自动连接ELM ----------
    private fun autoConnectElm() {
        try {
            val device = bluetoothAdapter?.bondedDevices?.firstOrNull {
                it.name.contains("ELM", true) || it.name.contains("OBD", true)
            }
            if (device != null) {
                connectToDevice(device)
            } else {
                tvElmStatus.text = "ELM：未找到设备"
            }
        } catch (e: SecurityException) {
            tvElmStatus.text = "ELM：权限不足"
        }
    }

    // ---------- 设备列表弹窗 ----------
    private fun showDeviceListDialog() {
        try {
            val bondedDevices = bluetoothAdapter?.bondedDevices ?: return
            if (bondedDevices.isEmpty()) {
                Toast.makeText(this, "没有已配对的蓝牙设备", Toast.LENGTH_SHORT).show()
                return
            }

            val deviceList = bondedDevices.toList()
            val deviceNames = deviceList.map {
                try {
                    "${it.name}\n${it.address}"
                } catch (e: SecurityException) {
                    "未知设备\n${it.address}"
                }
            }.toTypedArray()

            AlertDialog.Builder(this)
                .setTitle("选择蓝牙设备")
                .setItems(deviceNames) { _, which ->
                    isReconnecting = false
                    connectToDevice(deviceList[which])
                }
                .setNegativeButton("取消", null)
                .show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "蓝牙权限不足", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- 连接指定设备 ----------
    private fun connectToDevice(device: BluetoothDevice) {
        disconnect()
        lastConnectedDevice = device

        Thread {
            try {
                runOnUiThread { tvElmStatus.text = "ELM：连接中..." }

                bluetoothSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                bluetoothSocket?.connect()
                inputStream = bluetoothSocket?.inputStream
                outputStream = bluetoothSocket?.outputStream

                sendCommand("ATZ")
                Thread.sleep(500)
                sendCommand("ATE0")
                Thread.sleep(200)
                sendCommand("ATL0")
                Thread.sleep(200)
                sendCommand("ATS0")
                Thread.sleep(200)
                sendCommand("ATSP0")
                Thread.sleep(200)

                isPolling = true
                isReconnecting = false
                runOnUiThread {
                    tvElmStatus.text = "ELM：已连接"
                    tvEcuStatus.text = "ECU：已连接"
                }
                startPolling()

            } catch (e: IOException) {
                runOnUiThread {
                    tvElmStatus.text = "ELM：连接失败"
                    tvEcuStatus.text = "ECU：未连接"
                }
                startReconnectLoop()
            } catch (e: SecurityException) {
                runOnUiThread { tvElmStatus.text = "ELM：权限不足" }
            }
        }.start()
    }

    // ---------- 自动重连循环 ----------
    private fun startReconnectLoop() {
        if (isReconnecting || lastConnectedDevice == null) return
        isReconnecting = true

        Thread {
            var retryCount = 0
            while (isReconnecting && lastConnectedDevice != null) {
                try {
                    if (bluetoothAdapter?.isEnabled != true) {
                        Thread.sleep(300)
                        continue
                    }

                    runOnUiThread { tvElmStatus.text = "ELM：重连中(${retryCount + 1})..." }

                    bluetoothSocket = lastConnectedDevice!!.createRfcommSocketToServiceRecord(SPP_UUID)
                    bluetoothSocket?.connect()
                    inputStream = bluetoothSocket?.inputStream
                    outputStream = bluetoothSocket?.outputStream

                    sendCommand("ATZ")
                    Thread.sleep(500)
                    sendCommand("ATE0")
                    Thread.sleep(200)
                    sendCommand("ATSP0")
                    Thread.sleep(200)

                    isPolling = true
                    isReconnecting = false
                    runOnUiThread {
                        tvElmStatus.text = "ELM：已连接"
                        tvEcuStatus.text = "ECU：已连接"
                    }
                    startPolling()
                    return@Thread

                } catch (e: Exception) {
                    retryCount++
                    Thread.sleep(3000)
                }
            }
        }.start()
    }

    private fun disconnect() {
        isPolling = false
        isReconnecting = false
        try {
            bluetoothSocket?.close()
        } catch (e: Exception) { }
        bluetoothSocket = null
        inputStream = null
        outputStream = null
    }

    // ---------- CSV日志初始化 ----------
    private fun initCsvLog() {
        try {
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            if (dir != null && !dir.exists()) dir.mkdirs()
            val fileName = "OBD_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())}.csv"
            val file = File(dir, fileName)
            logWriter = FileWriter(file, true)
            // 写入表头
            logWriter?.write("时间,转速,涡轮压力,水温,进气温度,空燃比,负荷,节气门,短修,长修,歧管压力,车速,进气流量,点火提前角\n")
            logWriter?.flush()
            isLogging = true
        } catch (e: Exception) {
            isLogging = false
        }
    }

    // ---------- UI主框架 ----------
    private fun buildMainUI(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#000000"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val titleBar = buildTitleBar()
        val middleLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val sideMenu = buildSideMenu()
        contentContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
            )
        }

        val bottomBar = buildBottomBar()

        middleLayout.addView(sideMenu)
        middleLayout.addView(contentContainer)
        root.addView(titleBar)
        root.addView(middleLayout)
        root.addView(bottomBar)
        return root
    }

    private fun buildTitleBar(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1976D2"))
            setPadding(12.dp(), 0, 12.dp(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                48.dp()
            )
            addView(TextView(this@MainActivity).apply {
                text = "Subaru OBD 力狮2.5GT"
                setTextColor(Color.WHITE)
                textSize = 16f
            })
        }
    }

    private fun buildSideMenu(): LinearLayout {
        val menuLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1e1e1e"))
            layoutParams = LinearLayout.LayoutParams(
                120.dp(),
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        val menuItems = listOf(
            "仪表板" to { showDashboard() },
            "实时数据" to { showRealtime() },
            "涡轮波形" to { showBoostWave() },
            "故障诊断" to { showFault() },
            "冻结帧" to { readFreezeFrame() },
            "排放检测" to { checkImReady() },
            "行程统计" to { showTripStats() },
            "夜间模式" to { toggleNightMode() },
            "一键检测" to { startFullScan() }
        )

        menuItems.forEach { (text, action) ->
            val btn = TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                textSize = 13f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#7B1FA2"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    42.dp()
                ).apply {
                    bottomMargin = 2.dp()
                }
                setOnClickListener { action() }
            }
            menuLayout.addView(btn)
        }
        return menuLayout
    }

    private fun buildBottomBar(): LinearLayout {
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1e1e1e"))
            setPadding(8.dp(), 4.dp(), 8.dp(), 4.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                40.dp()
            )
        }

        tvElmStatus = TextView(this).apply {
            text = "ELM：未连接"
            setTextColor(Color.WHITE)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvEcuStatus = TextView(this).apply {
            text = "ECU：未连接"
            setTextColor(Color.WHITE)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvBattery = TextView(this).apply {
            text = "电瓶：-- V"
            setTextColor(Color.WHITE)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvConnect = TextView(this).apply {
            text = "连接"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#7B1FA2"))
            layoutParams = LinearLayout.LayoutParams(72.dp(), 32.dp())
            setOnClickListener {
                if (checkBluetoothPermissions() && bluetoothAdapter?.isEnabled == true) {
                    showDeviceListDialog()
                } else {
                    checkBluetoothEnabled()
                }
            }
        }

        bottomBar.addView(tvElmStatus)
        bottomBar.addView(tvEcuStatus)
        bottomBar.addView(tvBattery)
        bottomBar.addView(tvConnect)
        return bottomBar
    }

    // ---------- 页面切换 ----------
    private fun showDashboard() {
        contentContainer.removeAllViews()
        contentContainer.addView(buildDashboardPage())
    }

    private fun showRealtime() {
        contentContainer.removeAllViews()
        contentContainer.addView(buildRealtimePage())
    }

    private fun showBoostWave() {
        contentContainer.removeAllViews()
        boostWaveView = BoostWaveView(this)
        contentContainer.addView(boostWaveView)
    }

    private fun showFault() {
        contentContainer.removeAllViews()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(), 20.dp(), 20.dp(), 20.dp())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        tvFaultResult = TextView(this).apply {
            text = "等待检测..."
            setTextColor(Color.WHITE)
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val clearBtn = TextView(this).apply {
            text = "清除故障码"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#D32F2F"))
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                48.dp()
            )
            setOnClickListener { clearFaultCodes() }
        }
        page.addView(tvFaultResult)
        page.addView(clearBtn)
        contentContainer.addView(page)
    }

    // ---------- 冻结帧功能 ----------
    private fun readFreezeFrame() {
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp(), 16.dp(), 16.dp(), 16.dp())
        }
        val title = TextView(this).apply {
            text = "冻结帧数据（故障触发时工况）"
            setTextColor(Color.WHITE)
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12.dp() }
        }
        val content = TextView(this).apply {
            text = "读取中..."
            setTextColor(Color.WHITE)
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(title)
        container.addView(content)
        scroll.addView(container)
        contentContainer.addView(scroll)

        Thread {
            try {
                sendCommand("02")
                val resp = readResponse()
                runOnUiThread {
                    content.text = if (resp.contains("NO DATA") || resp.isBlank()) {
                        "当前无冻结帧数据\n\n说明：没有未清除的故障码时，冻结帧为空。"
                    } else {
                        "原始数据：\n$resp\n\n冻结帧记录了故障触发瞬间的发动机工况，可用于排查偶发故障。"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { content.text = "读取失败" }
            }
        }.start()
    }

    // ---------- I/M排放就绪检测 ----------
    private fun checkImReady() {
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp(), 16.dp(), 16.dp(), 16.dp())
        }
        val title = TextView(this).apply {
            text = "I/M 排放就绪状态"
            setTextColor(Color.WHITE)
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12.dp() }
        }
        val content = TextView(this).apply {
            text = "检测中..."
            setTextColor(Color.WHITE)
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(title)
        container.addView(content)
        scroll.addView(container)
        contentContainer.addView(scroll)

        Thread {
            try {
                sendCommand("0101")
                val resp = readResponse()
                runOnUiThread {
                    content.text = if (resp.isBlank()) {
                        "读取失败"
                    } else {
                        "原始数据：\n$resp\n\n说明：\n- 位0：MIL灯状态\n- 位1-7：故障码数量\n- 后续位：各排放系统就绪状态\n\n全部就绪才可通过年检，清码后需行驶完成驾驶循环。"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { content.text = "检测失败" }
            }
        }.start()
    }

    // ---------- 行程统计 ----------
    private fun showTripStats() {
        contentContainer.removeAllViews()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(20.dp(), 20.dp(), 20.dp(), 20.dp())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val duration = (System.currentTimeMillis() - tripStartTime) / 1000 / 60
        val items = listOf(
            "本次运行时间" to "${duration} 分钟",
            "最高转速" to "${String.format("%.0f", tripMaxRpm)} rpm",
            "最高涡轮压力" to "${String.format("%.2f", tripMaxBoost)} bar",
            "最高水温" to "${String.format("%.0f", tripMaxEct)} ℃",
            "最大发动机负荷" to "${String.format("%.0f", tripMaxLoad)} %",
            "爆震退角次数" to "$knockRetardCount 次"
        )

        items.forEach { (label, value) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(8.dp(), 12.dp(), 8.dp(), 12.dp())
                setBackgroundColor(Color.parseColor("#1e1e1e"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 4.dp() }
            }
            val labelTv = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val valueTv = TextView(this).apply {
                text = value
                setTextColor(Color.parseColor("#FF9800"))
                textSize = 16f
                gravity = Gravity.END
            }
            row.addView(labelTv)
            row.addView(valueTv)
            container.addView(row)
        }

        contentContainer.addView(container)
    }

    // ---------- 夜间模式切换 ----------
    private fun toggleNightMode() {
        nightMode = !nightMode
        val bgColor = if (nightMode) Color.BLACK else Color.parseColor("#121212")
        val cardColor = if (nightMode) Color.BLACK else Color.parseColor("#1e1e1e")

        contentContainer.setBackgroundColor(bgColor)
        Toast.makeText(this, if (nightMode) "夜间模式已开启" else "夜间模式已关闭", Toast.LENGTH_SHORT).show()
    }

    // ---------- 实时数据页面 ----------
    private fun buildRealtimePage(): View {
        val scrollView = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp())
        }

        val items = listOf(
            "发动机转速" to "rpm" to "010C",
            "涡轮压力" to "bar" to "BOOST",
            "冷却液温度" to "℃" to "0105",
            "进气温度" to "℃" to "010F",
            "发动机负荷" to "%" to "0104",
            "节气门开度" to "%" to "0111",
            "短期燃油修正" to "%" to "0106",
            "长期燃油修正" to "%" to "0107",
            "进气歧管压力" to "kPa" to "010B",
            "车速" to "km/h" to "010D",
            "空气流量" to "g/s" to "0110",
            "空燃比" to "" to "0134",
            "点火提前角" to "°" to "010E",
            "中冷效率" to "%" to "EFF",
            "电瓶电压" to "V" to "0142"
        )

        items.forEach { pair ->
            val (label, unit) = pair.first
            val key = pair.second
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(8.dp(), 12.dp(), 8.dp(), 12.dp())
                setBackgroundColor(Color.parseColor("#1e1e1e"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 2.dp() }
            }
            val labelTv = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val valueTv = TextView(this).apply {
                text = "-- $unit"
                setTextColor(Color.parseColor("#FF9800"))
                textSize = 16f
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                tag = "rt_$key"
            }
            row.addView(labelTv)
            row.addView(valueTv)
            container.addView(row)
        }

        scrollView.addView(container)
        return scrollView
    }

    // ---------- 仪表板页面 ----------
    private fun buildDashboardPage(): View {
        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4.dp(), 4.dp(), 4.dp(), 4.dp())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val row1 = buildRow()
        tvRpm = buildItem("0\nrpm", "#ffffff", 22)
        tvBoost = buildItem("0.0\nbar", "#FF9800", 22)
        tvAfr = buildItem("0.0\n空燃比", "#ffffff", 22)
        tvEct = buildItem("0\n℃水温", "#4CAF50", 22)
        row1.addView(tvRpm, buildItemParam())
        row1.addView(tvBoost, buildItemParam())
        row1.addView(tvAfr, buildItemParam())
        row1.addView(tvEct, buildItemParam())

        val row2 = buildRow()
        tvIat = buildItem("0\n℃进气", "#ffffff", 18)
        tvLoad = buildItem("0\n%负荷", "#ffffff", 18)
        tvThrottle = buildItem("0\n%节气门", "#ffffff", 18)
        tvStft = buildItem("0.0\n%短修", "#ffffff", 18)
        row2.addView(tvIat, buildItemParam())
        row2.addView(tvLoad, buildItemParam())
        row2.addView(tvThrottle, buildItemParam())
        row2.addView(tvStft, buildItemParam())

        val row3 = buildRow()
        tvMap = buildItem("0\nkPa歧管", "#ffffff", 18)
        tvSpeed = buildItem("0\nkm/h", "#ffffff", 18)
        tvMaf = buildItem("0.0\ng/s进气", "#ffffff", 18)
        tvLtft = buildItem("0.0\n%长修", "#ffffff", 18)
        row3.addView(tvMap, buildItemParam())
        row3.addView(tvSpeed, buildItemParam())
        row3.addView(tvMaf, buildItemParam())
        row3.addView(tvLtft, buildItemParam())

        mainLayout.addView(row1, buildRowParam())
        mainLayout.addView(row2, buildRowParam())
        mainLayout.addView(row3, buildRowParam())
        return mainLayout
    }

    // ---------- 涡轮波形自定义View ----------
    inner class BoostWaveView(context: android.content.Context) : View(context) {
        private val paint = Paint().apply {
            color = Color.parseColor("#FF9800")
            strokeWidth = 2f
            style = Paint.Style.STROKE
            isAntiAlias = true
        }
        private val maxPoints = 200
        private val values = LinkedBlockingQueue<Float>(maxPoints)

        fun addValue(value: Float) {
            if (values.size >= maxPoints) values.poll()
            values.offer(value)
            postInvalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (values.size < 2) return

            val w = width.toFloat()
            val h = height.toFloat()
            val maxBoost = 1.5f
            val stepX = w / (maxPoints - 1)

            var lastX = 0f
            var lastY = h
            var index = 0

            values.forEach { value ->
                val x = index * stepX
                val y = h - (value.coerceAtLeast(0f) / maxBoost) * h
                canvas.drawLine(lastX, lastY, x, y, paint)
                lastX = x
                lastY = y
                index++
            }
        }
    }

    // ---------- 辅助构建方法 ----------
    private fun buildRow(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 4f
        }
    }

    private fun buildRowParam(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply {
            topMargin = 3.dp()
        }
    }

    private fun buildItemParam(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1f
        ).apply {
            marginEnd = 3.dp()
        }
    }

    private fun buildItem(text: String, color: String, sizeSp: Int): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor(color))
            textSize = sizeSp.toFloat()
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#1e1e1e"))
        }
    }

    private fun Int.dp(): Int {
        val density = resources.displayMetrics.density
        return (this * density).toInt()
    }

    // ---------- 数据轮询 ----------
    private fun startPolling() {
        val cmds = listOf(
            "010C", "010B", "0105", "010F",
            "0104", "0111", "0106", "0107",
            "010D", "0110", "0133", "0134",
            "0142", "010E"
        )

        Thread {
            while (isPolling && bluetoothSocket?.isConnected == true) {
                try {
                    for (cmd in cmds) {
                        if (!isPolling) break
                        sendCommand(cmd)
                        val resp = readResponse()
                        dataMap[cmd] = parseResponse(cmd, resp)
                    }
                    runOnUiThread { updateAllUI() }
                    writeCsvLog()
                    Thread.sleep(200)
                } catch (e: Exception) {
                    isPolling = false
                    startReconnectLoop()
                    break
                }
            }
        }.start()
    }

    private fun sendCommand(cmd: String) {
        try {
            outputStream?.write((cmd + "\r").toByteArray())
            outputStream?.flush()
        } catch (e: Exception) { }
    }

    private fun readResponse(): String {
        return try {
            val buffer = ByteArray(1024)
            Thread.sleep(50)
            val len = inputStream?.read(buffer) ?: 0
            String(buffer, 0, len).trim()
        } catch (e: Exception) {
            throw e
        }
    }

    private fun parseResponse(cmd: String, response: String): Float {
        return try {
            val bytes = response.trim().split(" ").map { it.toIntOrNull(16) ?: 0 }
            if (bytes.size < 3) return 0f
            val a = bytes[2]
            val b = if (bytes.size > 3) bytes[3] else 0

            when (cmd) {
                "010C" -> (a * 256 + b) / 4f
                "0105", "010F" -> (a - 40).toFloat()
                "0104", "0111" -> a * 100f / 255f
                "0106", "0107" -> (a - 128) * 100f / 128f
                "010D" -> a.toFloat()
                "010B", "0133" -> a.toFloat()
                "0110" -> (a * 256 + b) / 100f
                "0134" -> (a * 256 + b) / 32768f * 14.7f
                "0142" -> (a * 256 + b) / 1000f
                "010E" -> (a - 64).toFloat() // 点火提前角
                else -> 0f
            }
        } catch (e: Exception) {
            0f
        }
    }

    // ---------- 统一更新所有UI ----------
    private fun updateAllUI() {
        try {
            val rpm = dataMap["010C"] ?: 0f
            val map = dataMap["010B"] ?: 0f
            val atm = dataMap["0133"] ?: 101.3f
            val boost = (map - atm) / 100f
            val ect = dataMap["0105"] ?: 0f
            val iat = dataMap["010F"] ?: 0f
            val battery = dataMap["0142"] ?: 0f
            val ignAdv = dataMap["010E"] ?: 0f
            val throttle = dataMap["0111"] ?: 0f

            // 行程峰值更新
            if (rpm > tripMaxRpm) tripMaxRpm = rpm
            if (boost > tripMaxBoost) tripMaxBoost = boost
            if (ect > tripMaxEct) tripMaxEct = ect
            if (dataMap["0104"] ?: 0f > tripMaxLoad) tripMaxLoad = dataMap["0104"] ?: 0f

            // 爆震退角检测
            if (lastIgnAdvance > 0 && ignAdv < lastIgnAdvance - WARN_KNOCK_RETARD) {
                knockRetardCount++
                if (!warnKnock) {
                    warnKnock = true
                    toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
                }
            }
            lastIgnAdvance = ignAdv

            // 中冷效率计算（近似）
            val ambientTemp = 25f // 环境温度默认25℃，可接入室外温度修正
            val pressureRatio = map / atm
            val idealIat = ambientTemp * Math.pow(pressureRatio.toDouble(), 0.286).toFloat()
            val intercoolerEff = ((idealIat - ambientTemp) - (iat - ambientTemp)) / (idealIat - ambientTemp) * 100f

            // 仪表板更新 + 告警变色
            tvRpm.text = "${String.format("%.0f", rpm)}\nrpm"

            tvBoost.text = "${String.format("%.1f", boost)}\nbar"
            val boostColor = if (boost >= WARN_BOOST) Color.RED else Color.parseColor("#FF9800")
            tvBoost.setTextColor(boostColor)
            if (boost >= WARN_BOOST && !warnBoost) {
                warnBoost = true
                toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 300)
            } else if (boost < WARN_BOOST - 0.1f) {
                warnBoost = false
            }

            tvAfr.text = "${String.format("%.1f", dataMap["0134"] ?: 14.7f)}\n空燃比"

            tvEct.text = "${String.format("%.0f", ect)}\n℃水温"
            val ectColor = if (ect >= WARN_ECT) Color.RED else Color.parseColor("#4CAF50")
            tvEct.setTextColor(ectColor)
            if (ect >= WARN_ECT && !warnEct) {
                warnEct = true
                toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 500)
            } else if (ect < WARN_ECT - 2f) {
                warnEct = false
            }

            tvIat.text = "${String.format("%.0f", iat)}\n℃进气"
            tvLoad.text = "${String.format("%.0f", dataMap["0104"] ?: 0f)}\n%负荷"
            tvThrottle.text = "${String.format("%.0f", throttle)}\n%节气门"
            tvStft.text = "${String.format("%.1f", dataMap["0106"] ?: 0f)}\n%短修"
            tvMap.text = "${String.format("%.0f", map)}\nkPa歧管"
            tvSpeed.text = "${String.format("%.0f", dataMap["010D"] ?: 0f)}\nkm/h"
            tvMaf.text = "${String.format("%.1f", dataMap["0110"] ?: 0f)}\ng/s进气"
            tvLtft.text = "${String.format("%.1f", dataMap["0107"] ?: 0f)}\n%长修"

            // 底部电瓶电压
            tvBattery.text = "电瓶：${String.format("%.1f", battery)} V"

            // 涡轮波形更新
            if (::boostWaveView.isInitialized) {
                boostWaveView.addValue(boost.coerceAtLeast(0f))
            }

            // 实时数据页更新
            updateRealtimePage(boost, intercoolerEff)

            // 涡轮迟滞测试逻辑
            if (throttle > 30f && lastThrottle <= 20f && !isLagTesting) {
                isLagTesting = true
                boostStartTs = System.currentTimeMillis()
            }
            if (isLagTesting && boost >= 0.5f) {
                lagTestResult = (System.currentTimeMillis() - boostStartTs) / 1000f
                isLagTesting = false
            }
            lastThrottle = throttle

        } catch (e: Exception) { }
    }

    private fun updateRealtimePage(boost: Float, intercoolerEff: Float) {
        try {
            val map2 = mapOf(
                "rt_010C" to "${String.format("%.0f", dataMap["010C"] ?: 0f)} rpm",
                "rt_BOOST" to "${String.format("%.2f", boost)} bar",
                "rt_0105" to "${String.format("%.0f", dataMap["0105"] ?: 0f)} ℃",
                "rt_010F" to "${String.format("%.0f", dataMap["010F"] ?: 0f)} ℃",
                "rt_0104" to "${String.format("%.1f", dataMap["0104"] ?: 0f)} %",
                "rt_0111" to "${String.format("%.1f", dataMap["0111"] ?: 0f)} %",
                "rt_0106" to "${String.format("%.1f", dataMap["0106"] ?: 0f)} %",
                "rt_0107" to "${String.format("%.1f", dataMap["0107"] ?: 0f)} %",
                "rt_010B" to "${String.format("%.0f", dataMap["010B"] ?: 0f)} kPa",
                "rt_010D" to "${String.format("%.0f", dataMap["010D"] ?: 0f)} km/h",
                "rt_0110" to "${String.format("%.2f", dataMap["0110"] ?: 0f)} g/s",
                "rt_0134" to String.format("%.2f", dataMap["0134"] ?: 14.7f),
                "rt_010E" to "${String.format("%.1f", dataMap["010E"] ?: 0f)} °",
                "rt_EFF" to "${String.format("%.0f", intercoolerEff.coerceIn(0f, 100f))} %",
                "rt_0142" to "${String.format("%.2f", dataMap["0142"] ?: 0f)} V"
            )

            map2.forEach { (tag, value) ->
                contentContainer.findViewWithTag<TextView>(tag)?.text = value
            }
        } catch (e: Exception) { }
    }

    // ---------- CSV日志写入 ----------
    private fun writeCsvLog() {
        if (!isLogging || logWriter == null) return
        try {
            val time = logTimeFormat.format(Date())
            val line = listOf(
                time,
                String.format("%.0f", dataMap["010C"] ?: 0f),
                String.format("%.2f", (dataMap["010B"] ?: 0f) - (dataMap["0133"] ?: 101.3f) / 100f),
                String.format("%.0f", dataMap["0105"] ?: 0f),
                String.format("%.0f", dataMap["010F"] ?: 0f),
                String.format("%.2f", dataMap["0134"] ?: 14.7f),
                String.format("%.1f", dataMap["0104"] ?: 0f),
                String.format("%.1f", dataMap["0111"] ?: 0f),
                String.format("%.1f", dataMap["0106"] ?: 0f),
                String.format("%.1f", dataMap["0107"] ?: 0f),
                String.format("%.0f", dataMap["010B"] ?: 0f),
                String.format("%.0f", dataMap["010D"] ?: 0f),
                String.format("%.2f", dataMap["0110"] ?: 0f),
                String.format("%.1f", dataMap["010E"] ?: 0f)
            ).joinToString(",")
            logWriter?.write(line + "\n")
            logWriter?.flush()
        } catch (e: Exception) { }
    }

    // ---------- 故障诊断 ----------
    private fun startFullScan() {
        showFault()
        Thread {
            try {
                sendCommand("03")
                val resp = readResponse()
                runOnUiThread {
                    if (resp.contains("NO DATA") || resp.isBlank()) {
                        tvFaultResult.text = "系统正常，无故障码"
                    } else {
                        val codes = resp.split(" ").filter { it.matches(Regex("[PBCU][0-9A-F]{4}")) }
                        val sb = StringBuilder()
                        sb.append("检测到 ${codes.size} 个故障码：\n\n")
                        codes.forEach { code ->
                            sb.append("● $code\n")
                            sb.append("  ${dtcMap[code] ?: "暂无释义"}\n\n")
                        }
                        tvFaultResult.text = sb.toString()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { tvFaultResult.text = "检测失败" }
            }
        }.start()
    }

    private fun clearFaultCodes() {
        AlertDialog.Builder(this)
            .setTitle("确认清除")
            .setMessage("确定要清除所有故障码和冻结帧数据吗？")
            .setPositiveButton("确定") { _, _ ->
                Thread {
                    try {
                        sendCommand("04")
                        readResponse()
                        runOnUiThread {
                            Toast.makeText(this, "故障码已清除", Toast.LENGTH_SHORT).show()
                            tvFaultResult.text = "已清除，请重新检测"
                            knockRetardCount = 0
                        }
                    } catch (e: Exception) {
                        runOnUiThread { Toast.makeText(this, "清除失败", Toast.LENGTH_SHORT).show() }
                    }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 熄火涡轮冷却提示 ----------
    private fun showTurboCoolTip() {
        if (tripMaxBoost > 0.5f) {
            AlertDialog.Builder(this)
                .setTitle("涡轮保护提示")
                .setMessage("本次行驶增压较高，建议怠速运转30-60秒，待涡轮冷却后再熄火，延长涡轮使用寿命。")
                .setPositiveButton("知道了", null)
                .show()
        }
    }

    override fun onBackPressed() {
        showTurboCoolTip()
        super.onBackPressed()
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnect()
        lastConnectedDevice = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try {
            logWriter?.close()
        } catch (e: Exception) { }
        try {
            toneGenerator.release()
        } catch (e: Exception) { }
    }
}
