package com.autoscan.legacyobd

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet

class MainActivity : AppCompatActivity(), BluetoothObdManager.ObdDataListener {

    private lateinit var tvData: TextView
    private lateinit var chart: LineChart
    private lateinit var btnConnect: Button
    private lateinit var btnDtc: Button
    private lateinit var btnClear: Button
    private lateinit var btnGuide: Button
    private lateinit var btnLog: Button

    private var btManager: BluetoothObdManager? = null
    private val parser = ObdPidParser()
    private val dtcManager = DtcManager()
    private lateinit var logHelper: LogHelper

    private val o2Entries = mutableListOf<Entry>()
    private var xIndex = 0f
    private val REQUEST_PERM_CODE = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        logHelper = LogHelper(this)
        initView()
        initChart()
    }

    private fun initView() {
        tvData = findViewById(R.id.tv_data)
        chart = findViewById(R.id.chart)
        btnConnect = findViewById(R.id.btn_connect)
        btnDtc = findViewById(R.id.btn_dtc)
        btnClear = findViewById(R.id.btn_clear)
        btnGuide = findViewById(R.id.btn_guide)
        btnLog = findViewById(R.id.btn_log)

        btnConnect.setOnClickListener { checkPermissionAndScan() }
        btnDtc.setOnClickListener { btManager?.sendCommand(dtcManager.readCmd) }
        btnClear.setOnClickListener { showClearConfirm() }
        btnGuide.setOnClickListener { showGuide() }
        btnLog.setOnClickListener { showLog() }
    }

    private fun initChart() {
        chart.setTouchEnabled(false)
        chart.description.isEnabled = false
        chart.setNoDataText("等待连接设备")
        chart.setNoDataTextColor(android.graphics.Color.GRAY)
        chart.axisLeft.axisMaximum = 1f
        chart.axisLeft.axisMinimum = 0f
        chart.axisRight.isEnabled = false
        chart.xAxis.isEnabled = false
        chart.legend.isEnabled = false
        chart.setBackgroundColor(android.graphics.Color.parseColor("#22000000"))
    }

    private fun checkPermissionAndScan() {
        val permissions = mutableListOf<String>()
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // 安卓12+ 申请蓝牙专属权限
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) 
                != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) 
                != PackageManager.PERMISSION_GRANTED) {
                permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        } else {
            // 安卓11及以下 申请位置权限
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
            tvData.text = "✅ 连接成功，开始读取数据"
            logHelper.append("设备连接成功")
            startPolling()
        }
    }

    private fun startPolling() {
        val cmds = listOf("010C", "0104", "0105", "010B", "0133", "0114", "0115", "0124")
        Thread {
            while (btManager != null) {
                try {
                    cmds.forEach { btManager?.sendCommand(it) }
                    Thread.sleep(300)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.start()
    }

    override fun onDataReceived(raw: String) {
        runOnUiThread {
            val map = parser.parse(raw)
            if (map.isEmpty()) return@runOnUiThread

            val sb = StringBuilder()
            sb.append("=== 斯巴鲁力狮 2.5GT ===\n")
            map.forEach { (k, v) ->
                val unit = when (k) {
                    "RPM" -> " rpm"
                    "LOAD" -> " %"
                    "ECT", "IAT" -> " ℃"
                    "BOOST" -> " bar"
                    "O2S1", "O2S2" -> " V"
                    "AFR" -> " :1"
                    "IGN" -> " °"
                    "STFT", "LTFT" -> " %"
                    else -> ""
                }
                sb.append("$k: ${String.format("%.1f", v)}$unit\n")
            }
            tvData.text = sb.toString()

            map["O2S1"]?.let { v ->
                o2Entries.add(Entry(xIndex++, v))
                if (o2Entries.size > 120) o2Entries.removeAt(0)
                val set = LineDataSet(o2Entries, "前氧电压")
                set.setDrawValues(false)
                set.color = android.graphics.Color.parseColor("#FF6200EE")
                set.lineWidth = 1.5f
                chart.data = LineData(set)
                chart.invalidate()
            }
        }
    }

    override fun onConnectFail(msg: String) {
        runOnUiThread {
            tvData.text = "❌ 连接失败：$msg"
            logHelper.append("连接失败：$msg")
        }
    }

    override fun onDisconnect() {
        runOnUiThread {
            tvData.text = "⚠️ 设备已断开"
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
            .setTitle("氧传感器标定参考")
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
