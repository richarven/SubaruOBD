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
import android.os.Bundle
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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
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

    // 故障页控件
    private lateinit var tvFaultResult: TextView

    // 底部状态栏
    private lateinit var tvElmStatus: TextView
    private lateinit var tvEcuStatus: TextView
    private lateinit var tvBattery: TextView
    private lateinit var tvConnect: TextView

    // 涡轮波形
    private lateinit var boostWaveView: BoostWaveView

    private val REQUEST_BLUETOOTH_PERM = 1001
    private val REQUEST_ENABLE_BLUETOOTH = 1002
    private val bluetoothAdapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }

    // 告警阈值
    private val WARN_ECT = 105f    // 水温超105℃告警
    private val WARN_BOOST = 1.2f  // 涡轮超1.2bar告警

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }

        // 屏幕常亮，车机常驻显示
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(buildMainUI())
        showDashboard()

        if (checkBluetoothPermissions()) {
            checkBluetoothEnabled()
        } else {
            requestBluetoothPermissions()
        }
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

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BLUETOOTH_PERM) {
            if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                checkBluetoothEnabled()
            } else {
                Toast.makeText(this, "蓝牙权限未授予", Toast.LENGTH_SHORT).show()
                tvElmStatus.text = "ELM：权限不足"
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
                        Thread.sleep(3000)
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
            "一键检测" to { startFullScan() }
        )

        menuItems.forEach { (text, action) ->
            val btn = TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                textSize = 14f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#7B1FA2"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    48.dp()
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
            textSize = 18f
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
                val y = h - (value / maxBoost) * h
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
            "010D", "0110", "0133", "0134", "0142"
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
                "0142" -> (a * 256 + b) / 1000f // 电瓶电压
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
            val battery = dataMap["0142"] ?: 0f

            // 仪表板更新 + 超限告警变色
            tvRpm.text = "${String.format("%.0f", rpm)}\nrpm"

            tvBoost.text = "${String.format("%.1f", boost)}\nbar"
            tvBoost.setTextColor(if (boost >= WARN_BOOST) Color.RED else Color.parseColor("#FF9800"))

            tvAfr.text = "${String.format("%.1f", dataMap["0134"] ?: 14.7f)}\n空燃比"

            tvEct.text = "${String.format("%.0f", ect)}\n℃水温"
            tvEct.setTextColor(if (ect >= WARN_ECT) Color.RED else Color.parseColor("#4CAF50"))

            tvIat.text = "${String.format("%.0f", dataMap["010F"] ?: 0f)}\n℃进气"
            tvLoad.text = "${String.format("%.0f", dataMap["0104"] ?: 0f)}\n%负荷"
            tvThrottle.text = "${String.format("%.0f", dataMap["0111"] ?: 0f)}\n%节气门"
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
            updateRealtimePage(boost)

        } catch (e: Exception) { }
    }

    private fun updateRealtimePage(boost: Float) {
        try {
            val map2 = mapOf(
                "010C" to "${String.format("%.0f", dataMap["010C"] ?: 0f)} rpm",
                "BOOST" to "${String.format("%.2f", boost)} bar",
                "0105" to "${String.format("%.0f", dataMap["0105"] ?: 0f)} ℃",
                "010F" to "${String.format("%.0f", dataMap["010F"] ?: 0f)} ℃",
                "0104" to "${String.format("%.1f", dataMap["0104"] ?: 0f)} %",
                "0111" to "${String.format("%.1f", dataMap["0111"] ?: 0f)} %",
                "0106" to "${String.format("%.1f", dataMap["0106"] ?: 0f)} %",
                "0107" to "${String.format("%.1f", dataMap["0107"] ?: 0f)} %",
                "010B" to "${String.format("%.0f", dataMap["010B"] ?: 0f)} kPa",
                "010D" to "${String.format("%.0f", dataMap["010D"] ?: 0f)} km/h",
                "0110" to "${String.format("%.2f", dataMap["0110"] ?: 0f)} g/s",
                "0134" to String.format("%.2f", dataMap["0134"] ?: 14.7f),
                "0142" to "${String.format("%.2f", dataMap["0142"] ?: 0f)} V"
            )

            contentContainer.findViewWithTag<TextView>("rt_010C")?.text = map2["010C"]
            contentContainer.findViewWithTag<TextView>("rt_BOOST")?.text = map2["BOOST"]
            contentContainer.findViewWithTag<TextView>("rt_0105")?.text = map2["0105"]
            contentContainer.findViewWithTag<TextView>("rt_010F")?.text = map2["010F"]
            contentContainer.findViewWithTag<TextView>("rt_0104")?.text = map2["0104"]
            contentContainer.findViewWithTag<TextView>("rt_0111")?.text = map2["0111"]
            contentContainer.findViewWithTag<TextView>("rt_0106")?.text = map2["0106"]
            contentContainer.findViewWithTag<TextView>("rt_0107")?.text = map2["0107"]
            contentContainer.findViewWithTag<TextView>("rt_010B")?.text = map2["010B"]
            contentContainer.findViewWithTag<TextView>("rt_010D")?.text = map2["010D"]
            contentContainer.findViewWithTag<TextView>("rt_0110")?.text = map2["0110"]
            contentContainer.findViewWithTag<TextView>("rt_0134")?.text = map2["0134"]
            contentContainer.findViewWithTag<TextView>("rt_0142")?.text = map2["0142"]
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
                    tvFaultResult.text = if (resp.contains("NO DATA") || resp.isBlank()) {
                        "系统正常，无故障码"
                    } else {
                        "故障码：\n$resp"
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
            .setMessage("确定要清除所有故障码吗？")
            .setPositiveButton("确定") { _, _ ->
                Thread {
                    try {
                        sendCommand("04")
                        readResponse()
                        runOnUiThread {
                            Toast.makeText(this, "故障码已清除", Toast.LENGTH_SHORT).show()
                            tvFaultResult.text = "已清除，请重新检测"
                        }
                    } catch (e: Exception) {
                        runOnUiThread { Toast.makeText(this, "清除失败", Toast.LENGTH_SHORT).show() }
                    }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnect()
        lastConnectedDevice = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
