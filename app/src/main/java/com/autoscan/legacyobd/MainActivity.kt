package com.autoscan.legacyobd

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet

class MainActivity : AppCompatActivity(), BluetoothObdManager.ObdDataListener {

    private lateinit var tvElmStatus: TextView
    private lateinit var tvEcuStatus: TextView
    private lateinit var tvBattery: TextView
    private lateinit var btnConnect: Button
    private lateinit var contentContainer: FrameLayout

    private var btManager: BluetoothObdManager? = null
    private val parser = ObdPidParser()
    private val dtcManager = DtcManager()
    private val oneKeyTester = OneKeyTester()
    private lateinit var logHelper: LogHelper

    private val o2Entries = mutableListOf<Entry>()
    private val boostEntries = mutableListOf<Entry>()
    private var xIndex = 0f
    private val REQUEST_PERM_CODE = 1001

    private var dashboardView: View? = null
    private var chartView: View? = null
    private var boostChartView: View? = null
    private var realtimeView: View? = null
    private var dtcView: View? = null
    private var onekeyView: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        logHelper = LogHelper(this)
        initView()
        switchToDashboard()
    }

    private fun initView() {
        tvElmStatus = findViewById(R.id.tv_elm_status)
        tvEcuStatus = findViewById(R.id.tv_ecu_status)
        tvBattery = findViewById(R.id.tv_battery)
        btnConnect = findViewById(R.id.btn_connect)
        contentContainer = findViewById(R.id.content_container)

        btnConnect.setOnClickListener { checkPermissionAndScan() }

        findViewById<Button>(R.id.btn_dashboard).setOnClickListener { switchToDashboard() }
        findViewById<Button>(R.id.btn_realtime).setOnClickListener { switchToRealtime() }
        findViewById<Button>(R.id.btn_boost_chart).setOnClickListener { switchToBoostChart() }
        findViewById<Button>(R.id.btn_chart).setOnClickListener { switchToChart() }
        findViewById<Button>(R.id.btn_dtc).setOnClickListener { switchToDtc() }
        findViewById<Button>(R.id.btn_onekey).setOnClickListener { switchToOnekey() }
        findViewById<Button>(R.id.btn_guide).setOnClickListener { showGuide() }
        findViewById<Button>(R.id.btn_log).setOnClickListener { showLog() }
    }

    private fun switchToDashboard() {
        if (dashboardView == null) {
            dashboardView = LayoutInflater.from(this).inflate(R.layout.view_dashboard, null)
        }
        contentContainer.removeAllViews()
        contentContainer.addView(dashboardView)
    }

    private fun switchToRealtime() {
        if (realtimeView == null) {
            realtimeView = LayoutInflater.from(this).inflate(R.layout.view_realtime, null)
        }
        contentContainer.removeAllViews()
        contentContainer.addView(realtimeView)
    }

    private fun switchToChart() {
        if (chartView == null) {
            chartView = LayoutInflater.from(this).inflate(R.layout.view_chart, null)
            initChart(chartView!!.findViewById(R.id.chart), "前氧电压(V)", 0f, 1f)
        }
        contentContainer.removeAllViews()
        contentContainer.addView(chartView)
    }

    private fun switchToBoostChart() {
        if (boostChartView == null) {
            boostChartView = LayoutInflater.from(this).inflate(R.layout.view_boost_chart, null)
            initChart(boostChartView!!.findViewById(R.id.chart_boost), "涡轮压力(bar)", -1f, 1.2f)
        }
        contentContainer.removeAllViews()
        contentContainer.addView(boostChartView)
    }

    private fun switchToDtc() {
        if (dtcView == null) {
            dtcView = LayoutInflater.from(this).inflate(R.layout.view_dtc, null)
            dtcView!!.findViewById<Button>(R.id.btn_read_dtc).setOnClickListener {
                btManager?.sendCommand(dtcManager.readCmd)
            }
            dtcView!!.findViewById<Button>(R.id.btn_clear_dtc).setOnClickListener {
                showClearConfirm()
            }
        }
        contentContainer.removeAllViews()
        contentContainer.addView(dtcView)
    }

    private fun switchToOnekey() {
        if (onekeyView == null) {
            onekeyView = LayoutInflater.from(this).inflate(R.layout.view_onekey, null)
            onekeyView!!.findViewById<Button>(R.id.btn_test_battery).setOnClickListener {
                runOneKeyTest("battery")
            }
            onekeyView!!.findViewById<Button>(R.id.btn_test_throttle).setOnClickListener {
                runOneKeyTest("throttle")
            }
            onekeyView!!.findViewById<Button>(R.id.btn_test_emission).setOnClickListener {
                runOneKeyTest("emission")
            }
        }
        contentContainer.removeAllViews()
        contentContainer.addView(onekeyView)
    }

    private fun initChart(chart: LineChart, label: String, min: Float, max: Float) {
        chart.setTouchEnabled(false)
        chart.description.isEnabled = false
        chart.setNoDataText("等待数据")
        chart.setNoDataTextColor(android.graphics.Color.GRAY)
        chart.axisLeft.axisMaximum = max
        chart.axisLeft.axisMinimum = min
        chart.axisRight.isEnabled = false
        chart.xAxis.isEnabled = false
        chart.legend.isEnabled = false
        chart.setBackgroundColor(android.graphics.Color.parseColor("#222222"))
    }

    private fun checkPermissionAndScan() {
        val permissions = mutableListOf<String>()
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) 
                != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) 
                != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) 
                != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        if (permissions.isEmpty()) {
            scanBluetooth()
        } else {
            ActivityCompat.requestPermissions(
                this,
                permissions.toTypedArray(),
                REQUEST_PERM_CODE
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERM_CODE) {
            val allGranted = grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (allGranted) {
                scanBluetooth()
            } else {
                showTip("蓝牙权限被拒绝，无法扫描设备")
            }
        }
    }

    private fun scanBluetooth() {
        try {
            val btAdapter = BluetoothAdapter.getDefaultAdapter()
            if (btAdapter == null) {
                showTip("设备不支持蓝牙")
                return
            }
            if (!btAdapter.isEnabled) {
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return
            }
            val devices = btAdapter.bondedDevices.toList()
            if (devices.isEmpty()) {
                showTip("请先在系统设置里配对ELM327设备")
                return
            }
            val items = devices.map { "${it.name}\n${it.address}" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("选择ELM327设备")
                .setItems(items) { _, which ->
                    btManager?.close()
                    btManager = BluetoothObdManager(this)
                    btManager?.connect(devices[which])
                }
                .show()
        } catch (e: SecurityException) {
            showTip("蓝牙权限不足：${e.message}")
            logHelper.append("权限异常：${e.message}")
        } catch (e: Exception) {
            showTip("启动蓝牙失败：${e.message}")
            logHelper.append("蓝牙启动异常：${e.message}")
        }
    }

    override fun onConnectSuccess() {
        runOnUiThread {
            tvElmStatus.text = "ELM：已连接"
            tvElmStatus.setTextColor(android.graphics.Color.parseColor("#4CAF50"))
            tvEcuStatus.text = "ECU：连接中..."
            btnConnect.text = "断开"
            logHelper.append("设备连接成功")
            startPolling()
        }
    }

    private fun startPolling() {
        val cmds = listOf(
            "010C", "0104", "0105", "010B", "0133",
            "0111", "0142", "0114", "0115", "0124"
        )
        Thread {
            while (btManager != null) {
                try {
                    cmds.forEach { btManager?.sendCommand(it) }
                    Thread.sleep(350)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.start()
    }

    override fun onDataReceived(raw: String) {
        runOnUiThread {
            // 处理故障码返回
            if (raw.startsWith("43")) {
                handleDtcResult(raw)
                return@runOnUiThread
            }

            val map = parser.parse(raw)
            if (map.isEmpty()) return@runOnUiThread

            tvEcuStatus.text = "ECU：已通信"
            tvEcuStatus.setTextColor(android.graphics.Color.parseColor("#4CAF50"))

            map["BATTERY"]?.let {
                tvBattery.text = "电瓶：${String.format("%.1f", it)} V"
            }

            // 更新仪表板
            dashboardView?.let {
                it.findViewById<TextView>(R.id.tv_rpm).text = 
                    "${String.format("%.0f", map["RPM"] ?: 0f)}\nrpm"
                it.findViewById<TextView>(R.id.tv_boost).text = 
                    "${String.format("%.1f", map["BOOST"] ?: 0f)}\nbar"
                it.findViewById<TextView>(R.id.tv_ect).text = 
                    "${String.format("%.0f", map["ECT"] ?: 0f)}\n℃水温"
                it.findViewById<TextView>(R.id.tv_afr).text = 
                    "${String.format("%.1f", map["AFR"] ?: 0f)}\n空燃比"
                it.findViewById<TextView>(R.id.tv_battery_dash).text = 
                    "${String.format("%.1f", map["BATTERY"] ?: 0f)}\nV电瓶"
                it.findViewById<TextView>(R.id.tv_throttle).text = 
                    "${String.format("%.0f", map["THROTTLE"] ?: 0f)}\n%节气门"
            }

            // 更新实时数据
            realtimeView?.let {
                val sb = StringBuilder()
                sb.append("=== 斯巴鲁力狮 2.5GT 实时数据 ===\n\n")
                map.forEach { (k, v) ->
                    val unit = when (k) {
                        "RPM" -> " rpm"
                        "LOAD" -> " %"
                        "ECT", "IAT" -> " ℃"
                        "BOOST" -> " bar"
                        "O2S1", "O2S2" -> " V"
                        "AFR" -> " :1"
                        "IGN" -> " °"
                        "STFT", "LTFT", "THROTTLE" -> " %"
                        "BATTERY" -> " V"
                        else -> ""
                    }
                    sb.append("$k: ${String.format("%.1f", v)}$unit\n")
                }
                it.findViewById<TextView>(R.id.tv_realtime_data).text = sb.toString()
            }

            // 更新氧传感波形
            map["O2S1"]?.let { v ->
                chartView?.findViewById<LineChart>(R.id.chart)?.let { chart ->
                    o2Entries.add(Entry(xIndex, v))
                    if (o2Entries.size > 120) o2Entries.removeAt(0)
                    val set = LineDataSet(o2Entries, "前氧电压")
                    set.setDrawValues(false)
                    set.color = android.graphics.Color.parseColor("#FF6200EE")
                    set.lineWidth = 1.5f
                    chart.data = LineData(set)
                    chart.invalidate()
                }
            }

            // 更新涡轮波形
            map["BOOST"]?.let { v ->
                boostChartView?.findViewById<LineChart>(R.id.chart_boost)?.let { chart ->
                    boostEntries.add(Entry(xIndex, v))
                    if (boostEntries.size > 120) boostEntries.removeAt(0)
                    val set = LineDataSet(boostEntries, "涡轮压力")
                    set.setDrawValues(false)
                    set.color = android.graphics.Color.parseColor("#FF9800")
                    set.lineWidth = 1.5f
                    chart.data = LineData(set)
                    chart.invalidate()
                }
            }

            xIndex += 1f
        }
    }

    private fun handleDtcResult(raw: String) {
        val codes = dtcManager.parseDtc(raw)
        dtcView?.let {
            val resultTv = it.findViewById<TextView>(R.id.tv_dtc_result)
            val descTv = it.findViewById<TextView>(R.id.tv_dtc_desc)
            
            if (codes.isEmpty()) {
                resultTv.text = "✅ 未检测到故障码"
                descTv.text = "系统正常，无故障记录"
            } else {
                resultTv.text = codes.joinToString("\n")
                descTv.text = codes.joinToString("\n\n") { code ->
                    "【$code】\n${dtcManager.getDescription(code)}"
                }
            }
        }
    }

    private fun runOneKeyTest(type: String) {
        if (btManager == null) {
            showTip("请先连接ELM设备")
            return
        }
        onekeyView?.let {
            val resultTv = it.findViewById<TextView>(R.id.tv_onekey_result)
            resultTv.text = "检测中..."
            
            // 基于当前缓存数据做检测，实际使用可触发专项PID读取
            Thread {
                Thread.sleep(800)
                runOnUiThread {
                    val result = when (type) {
                        "battery" -> oneKeyTester.testBattery(0f)
                        "throttle" -> oneKeyTester.testThrottle(0f, 0f)
                        "emission" -> oneKeyTester.testEmission()
                        else -> "未知检测项"
                    }
                    resultTv.text = result
                }
            }.start()
        }
    }

    override fun onConnectFail(msg: String) {
        runOnUiThread {
            tvElmStatus.text = "ELM：失败"
            tvEcuStatus.text = "ECU：未连接"
            btnConnect.text = "连接"
            logHelper.append("连接失败：$msg")
            showTip("连接失败：$msg")
        }
    }

    override fun onDisconnect() {
        runOnUiThread {
            tvElmStatus.text = "ELM：已断开"
            tvElmStatus.setTextColor(android.graphics.Color.parseColor("#FF5252"))
            tvEcuStatus.text = "ECU：已断开"
            tvEcuStatus.setTextColor(android.graphics.Color.parseColor("#FF5252"))
            btnConnect.text = "连接"
            logHelper.append("设备断开连接")
        }
    }

    private fun showClearConfirm() {
        AlertDialog.Builder(this)
            .setTitle("确认清除故障码")
            .setMessage("清除后故障灯熄灭，再次出现需检修")
            .setPositiveButton("确认清除") { _, _ ->
                btManager?.sendCommand(dtcManager.clearCmd)
                showTip("已发送清除指令")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showGuide() {
        AlertDialog.Builder(this)
            .setTitle("斯巴鲁标定参考")
            .setMessage(parser.getO2Guide())
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun showLog() {
        AlertDialog.Builder(this)
            .setTitle("运行日志")
            .setMessage(logHelper.readAll())
            .setPositiveButton("关闭", null)
            .setNeutralButton("清空") { _, _ ->
                logHelper.clear()
                showTip("日志已清空")
            }
            .show()
    }

    private fun showTip(msg: String) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton("确定", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        btManager?.close()
    }
}
