package com.autoscan.legacyobd

import android.Manifest
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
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
import kotlin.math.pow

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
    private var splitScreenMode = false

    // 核心控件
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

    private lateinit var tvFaultResult: TextView
    private lateinit var tvElmStatus: TextView
    private lateinit var tvEcuStatus: TextView
    private lateinit var tvBattery: TextView
    private lateinit var tvConnect: TextView

    private lateinit var boostWaveView: MultiWaveView

    // ========== 专业功能变量 ==========
    // 1. VIN车辆识别
    private var vinCode = ""
    private var vehicleModel = "斯巴鲁力狮 2.5GT EJ255"

    // 2. 故障码分级库（严重/一般/提示 + 原因+维修建议）
    data class DtcInfo(
        val desc: String,
        val level: Int, // 1=严重 2=一般 3=提示
        val causes: List<String>,
        val advice: String
    )
    private val dtcDatabase = mapOf(
        "P0300" to DtcInfo("随机失火", 1,
            listOf("火花塞老化", "点火线圈故障", "喷油器堵塞", "空燃比异常"),
            "建议先检查火花塞间隙，再排查点火线圈和喷油器"),
        "P0301" to DtcInfo("1缸失火", 1,
            listOf("1缸火花塞损坏", "1缸点火线圈故障", "1缸喷油器堵塞"),
            "建议对调1/2缸点火线圈验证故障是否转移"),
        "P0302" to DtcInfo("2缸失火", 1,
            listOf("2缸火花塞损坏", "2缸点火线圈故障", "2缸喷油器堵塞"),
            "建议对调1/2缸点火线圈验证故障是否转移"),
        "P0303" to DtcInfo("3缸失火", 1,
            listOf("3缸火花塞损坏", "3缸点火线圈故障", "3缸喷油器堵塞"),
            "建议对调3/4缸点火线圈验证故障是否转移"),
        "P0304" to DtcInfo("4缸失火", 1,
            listOf("4缸火花塞损坏", "4缸点火线圈故障", "4缸喷油器堵塞"),
            "建议对调3/4缸点火线圈验证故障是否转移"),
        "P0171" to DtcInfo("系统过稀（空燃比偏高）", 2,
            listOf("进气系统漏气", "燃油压力不足", "前氧传感器老化", "空气流量传感器脏污"),
            "建议先检查进气管路有无漏气，再清洗空气流量计"),
        "P0172" to DtcInfo("系统过浓（空燃比偏低）", 2,
            listOf("喷油器泄漏", "燃油压力过高", "前氧传感器故障", "空气流量传感器故障"),
            "建议检查燃油压力，清洗喷油器"),
        "P0420" to DtcInfo("三元催化器效率过低", 2,
            listOf("三元催化器老化失效", "后氧传感器故障", "排气系统漏气"),
            "建议先检查后氧传感器波形，再判定三元是否需要更换"),
        "P0130" to DtcInfo("前氧传感器电路故障", 2,
            listOf("前氧传感器线路断路", "前氧传感器加热器损坏", "传感器插头氧化"),
            "建议检查传感器插头和线路，测量加热器电阻"),
        "P0140" to DtcInfo("后氧传感器电路故障", 2,
            listOf("后氧传感器线路断路", "后氧传感器加热器损坏"),
            "建议检查后氧传感器接线和加热器电阻"),
        "P0115" to DtcInfo("冷却液温度传感器电路故障", 2,
            listOf("水温传感器损坏", "线路断路", "插头接触不良"),
            "建议检查水温传感器电阻和插头"),
        "P0110" to DtcInfo("进气温度传感器电路故障", 3,
            listOf("进气温度传感器损坏", "线路接触不良"),
            "建议检查空气流量计上的进气温度传感器"),
        "P0505" to DtcInfo("怠速控制系统故障", 2,
            listOf("怠速马达积碳", "节气门体积碳", "进气漏气"),
            "建议清洗节气门和怠速马达"),
        "P0400" to DtcInfo("EGR废气再循环系统故障", 3,
            listOf("EGR阀积碳卡滞", "EGR管路堵塞"),
            "建议清洗EGR阀和管路"),
        "P2263" to DtcInfo("涡轮增压器压力异常", 1,
            listOf("涡轮泄压阀故障", "进气管路漏气", "涡轮叶轮损坏", "压力传感器故障"),
            "建议先检查进气管路有无漏气，再检查泄压阀执行器"),
        "P0560" to DtcInfo("电瓶电压异常", 3,
            listOf("电瓶老化", "发电机故障", "线路接触不良"),
            "建议测量发电机发电电压和电瓶静态电压")
    )

    // 3. 行程与性能统计
    private var tripMaxRpm = 0f
    private var tripMaxBoost = 0f
    private var tripMaxEct = 0f
    private var tripMaxLoad = 0f
    private var tripMaxPower = 0f
    private val tripStartTime = System.currentTimeMillis()
    private var tripDistance = 0f
    private var tripFuelUsed = 0f
    private var lastSpeed = 0f
    private var lastTime = System.currentTimeMillis()

    // 4. 加速测试
    private var accelTesting = false
    private var accelStartTs = 0L
    private var accel0100 = 0f
    private var accel060 = 0f

    // 5. 爆震监测
    private var lastIgnAdvance = 0f
    private var knockRetardCount = 0

    // 6. 告警与提示音
    private lateinit var toneGenerator: ToneGenerator
    private var warnEct = false
    private var warnBoost = false
    private var warnKnock = false

    // 7. 夜间模式
    private var nightMode = false

    // 8. CSV日志
    private var logWriter: FileWriter? = null
    private val logTimeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA)
    private var isLogging = false

    // 9. 涡轮迟滞
    private var lastThrottle = 0f
    private var boostStartTs = 0L
    private var lagTestResult = 0f
    private var isLagTesting = false

    // 10. 电瓶健康评估
    private var staticVoltage = 0f
    private var crankingVoltage = 0f
    private var idleVoltage = 0f
    private var batteryRating = "--"

    // 11. 虚拟马力计算（EJ255 2.5L排量标定）
    private val ENGINE_DISPLACEMENT = 2.5f
    private val VE_BASE = 0.85f // 容积效率基准
    private var currentPower = 0f
    private var currentTorque = 0f

    // 12. 拓扑图故障标记
    private var faultParts = mutableSetOf<String>()

    private val REQUEST_BLUETOOTH_PERM = 1001
    private val REQUEST_ENABLE_BLUETOOTH = 1002
    private val REQUEST_STORAGE_PERM = 1003
    private val bluetoothAdapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }

    // ========== 蓝牙扫描相关变量 ==========
    private var isScanning = false
    private val scannedDevices = mutableListOf<BluetoothDevice>()
    private lateinit var scanDialog: AlertDialog
    private lateinit var scanDeviceListAdapter: ArrayAdapter<String>

    // OBD设备名称过滤关键词
    private val obdNameKeywords = listOf(
        "ELM", "OBD", "OBDII", "OBD-II",
        "VLINKER", "V-LINK", "OBDLINK",
        "ICAR", "KONNWEI", "VIEECAR", "MUCAR"
    )

    // 蓝牙扫描广播接收器
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (device != null && !scannedDevices.any { it.address == device.address }) {
                        scannedDevices.add(device)
                        refreshSortedDeviceList()
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    isScanning = false
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "扫描完成", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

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

        checkStorageAndInitLog()
    }

    // ========== 权限处理 ==========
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

    // ========== 蓝牙开关检测 ==========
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

    // ========== 自动连接ELM ==========
    private fun autoConnectElm() {
        try {
            val device = bluetoothAdapter?.bondedDevices?.firstOrNull { isObdDevice(it) }
            if (device != null) {
                connectToDevice(device)
            } else {
                tvElmStatus.text = "ELM：未找到设备"
            }
        } catch (e: SecurityException) {
            tvElmStatus.text = "ELM：权限不足"
        }
    }

    // ========== 连接类型选择弹窗（对齐Car Scanner设计） ==========
    private fun showConnectionTypeDialog() {
        val types = arrayOf("Wi-Fi", "Bluetooth", "Bluetooth LE (4.0+)")
        var selectedType = 1

        val dialogView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(), 16.dp(), 20.dp(), 16.dp())
        }

        val title = TextView(this).apply {
            text = "选择接通类型："
            setTextColor(Color.BLACK)
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12.dp() }
        }

        val typeList = ListView(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_list_item_single_choice,
                types
            )
            choiceMode = ListView.CHOICE_MODE_SINGLE
            setItemChecked(1, true)
            onItemClickListener = { _, _, position, _ ->
                selectedType = position
            }
        }

        val deviceSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16.dp() }
        }

        val deviceLabel = TextView(this).apply {
            text = "Bluetooth"
            setTextColor(Color.BLACK)
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8.dp() }
        }

        val deviceNameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val deviceNameTv = TextView(this).apply {
            text = "设备名称："
            setTextColor(Color.GRAY)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val deviceStatusTv = TextView(this).apply {
            text = "未选中的"
            setTextColor(Color.parseColor("#1976D2"))
            textSize = 14f
        }

        val selectDeviceBtn = TextView(this).apply {
            text = "点击以选择设备..."
            setTextColor(Color.parseColor("#1976D2"))
            textSize = 15f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8.dp(); bottomMargin = 12.dp() }
            setOnClickListener {
                if (selectedType == 1) {
                    showDeviceListDialog { device ->
                        try {
                            deviceNameTv.text = "设备名称：${device.name}"
                            deviceStatusTv.text = device.address
                        } catch (e: SecurityException) { }
                    }
                } else {
                    Toast.makeText(this, "当前仅支持经典蓝牙适配器", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val tipTv = TextView(this).apply {
            text = "请注意，Bluetooth和Bluetooth LE(4.0)是非常不同的技术！\n您需要选择适配器支持的Bluetooth版本。某些适配器支持Bluetooth和BluetoothLE(4.0)。在这种情况下，建议使用Bluetooth LE(4.0)。"
            setTextColor(Color.GRAY)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        deviceNameRow.addView(deviceNameTv)
        deviceNameRow.addView(deviceStatusTv)
        deviceSection.addView(deviceLabel)
        deviceSection.addView(deviceNameRow)
        deviceSection.addView(selectDeviceBtn)
        deviceSection.addView(tipTv)

        dialogView.addView(title)
        dialogView.addView(typeList)
        dialogView.addView(deviceSection)

        AlertDialog.Builder(this)
            .setTitle("连通")
            .setView(dialogView)
            .setPositiveButton("确定") { _, _ -> }
            .setNegativeButton("取消", null)
            .show()
    }

    // ========== 设备列表弹窗 ==========
    private fun showDeviceListDialog(onDeviceSelected: (BluetoothDevice) -> Unit = {}) {
        try {
            scannedDevices.clear()
            val bondedDevices = bluetoothAdapter?.bondedDevices ?: listOf()
            scannedDevices.addAll(bondedDevices)

            val sortedList = sortDevicesByObdPriority(scannedDevices)
            val deviceNames = sortedList.map { formatDeviceName(it) }.toMutableList()
            scanDeviceListAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, deviceNames)

            val listView = ListView(this).apply {
                adapter = scanDeviceListAdapter
                onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
                    stopBluetoothScan()
                    scanDialog.dismiss()
                    isReconnecting = false
                    val device = sortedList[position]
                    onDeviceSelected(device)
                    connectToDevice(device)
                }
            }

            val dialogView = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
                addView(listView, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    400.dp()
                ))
            }

            scanDialog = AlertDialog.Builder(this)
                .setTitle("选择蓝牙设备")
                .setView(dialogView)
                .setPositiveButton("重新扫描") { _, _ ->
                    startBluetoothScan()
                }
                .setNegativeButton("取消") { _, _ ->
                    stopBluetoothScan()
                }
                .show()

            startBluetoothScan()

        } catch (e: SecurityException) {
            Toast.makeText(this, "蓝牙权限不足", Toast.LENGTH_SHORT).show()
        }
    }

    // ========== 蓝牙扫描核心函数 ==========
    private fun startBluetoothScan() {
        if (bluetoothAdapter?.isEnabled != true) return
        if (isScanning) return

        try {
            bluetoothAdapter?.cancelDiscovery()
            scannedDevices.clear()

            bluetoothAdapter?.bondedDevices?.let { scannedDevices.addAll(it) }
            refreshSortedDeviceList()

            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            registerReceiver(bluetoothReceiver, filter)

            isScanning = true
            bluetoothAdapter?.startDiscovery()
            Toast.makeText(this, "正在扫描蓝牙设备...", Toast.LENGTH_SHORT).show()

            Thread {
                Thread.sleep(12000)
                if (isScanning) stopBluetoothScan()
            }.start()

        } catch (e: SecurityException) {
            Toast.makeText(this, "位置权限不足，无法扫描", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopBluetoothScan() {
        try {
            if (isScanning) {
                bluetoothAdapter?.cancelDiscovery()
                isScanning = false
            }
            unregisterReceiver(bluetoothReceiver)
        } catch (e: Exception) { }
    }

    private fun refreshSortedDeviceList() {
        runOnUiThread {
            val sorted = sortDevicesByObdPriority(scannedDevices)
            val names = sorted.map { formatDeviceName(it) }
            scanDeviceListAdapter.clear()
            scanDeviceListAdapter.addAll(names)
            scanDeviceListAdapter.notifyDataSetChanged()
        }
    }

    private fun sortDevicesByObdPriority(devices: List<BluetoothDevice>): List<BluetoothDevice> {
        return devices.sortedWith(compareBy(
            { !isObdDevice(it) },
            { it.bondState != BluetoothDevice.BOND_BONDED },
            { it.name ?: "" }
        ))
    }

    private fun isObdDevice(device: BluetoothDevice): Boolean {
        return try {
            val name = device.name?.uppercase() ?: return false
            obdNameKeywords.any { name.contains(it, true) }
        } catch (e: SecurityException) {
            false
        }
    }

    private fun formatDeviceName(device: BluetoothDevice): String {
        return try {
            val name = device.name ?: "未知设备"
            val bonded = if (device.bondState == BluetoothDevice.BOND_BONDED) "[已配对]" else ""
            "$name\n${device.address} $bonded"
        } catch (e: SecurityException) {
            "未知设备\n${device.address}"
        }
    }

    // ========== 连接指定设备 ==========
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

                readVIN()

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

    // ========== 自动重连 ==========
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

    // ========== CSV日志初始化 ==========
    private fun initCsvLog() {
        try {
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            if (dir != null && !dir.exists()) dir.mkdirs()
            val fileName = "OBD_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())}.csv"
            val file = File(dir, fileName)
            logWriter = FileWriter(file, true)
            logWriter?.write("时间,转速,涡轮压力,水温,进气温度,空燃比,负荷,节气门,短修,长修,歧管压力,车速,进气流量,点火提前角,马力,扭矩\n")
            logWriter?.flush()
            isLogging = true
        } catch (e: Exception) {
            isLogging = false
        }
    }

    // ========== VIN读取 ==========
    private fun readVIN() {
        try {
            sendCommand("0902")
            Thread.sleep(200)
            val resp = readResponse()
            if (resp.isNotBlank() && !resp.contains("NO DATA")) {
                val hexBytes = resp.trim().split(" ")
                    .filter { it.matches(Regex("[0-9A-Fa-f]{2}")) }
                    .drop(2)
                vinCode = hexBytes.map { it.toInt(16).toChar() }.joinToString("")
                    .filter { it.isLetterOrDigit() }
            }
        } catch (e: Exception) { }
    }

    // ========== UI主框架 ==========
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
                text = "Subaru OBD 力狮2.5GT 专业版"
                setTextColor(Color.WHITE)
                textSize = 16f
            })
        }
    }

    private fun buildSideMenu(): ScrollView {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                120.dp(),
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#1e1e1e"))
        }

        val menuLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val menuItems = listOf(
            "仪表板" to { showDashboard() },
            "分屏模式" to { toggleSplitScreen() },
            "实时数据" to { showRealtime() },
            "涡轮波形" to { showBoostWave() },
            "性能测试" to { showPerformanceTest() },
            "油耗统计" to { showFuelStats() },
            "故障诊断" to { showFault() },
            "全车体检" to { startFullScan() },
            "主动测试" to { startMode6Test() },
            "冻结帧" to { readFreezeFrame() },
            "排放检测" to { checkImReady() },
            "行程统计" to { showTripStats() },
            "系统拓扑" to { showTopology() },
            "诊断报告" to { exportDiagnosticReport() },
            "夜间模式" to { toggleNightMode() },
            "一键检测" to { startFullScan() }
        )

        menuItems.forEach { (text, action) ->
            val btn = TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#7B1FA2"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    38.dp()
                ).apply {
                    bottomMargin = 2.dp()
                }
                setOnClickListener { action() }
            }
            menuLayout.addView(btn)
        }

        scroll.addView(menuLayout)
        return scroll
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
                    showConnectionTypeDialog()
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

    // ========== 分屏模式 ==========
    private fun toggleSplitScreen() {
        splitScreenMode = !splitScreenMode
        if (splitScreenMode) {
            contentContainer.removeAllViews()
            val splitLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val leftPanel = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                addView(buildDashboardPage())
            }
            val rightPanel = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                boostWaveView = MultiWaveView(this@MainActivity)
                addView(boostWaveView)
            }
            splitLayout.addView(leftPanel)
            splitLayout.addView(rightPanel)
            contentContainer.addView(splitLayout)
            Toast.makeText(this, "分屏模式已开启", Toast.LENGTH_SHORT).show()
        } else {
            showDashboard()
            Toast.makeText(this, "分屏模式已关闭", Toast.LENGTH_SHORT).show()
        }
    }

    // ========== 页面切换 ==========
    private fun showDashboard() {
        splitScreenMode = false
        contentContainer.removeAllViews()
        contentContainer.addView(buildDashboardPage())
    }

    private fun showRealtime() {
        splitScreenMode = false
        contentContainer.removeAllViews()
        contentContainer.addView(buildRealtimePage())
    }

    private fun showBoostWave() {
        splitScreenMode = false
        contentContainer.removeAllViews()
        boostWaveView = MultiWaveView(this).apply {
            addChannel("增压", Color.parseColor("#FF9800"))
            addChannel("转速", Color.parseColor("#4CAF50"))
            addChannel("节气门", Color.parseColor("#2196F3"))
        }
        contentContainer.addView(boostWaveView)
    }

    private fun showFault() {
        splitScreenMode = false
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
            textSize = 15f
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

    // ========== 全车体检 ==========
    private fun startFullScan() {
        showFault()
        tvFaultResult.text = "全车体检中...\n\n正在扫描故障码、冻结帧、就绪状态、监测数据..."

        Thread {
            try {
                sendCommand("03")
                val dtcResp = readResponse()

                sendCommand("02")
                val freezeResp = readResponse()

                sendCommand("0101")
                val readyResp = readResponse()

                sendCommand("0142")
                val batResp = readResponse()

                runOnUiThread {
                    val sb = StringBuilder()
                    sb.append("══════ 全车体检报告 ══════\n\n")
                    sb.append("车型：$vehicleModel\n")
                    if (vinCode.isNotBlank()) sb.append("车架号：$vinCode\n")
                    sb.append("时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())}\n\n")

                    sb.append("【故障码检测】\n")
                    if (dtcResp.contains("NO DATA") || dtcResp.isBlank()) {
                        sb.append("✅ 系统正常，无故障码\n\n")
                        faultParts.clear()
                    } else {
                        val codes = dtcResp.split(" ").filter { it.matches(Regex("[PBCU][0-9A-F]{4}")) }
                        sb.append("⚠️ 检测到 ${codes.size} 个故障码：\n")
                        codes.forEach { code ->
                            val info = dtcDatabase[code]
                            val levelStr = when(info?.level) {
                                1 -> "🔴 严重"
                                2 -> "🟡 一般"
                                else -> "🔵 提示"
                            }
                            sb.append("$levelStr $code ${info?.desc ?: "未知故障"}\n")
                        }
                        sb.append("\n")
                    }

                    sb.append("【冻结帧数据】\n")
                    sb.append(if (freezeResp.contains("NO DATA")) "无冻结帧记录\n\n" else "有冻结帧数据\n\n")

                    sb.append("【排放就绪状态】\n")
                    sb.append(if (readyResp.isNotBlank()) "已读取就绪数据\n\n" else "读取失败\n\n")

                    val batVolt = parseResponse("0142", batResp)
                    idleVoltage = batVolt
                    sb.append("【电瓶状态】\n")
                    sb.append("当前电压：${String.format("%.2f", batVolt)} V\n")
                    sb.append("评级：${getBatteryRating(batVolt)}\n\n")

                    sb.append("═══════════════════════")
                    tvFaultResult.text = sb.toString()
                }
            } catch (e: Exception) {
                runOnUiThread { tvFaultResult.text = "体检失败" }
            }
        }.start()
    }

    // ========== Mode 06 主动监测 ==========
    private fun startMode6Test() {
        splitScreenMode = false
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp(), 16.dp(), 16.dp(), 16.dp())
        }
        val title = TextView(this).apply {
            text = "Mode 06 主动监测测试"
            setTextColor(Color.WHITE)
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12.dp() }
        }
        val content = TextView(this).apply {
            text = "测试中..."
            setTextColor(Color.WHITE)
            textSize = 14f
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
                val tests = listOf(
                    "0601" to "前氧传感器监测",
                    "0602" to "后氧传感器监测",
                    "0603" to "三元催化器监测",
                    "0604" to "EGR系统监测",
                    "0605" to "蒸发系统监测"
                )

                val sb = StringBuilder()
                tests.forEach { (pid, name) ->
                    sendCommand(pid)
                    val resp = readResponse()
                    sb.append("● $name\n")
                    if (resp.contains("NO DATA") || resp.isBlank()) {
                        sb.append("  状态：未就绪\n\n")
                    } else {
                        val values = resp.trim().split(" ").drop(2).mapNotNull { it.toIntOrNull(16) }
                        if (values.size >= 4) {
                            val testValue = values[2]
                            val minLimit = values[0]
                            val maxLimit = values[1]
                            val status = when {
                                testValue in minLimit..maxLimit -> "✅ 正常"
                                testValue < minLimit * 1.1 || testValue > maxLimit * 0.9 -> "🟡 临界"
                                else -> "❌ 异常"
                            }
                            sb.append("  测试值：$testValue\n")
                            sb.append("  标准范围：$minLimit ~ $maxLimit\n")
                            sb.append("  判定：$status\n\n")
                        } else {
                            sb.append("  数据格式异常\n\n")
                        }
                    }
                }

                runOnUiThread { content.text = sb.toString() }
            } catch (e: Exception) {
                runOnUiThread { content.text = "测试失败" }
            }
        }.start()
    }

    // ========== 冻结帧 ==========
    private fun readFreezeFrame() {
        splitScreenMode = false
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

    // ========== 排放就绪检测 ==========
    private fun checkImReady() {
        splitScreenMode = false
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

    // ========== 性能测试页面 ==========
    private fun showPerformanceTest() {
        splitScreenMode = false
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

        val items = listOf(
            "0-60km/h 加速" to "${String.format("%.2f", accel060)} 秒",
            "0-100km/h 加速" to "${String.format("%.2f", accel0100)} 秒",
            "涡轮迟滞时间" to "${String.format("%.2f", lagTestResult)} 秒",
            "当前轮上马力" to "${String.format("%.0f", currentPower)} PS",
            "当前扭矩" to "${String.format("%.0f", currentTorque)} N·m",
            "本次峰值马力" to "${String.format("%.0f", tripMaxPower)} PS"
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

        val tip = TextView(this).apply {
            text = "\n💡 提示：加速测试自动触发，车辆静止时地板油自动开始计时"
            setTextColor(Color.GRAY)
            textSize = 13f
        }
        container.addView(tip)
        contentContainer.addView(container)
    }

    // ========== 油耗统计 ==========
    private fun showFuelStats() {
        splitScreenMode = false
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

        val avgFuel = if (tripDistance > 0.1f) (tripFuelUsed / tripDistance) * 100 else 0f
        val items = listOf(
            "瞬时油耗" to "${String.format("%.1f", calcInstantFuel())} L/h",
            "百公里平均油耗" to "${String.format("%.1f", avgFuel)} L/100km",
            "本次耗油量" to "${String.format("%.2f", tripFuelUsed)} L",
            "本次行驶里程" to "${String.format("%.1f", tripDistance)} km",
            "预估剩余续航" to "计算中..."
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
                setTextColor(Color.parseColor("#4CAF50"))
                textSize = 16f
                gravity = Gravity.END
            }
            row.addView(labelTv)
            row.addView(valueTv)
            container.addView(row)
        }

        contentContainer.addView(container)
    }

    // ========== 系统拓扑图 ==========
    private fun showTopology() {
        splitScreenMode = false
        contentContainer.removeAllViews()
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp(), 16.dp(), 16.dp(), 16.dp())
        }

        val title = TextView(this).apply {
            text = "动力系统拓扑图"
            setTextColor(Color.WHITE)
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12.dp() }
        }
        container.addView(title)

        val systems = listOf(
            "进气系统" to listOf("空气流量计", "节气门", "进气歧管", "涡轮增压器", "中冷器"),
            "燃油系统" to listOf("燃油泵", "喷油器", "燃油压力调节器"),
            "点火系统" to listOf("点火线圈", "火花塞", "曲轴位置传感器"),
            "排放系统" to listOf("前氧传感器", "三元催化器", "后氧传感器", "EGR阀"),
            "控制系统" to listOf("ECU发动机电脑", "各类传感器")
        )

        systems.forEach { (sysName, parts) ->
            val sysTitle = TextView(this).apply {
                text = "▌$sysName"
                setTextColor(Color.parseColor("#1976D2"))
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 8.dp(); bottomMargin = 4.dp() }
            }
            container.addView(sysTitle)

            parts.forEach { part ->
                val partTv = TextView(this).apply {
                    text = "  └ $part"
                    setTextColor(if (faultParts.any { part.contains(it, true) }) Color.RED else Color.WHITE)
                    textSize = 14f
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 2.dp() }
                }
                container.addView(partTv)
            }
        }

        val tip = TextView(this).apply {
            text = "\n💡 红色标注为存在关联故障码的部件"
            setTextColor(Color.GRAY)
            textSize = 13f
        }
        container.addView(tip)
        scroll.addView(container)
        contentContainer.addView(scroll)
    }

    // ========== 导出诊断报告 ==========
    private fun exportDiagnosticReport() {
        Thread {
            try {
                val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
                if (dir == null) {
                    runOnUiThread { Toast.makeText(this, "存储不可用", Toast.LENGTH_SHORT).show() }
                    return@Thread
                }
                val fileName = "诊断报告_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())}.txt"
                val file = File(dir, fileName)

                val report = buildString {
                    append("═══════════════════════════════\n")
                    append("      车辆诊断报告\n")
                    append("═══════════════════════════════\n\n")
                    append("车型：$vehicleModel\n")
                    if (vinCode.isNotBlank()) append("车架号：$vinCode\n")
                    append("报告时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())}\n\n")

                    append("─────────────────────\n")
                    append("一、故障码检测\n")
                    append("─────────────────────\n")
                    append("详见故障诊断页面\n\n")

                    append("─────────────────────\n")
                    append("二、当前核心数据\n")
                    append("─────────────────────\n")
                    append("转速：${String.format("%.0f", dataMap["010C"] ?: 0f)} rpm\n")
                    append("水温：${String.format("%.0f", dataMap["0105"] ?: 0f)} ℃\n")
                    append("涡轮压力：${String.format("%.2f", (dataMap["010B"] ?: 0f) - (dataMap["0133"] ?: 101.3f) / 100f)} bar\n")
                    append("电瓶电压：${String.format("%.2f", dataMap["0142"] ?: 0f)} V\n\n")

                    append("─────────────────────\n")
                    append("三、电瓶健康评估\n")
                    append("─────────────────────\n")
                    append("怠速电压：${String.format("%.2f", idleVoltage)} V\n")
                    append("评级：$batteryRating\n\n")

                    append("─────────────────────\n")
                    append("四、行程统计\n")
                    append("─────────────────────\n")
                    val duration = (System.currentTimeMillis() - tripStartTime) / 1000 / 60
                    append("运行时间：$duration 分钟\n")
                    append("最高转速：${String.format("%.0f", tripMaxRpm)} rpm\n")
                    append("最高增压：${String.format("%.2f", tripMaxBoost)} bar\n\n")

                    append("═══════════════════════════════\n")
                    append("报告生成：Subaru OBD 专业版\n")
                    append("═══════════════════════════════\n")
                }

                FileWriter(file).use { it.write(report) }

                runOnUiThread {
                    Toast.makeText(this, "报告已保存：$fileName", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    // ========== 行程统计 ==========
    private fun showTripStats() {
        splitScreenMode = false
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
            "本次运行时间" to "$duration 分钟",
            "行驶里程" to "${String.format("%.1f", tripDistance)} km",
            "最高转速" to "${String.format("%.0f", tripMaxRpm)} rpm",
            "最高涡轮压力" to "${String.format("%.2f", tripMaxBoost)} bar",
            "最高水温" to "${String.format("%.0f", tripMaxEct)} ℃",
            "最大发动机负荷" to "${String.format("%.0f", tripMaxLoad)} %",
            "峰值马力" to "${String.format("%.0f", tripMaxPower)} PS",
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

    // ========== 夜间模式 ==========
    private fun toggleNightMode() {
        nightMode = !nightMode
        val bgColor = if (nightMode) Color.BLACK else Color.parseColor("#121212")
        contentContainer.setBackgroundColor(bgColor)
        Toast.makeText(this, if (nightMode) "夜间模式已开启" else "夜间模式已关闭", Toast.LENGTH_SHORT).show()
    }

    // ========== 实时数据页面 ==========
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
            "轮上马力" to "PS" to "POWER",
            "输出扭矩" to "N·m" to "TORQUE",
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

    // ========== 仪表板页面 ==========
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

    // ========== 多参数波形自定义View ==========
    inner class MultiWaveView(context: android.content.Context) : View(context) {
        private val channels = mutableListOf<WaveChannel>()
        private val maxPoints = 200

        inner class WaveChannel(val name: String, val color: Int) {
            val values = LinkedBlockingQueue<Float>(maxPoints)
            val paint = Paint().apply {
                this.color = color
                strokeWidth = 2f
                style = Paint.Style.STROKE
                isAntiAlias = true
            }

            fun addValue(value: Float) {
                if (values.size >= maxPoints) values.poll()
                values.offer(value)
            }
        }

        fun addChannel(name: String, color: Int) {
            channels.add(WaveChannel(name, color))
        }

        fun addValue(index: Int, value: Float) {
            if (index in channels.indices) {
                channels[index].addValue(value)
                postInvalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (channels.isEmpty()) return

            val w = width.toFloat()
            val h = height.toFloat()
            val stepX = w / (maxPoints - 1)
            val maxValue = 255f

            channels.forEach { channel ->
                if (channel.values.size < 2) return@forEach
                var lastX = 0f
                var lastY = h
                var index = 0

                channel.values.forEach { value ->
                    val x = index * stepX
                    val y = h - (value.coerceAtLeast(0f) / maxValue) * h
                    canvas.drawLine(lastX, lastY, x, y, channel.paint)
                    lastX = x
                    lastY = y
                    index++
                }
            }
        }
    }

    // ========== 辅助构建方法 ==========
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

    // ========== 数据轮询 ==========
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

                    val now = System.currentTimeMillis()
                    val dt = (now - lastTime) / 1000f
                    lastTime = now

                    runOnUiThread { updateAllUI(dt) }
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
                "010E" -> (a - 64).toFloat()
                else -> 0f
            }
        } catch (e: Exception) {
            0f
        }
    }

    // ========== 统一更新所有UI ==========
    private fun updateAllUI(dt: Float) {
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
            val speed = dataMap["010D"] ?: 0f
            val maf = dataMap["0110"] ?: 0f

            val speedMs = speed / 3.6f
            tripDistance += speedMs * dt / 1000f
            tripFuelUsed += calcInstantFuel() * dt / 3600f

            currentPower = calcPower(rpm, maf)
            currentTorque = if (rpm > 1000f) currentPower * 9550 / rpm else 0f

            if (rpm > tripMaxRpm) tripMaxRpm = rpm
            if (boost > tripMaxBoost) tripMaxBoost = boost
            if (ect > tripMaxEct) tripMaxEct = ect
            if (dataMap["0104"] ?: 0f > tripMaxLoad) tripMaxLoad = dataMap["0104"] ?: 0f
            if (currentPower > tripMaxPower) tripMaxPower = currentPower

            if (speed > 0 && lastSpeed == 0f && !accelTesting) {
                accelTesting = true
                accelStartTs = System.currentTimeMillis()
            }
            if (accelTesting) {
                if (speed >= 60 && accel060 == 0f) {
                    accel060 = (System.currentTimeMillis() - accelStartTs) / 1000f
                }
                if (speed >= 100 && accel0100 == 0f) {
                    accel0100 = (System.currentTimeMillis() - accelStartTs) / 1000f
                    accelTesting = false
                }
            }
            if (speed == 0f) {
                accelTesting = false
                accel060 = 0f
                accel0100 = 0f
            }
            lastSpeed = speed

            if (lastIgnAdvance > 0 && ignAdv < lastIgnAdvance - WARN_KNOCK_RETARD) {
                knockRetardCount++
                if (!warnKnock) {
                    warnKnock = true
                    toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
                }
            }
            lastIgnAdvance = ignAdv

            val ambientTemp = 25f
            val pressureRatio = map / atm
            val idealIat = ambientTemp * pressureRatio.pow(0.286f).toFloat()
            val intercoolerEff = ((idealIat - ambientTemp) - (iat - ambientTemp)) / (idealIat - ambientTemp) * 100f

            idleVoltage = battery
            batteryRating = getBatteryRating(battery)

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
            tvSpeed.text = "${String.format("%.0f", speed)}\nkm/h"
            tvMaf.text = "${String.format("%.1f", maf)}\ng/s进气"
            tvLtft.text = "${String.format("%.1f", dataMap["0107"] ?: 0f)}\n%长修"

            tvBattery.text = "电瓶：${String.format("%.1f", battery)} V"

            if (::boostWaveView.isInitialized) {
                boostWaveView.addValue(0, boost.coerceAtLeast(0f) * 200)
                boostWaveView.addValue(1, rpm / 30f)
                boostWaveView.addValue(2, throttle * 2.5f)
            }

            updateRealtimePage(boost, intercoolerEff)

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
                "rt_POWER" to "${String.format("%.0f", currentPower)} PS",
                "rt_TORQUE" to "${String.format("%.0f", currentTorque)} N·m",
                "rt_0142" to "${String.format("%.2f", dataMap["0142"] ?: 0f)} V"
            )

            map2.forEach { (tag, value) ->
                contentContainer.findViewWithTag<TextView>(tag)?.text = value
            }
        } catch (e: Exception) { }
    }

    // ========== 辅助计算 ==========
    private fun calcInstantFuel(): Float {
        val rpm = dataMap["010C"] ?: 0f
        val load = dataMap["0104"] ?: 0f
        return ENGINE_DISPLACEMENT * rpm * load / 1000f * 0.08f
    }

    private fun calcPower(rpm: Float, maf: Float): Float {
        if (rpm < 500f) return 0f
        val airMassKgS = maf / 1000f
        val fuelMassKgS = airMassKgS / 14.7f
        val fuelEnergy = fuelMassKgS * 44000f
        val efficiency = 0.25f
        val powerKw = fuelEnergy * efficiency
        return powerKw * 1.36f
    }

    private fun getBatteryRating(volt: Float): String {
        return when {
            volt >= 13.8f -> "优秀"
            volt >= 13.4f -> "良好"
            volt >= 12.6f -> "一般"
            volt >= 12.0f -> "偏弱，建议检查"
            else -> "异常，尽快检修"
        }
    }

    // ========== CSV日志写入 ==========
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
                String.format("%.1f", dataMap["010E"] ?: 0f),
                String.format("%.0f", currentPower),
                String.format("%.0f", currentTorque)
            ).joinToString(",")
            logWriter?.write(line + "\n")
            logWriter?.flush()
        } catch (e: Exception) { }
    }

    // ========== 故障诊断 ==========
    private fun startFullScanOld() {
        showFault()
        Thread {
            try {
                sendCommand("03")
                val resp = readResponse()
                runOnUiThread {
                    if (resp.contains("NO DATA") || resp.isBlank()) {
                        tvFaultResult.text = "系统正常，无故障码"
                        faultParts.clear()
                    } else {
                        val codes = resp.split(" ").filter { it.matches(Regex("[PBCU][0-9A-F]{4}")) }
                        val sb = StringBuilder()
                        sb.append("检测到 ${codes.size} 个故障码：\n\n")
                        codes.forEach { code ->
                            val info = dtcDatabase[code]
                            val levelStr = when(info?.level) {
                                1 -> "🔴 严重故障"
                                2 -> "🟡 一般故障"
                                else -> "🔵 提示性故障"
                            }
                            sb.append("$levelStr $code\n")
                            sb.append("${info?.desc ?: "未知故障"}\n")
                            if (info != null) {
                                sb.append("可能原因：\n")
                                info.causes.forEachIndexed { i, s -> sb.append("  ${i+1}. $s\n") }
                                sb.append("维修建议：${info.advice}\n")
                            }
                            sb.append("\n")

                            if (code.startsWith("P01")) faultParts.add("氧传感器")
                            if (code.startsWith("P03")) faultParts.add("点火")
                            if (code.startsWith("P04")) faultParts.add("三元")
                            if (code.startsWith("P22")) faultParts.add("涡轮")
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
                            faultParts.clear()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { Toast.makeText(this, "清除失败", Toast.LENGTH_SHORT).show() }
                    }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ========== 涡轮冷却提示 ==========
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
            stopBluetoothScan()
        } catch (e: Exception) { }
        try {
            logWriter?.close()
        } catch (e: Exception) { }
        try {
            toneGenerator.release()
        } catch (e: Exception) { }
    }
}
