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

    private lateinit var tvRpm: TextView
    private lateinit var tvBoost: TextView
    private lateinit var tvEct: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvLoad: TextView
    private lateinit var tvThrottle: TextView
    private lateinit var tvFaultResult: TextView
    private lateinit var tvElmStatus: TextView
    private lateinit var tvEcuStatus: TextView
    private lateinit var tvConnect: TextView

    private var tripMaxRpm = 0f
    private var tripMaxBoost = 0f
    private var tripMaxEct = 0f
    private var tripMaxPower = 0f
    private var tripDistance = 0f
    private var tripFuelUsed = 0f
    private var lastTime = System.currentTimeMillis()
    private var lastIgnAdvance = 0f
    private var knockRetardCount = 0

    private lateinit var toneGenerator: ToneGenerator
    private var nightMode = false
    private var logWriter: FileWriter? = null
    private val logTimeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.CHINA)
    private var isLogging = false

    private val ENGINE_DISPLACEMENT = 2.5f
    private var currentPower = 0f
    private var currentTorque = 0f

    private val REQUEST_BLUETOOTH_PERM = 1001
    private val REQUEST_ENABLE_BLUETOOTH = 1002
    private val REQUEST_STORAGE_PERM = 1003
    private val bluetoothAdapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }

    private var isScanning = false
    private val scannedDevices = mutableListOf<BluetoothDevice>()
    private lateinit var scanDialog: AlertDialog
    private lateinit var scanDeviceListAdapter: ArrayAdapter<String>
    private var currentConnectionDialog: AlertDialog? = null
    private var pendingConnectDevice: BluetoothDevice? = null

    private val obdNameKeywords = listOf("ELM", "OBD", "OBDII", "VLINKER")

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
                    runOnUiThread { Toast.makeText(this@MainActivity, "扫描完成", Toast.LENGTH_SHORT).show() }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    if (device != null && device.address == pendingConnectDevice?.address) {
                        when (state) {
                            BluetoothDevice.BOND_BONDED -> {
                                pendingConnectDevice = null
                                connectToDevice(device)
                            }
                            BluetoothDevice.BOND_NONE -> {
                                pendingConnectDevice = null
                                runOnUiThread {
                                    tvElmStatus.text = "ELM：配对失败"
                                    Toast.makeText(this@MainActivity, "配对失败，请检查密码", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
        setContentView(buildMainUI())
        showDashboard()
        if (checkBluetoothPermissions()) checkBluetoothEnabled() else requestBluetoothPermissions()
        checkStorageAndInitLog()
    }

    private fun checkBluetoothPermissions(): Boolean {
        val permissions = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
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
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            initCsvLog()
        } else {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQUEST_STORAGE_PERM)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_BLUETOOTH_PERM -> {
                if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) checkBluetoothEnabled()
                else {
                    Toast.makeText(this, "蓝牙权限未授予", Toast.LENGTH_SHORT).show()
                    tvElmStatus.text = "ELM：权限不足"
                }
            }
            REQUEST_STORAGE_PERM -> { if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) initCsvLog() }
        }
    }

    private fun checkBluetoothEnabled() {
        if (bluetoothAdapter == null) { tvElmStatus.text = "ELM：设备不支持"; return }
        if (bluetoothAdapter?.isEnabled == true) autoConnectElm()
        else startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE_BLUETOOTH)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_ENABLE_BLUETOOTH) {
            if (resultCode == RESULT_OK) autoConnectElm()
            else {
                tvElmStatus.text = "ELM：蓝牙未开启"
                Toast.makeText(this, "请先打开蓝牙", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun autoConnectElm() {
        try {
            val device = bluetoothAdapter?.bondedDevices?.firstOrNull { isObdDevice(it) }
            if (device != null) connectToDevice(device) else tvElmStatus.text = "ELM：未找到设备"
        } catch (e: SecurityException) { tvElmStatus.text = "ELM：权限不足" }
    }

    private fun showConnectionTypeDialog() {
        val types = arrayOf("Wi-Fi", "Bluetooth", "Bluetooth LE (4.0+)")
        var selectedType = 1
        val dialogView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp(), 16.dp(), 20.dp(), 16.dp()) }
        val title = TextView(this).apply { text = "选择接通类型："; setTextColor(Color.BLACK); textSize = 18f }
        val typeList = ListView(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_single_choice, types)
            choiceMode = ListView.CHOICE_MODE_SINGLE
            setItemChecked(1, true)
            onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ -> selectedType = position }
        }
        val selectDeviceBtn = TextView(this).apply {
            text = "点击以选择设备..."
            setTextColor(Color.parseColor("#1976D2"))
            textSize = 15f
            gravity = Gravity.CENTER
            setOnClickListener {
                if (selectedType != 1) {
                    Toast.makeText(this@MainActivity, "当前仅支持经典蓝牙适配器", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                currentConnectionDialog?.dismiss()
                currentConnectionDialog = null
                try { showDeviceListDialog { device -> connectToDevice(device) } }
                catch (e: Exception) { Toast.makeText(this@MainActivity, "打开设备列表失败", Toast.LENGTH_SHORT).show() }
            }
        }
        dialogView.addView(title)
        dialogView.addView(typeList)
        dialogView.addView(selectDeviceBtn)
        currentConnectionDialog = AlertDialog.Builder(this).setTitle("连通").setView(dialogView)
            .setPositiveButton("确定") { _, _ -> }
            .setNegativeButton("取消") { _, _ -> }
            .show()
    }

    private fun showDeviceListDialog(onDeviceSelected: (BluetoothDevice) -> Unit = {}) {
        try {
            scannedDevices.clear()
            scannedDevices.addAll(bluetoothAdapter?.bondedDevices ?: listOf())
            val initialList = sortDevicesByObdPriority(scannedDevices)
            scanDeviceListAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, initialList.map { formatDeviceName(it) })
            val listView = ListView(this).apply {
                adapter = scanDeviceListAdapter
                onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
                    val currentList = sortDevicesByObdPriority(scannedDevices)
                    if (position !in currentList.indices) {
                        Toast.makeText(this@MainActivity, "设备无效，请重新扫描", Toast.LENGTH_SHORT).show()
                        return@OnItemClickListener
                    }
                    val device = currentList[position]
                    stopBluetoothScan()
                    scanDialog.dismiss()
                    isReconnecting = false
                    tvElmStatus.text = "ELM：处理中..."
                    if (device.bondState == BluetoothDevice.BOND_BONDED) {
                        Thread {
                            Thread.sleep(300)
                            runOnUiThread {
                                onDeviceSelected(device)
                                connectToDevice(device)
                            }
                        }.start()
                    } else {
                        pendingConnectDevice = device
                        try {
                            registerReceiver(bluetoothReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
                            device.createBond()
                            tvElmStatus.text = "ELM：等待配对..."
                            Toast.makeText(this@MainActivity, "请输入配对密码（默认1234或0000）", Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            pendingConnectDevice = null
                            tvElmStatus.text = "ELM：配对失败"
                            Toast.makeText(this@MainActivity, "发起配对失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            val dialogView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp()) }
            dialogView.addView(listView)
            scanDialog = AlertDialog.Builder(this).setTitle("选择蓝牙设备").setView(dialogView)
                .setPositiveButton("重新扫描") { _, _ -> startBluetoothScan() }
                .setNegativeButton("取消") { _, _ -> stopBluetoothScan(); scanDialog.dismiss(); showConnectionTypeDialog() }
                .show()
            startBluetoothScan()
        } catch (e: SecurityException) { Toast.makeText(this, "蓝牙权限不足", Toast.LENGTH_SHORT).show() }
    }

    private fun startBluetoothScan() {
        if (bluetoothAdapter?.isEnabled != true) { Toast.makeText(this, "请先打开蓝牙", Toast.LENGTH_SHORT).show(); return }
        if (isScanning) return
        try {
            bluetoothAdapter?.cancelDiscovery()
            scannedDevices.clear()
            scannedDevices.addAll(bluetoothAdapter?.bondedDevices ?: listOf())
            refreshSortedDeviceList()
            registerReceiver(bluetoothReceiver, IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            })
            isScanning = true
            bluetoothAdapter?.startDiscovery()
            Toast.makeText(this, "正在扫描蓝牙设备...", Toast.LENGTH_SHORT).show()
            Thread { Thread.sleep(12000); if (isScanning) stopBluetoothScan() }.start()
        } catch (e: SecurityException) {
            isScanning = false
            Toast.makeText(this, "位置权限不足，无法扫描新设备\n已显示已配对设备", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            isScanning = false
            Toast.makeText(this, "扫描启动失败", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopBluetoothScan() {
        try {
            if (isScanning && bluetoothAdapter != null) {
                bluetoothAdapter?.cancelDiscovery()
                isScanning = false
            }
            unregisterReceiver(bluetoothReceiver)
        } catch (e: Exception) { }
    }

    private fun refreshSortedDeviceList() {
        runOnUiThread {
            val sorted = sortDevicesByObdPriority(scannedDevices)
            scanDeviceListAdapter.clear()
            scanDeviceListAdapter.addAll(sorted.map { formatDeviceName(it) })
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
        } catch (e: SecurityException) { false }
    }

    private fun formatDeviceName(device: BluetoothDevice): String {
        return try {
            val name = device.name ?: "未知设备"
            val bonded = if (device.bondState == BluetoothDevice.BOND_BONDED) "[已配对]" else ""
            "$name\n${device.address} $bonded"
        } catch (e: SecurityException) { "未知设备\n${device.address}" }
    }

    private fun connectToDevice(device: BluetoothDevice) {
        disconnect()
        lastConnectedDevice = device
        tvElmStatus.text = "ELM：连接中..."
        Thread {
            var socket: BluetoothSocket? = null
            var errorMsg = "连接失败"
            try {
                try { socket = device.createRfcommSocketToServiceRecord(SPP_UUID) } catch (e: Exception) { errorMsg = "创建通道失败" }
                if (socket == null) {
                    try {
                        val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        socket = method.invoke(device, 1) as BluetoothSocket
                    } catch (e: Exception) { errorMsg = "无法创建连接通道" }
                }
                if (socket == null) throw IOException(errorMsg)

                val connectJob = Thread {
                    try { socket.connect() } catch (e: Exception) { errorMsg = e.message ?: "连接被拒绝" }
                }
                connectJob.start()
                connectJob.join(5000)

                if (!socket.isConnected) {
                    try { socket.close() } catch (e: Exception) { }
                    throw IOException("连接超时，请检查设备是否通电")
                }

                bluetoothSocket = socket
                inputStream = socket.inputStream
                outputStream = socket.outputStream

                sendCommand("ATZ"); Thread.sleep(600)
                sendCommand("ATE0"); Thread.sleep(250)
                sendCommand("ATL0"); Thread.sleep(200)
                sendCommand("ATS0"); Thread.sleep(200)
                sendCommand("ATSP0"); Thread.sleep(250)

                isPolling = true
                isReconnecting = false
                runOnUiThread {
                    tvElmStatus.text = "ELM：已连接"
                    tvEcuStatus.text = "ECU：已连接"
                    Toast.makeText(this@MainActivity, "连接成功", Toast.LENGTH_SHORT).show()
                }
                startPolling()

            } catch (e: Exception) {
                try { socket?.close() } catch (ex: Exception) { }
                bluetoothSocket = null
                val finalMsg = if (e.message.isNullOrBlank()) errorMsg else e.message!!
                runOnUiThread {
                    tvElmStatus.text = "ELM：连接失败"
                    tvEcuStatus.text = "ECU：未连接"
                    Toast.makeText(this@MainActivity, finalMsg, Toast.LENGTH_LONG).show()
                }
                startReconnectLoop()
            }
        }.start()
    }

    private fun startReconnectLoop() {
        if (isReconnecting || lastConnectedDevice == null) return
        isReconnecting = true
        Thread {
            var retryCount = 0
            while (isReconnecting && lastConnectedDevice != null) {
                try {
                    if (bluetoothAdapter?.isEnabled != true) { Thread.sleep(3000); continue }
                    runOnUiThread { tvElmStatus.text = "ELM：重连中(${retryCount + 1})..." }
                    val socket = lastConnectedDevice!!.createRfcommSocketToServiceRecord(SPP_UUID)
                    socket.connect()
                    bluetoothSocket = socket
                    inputStream = socket.inputStream
                    outputStream = socket.outputStream
                    sendCommand("ATZ"); Thread.sleep(500)
                    sendCommand("ATE0"); Thread.sleep(200)
                    sendCommand("ATSP0"); Thread.sleep(200)
                    isPolling = true
                    isReconnecting = false
                    runOnUiThread { tvElmStatus.text = "ELM：已连接"; tvEcuStatus.text = "ECU：已连接" }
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
        try { bluetoothSocket?.close() } catch (e: Exception) { }
        bluetoothSocket = null
        inputStream = null
        outputStream = null
    }

    private fun initCsvLog() {
        try {
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            if (dir != null && !dir.exists()) dir.mkdirs()
            val fileName = "OBD_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())}.csv"
            logWriter = FileWriter(File(dir, fileName), true)
            logWriter?.write("时间,转速,涡轮压力,水温,进气温度,空燃比,负荷,节气门,短修,长修,歧管压力,车速,进气流量,点火提前角,马力,扭矩\n")
            logWriter?.flush()
            isLogging = true
        } catch (e: Exception) { isLogging = false }
    }

    private fun buildMainUI(): LinearLayout {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val middleLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        contentContainer = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#121212")) }
        middleLayout.addView(buildSideMenu())
        middleLayout.addView(contentContainer)
        root.addView(buildTitleBar())
        root.addView(middleLayout)
        root.addView(buildBottomBar())
        return root
    }

    private fun buildTitleBar(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1976D2"))
            setPadding(12.dp(), 0, 12.dp(), 0)
            addView(TextView(this@MainActivity).apply { text = "Subaru OBD 力狮2.5GT"; setTextColor(Color.WHITE); textSize = 16f })
        }
    }

    private fun buildSideMenu(): ScrollView {
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#1e1e1e")) }
        val menuLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val menuItems = listOf(
            "仪表板" to { showDashboard() },
            "实时数据" to { showRealtime() },
            "故障诊断" to { showFault() },
            "全车体检" to { startFullScan() },
            "行程统计" to { showTripStats() },
            "夜间模式" to { toggleNightMode() }
        )
        menuItems.forEach { (text, action) ->
            val btn = TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#7B1FA2"))
                setOnClickListener { action() }
            }
            menuLayout.addView(btn)
        }
        scroll.addView(menuLayout)
        return scroll
    }

    private fun buildBottomBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1e1e1e"))
        }
        tvElmStatus = TextView(this).apply { text = "ELM：未连接"; setTextColor(Color.WHITE); textSize = 12f }
        tvEcuStatus = TextView(this).apply { text = "ECU：未连接"; setTextColor(Color.WHITE); textSize = 12f }
        tvConnect = TextView(this).apply {
            text = "连接"; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#7B1FA2"))
            setOnClickListener {
                if (checkBluetoothPermissions() && bluetoothAdapter?.isEnabled == true) showConnectionTypeDialog()
                else checkBluetoothEnabled()
            }
        }
        bar.addView(tvElmStatus)
        bar.addView(tvEcuStatus)
        bar.addView(tvConnect)
        return bar
    }

    private fun showDashboard() {
        contentContainer.removeAllViews()
        contentContainer.addView(buildDashboardPage())
    }

    private fun showRealtime() {
        contentContainer.removeAllViews()
        contentContainer.addView(buildRealtimePage())
    }

    private fun showFault() {
        contentContainer.removeAllViews()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp(), 20.dp(), 20.dp(), 20.dp()) }
        tvFaultResult = TextView(this).apply { text = "等待检测..."; setTextColor(Color.WHITE); textSize = 15f }
        val clearBtn = TextView(this).apply {
            text = "清除故障码"; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#D32F2F")); textSize = 16f
            setOnClickListener { clearFaultCodes() }
        }
        page.addView(tvFaultResult)
        page.addView(clearBtn)
        contentContainer.addView(page)
    }

    private fun startFullScan() {
        showFault()
        tvFaultResult.text = "全车体检中..."
        Thread {
            try {
                sendCommand("03")
                val dtcResp = readResponse()
                runOnUiThread {
                    tvFaultResult.text = if (dtcResp.contains("NO DATA") || dtcResp.isBlank()) "✅ 系统正常，无故障码"
                    else "检测到故障码：\n$dtcResp"
                }
            } catch (e: Exception) { runOnUiThread { tvFaultResult.text = "体检失败" } }
        }.start()
    }

    private fun showTripStats() {
        contentContainer.removeAllViews()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(20.dp(), 20.dp(), 20.dp(), 20.dp()) }
        val items = listOf(
            "最高转速" to "${tripMaxRpm.toInt()} rpm",
            "最高涡轮压力" to "${String.format("%.2f", tripMaxBoost)} bar",
            "最高水温" to "${tripMaxEct.toInt()} ℃",
            "峰值马力" to "${tripMaxPower.toInt()} PS",
            "爆震退角次数" to "$knockRetardCount 次"
        )
        items.forEach { (label, value) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8.dp(), 12.dp(), 8.dp(), 12.dp()); setBackgroundColor(Color.parseColor("#1e1e1e")) }
            val labelTv = TextView(this).apply { text = label; setTextColor(Color.WHITE); textSize = 16f }
            val valueTv = TextView(this).apply { text = value; setTextColor(Color.parseColor("#FF9800")); textSize = 16f; gravity = Gravity.END }
            row.addView(labelTv)
            row.addView(valueTv)
            container.addView(row)
        }
        contentContainer.addView(container)
    }

    private fun toggleNightMode() {
        nightMode = !nightMode
        val bgColor = if (nightMode) Color.BLACK else Color.parseColor("#121212")
        contentContainer.setBackgroundColor(bgColor)
        Toast.makeText(this, if (nightMode) "夜间模式已开启" else "夜间模式已关闭", Toast.LENGTH_SHORT).show()
    }

    private fun buildDashboardPage(): View {
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4.dp(), 4.dp(), 4.dp(), 4.dp()) }
        val row1 = buildRow()
        tvRpm = buildItem("0\nrpm", "#ffffff", 22)
        tvBoost = buildItem("0.0\nbar", "#FF9800", 22)
        tvEct = buildItem("0\n℃水温", "#4CAF50", 22)
        row1.addView(tvRpm, buildItemParam())
        row1.addView(tvBoost, buildItemParam())
        row1.addView(tvEct, buildItemParam())
        val row2 = buildRow()
        tvSpeed = buildItem("0\nkm/h", "#ffffff", 18)
        tvLoad = buildItem("0\n%负荷", "#ffffff", 18)
        tvThrottle = buildItem("0\n%节气门", "#ffffff", 18)
        row2.addView(tvSpeed, buildItemParam())
        row2.addView(tvLoad, buildItemParam())
        row2.addView(tvThrottle, buildItemParam())
        main.addView(row1, buildRowParam())
        main.addView(row2, buildRowParam())
        return main
    }

    private fun buildRealtimePage(): View {
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp()) }
        val items = listOf(
            "发动机转速" to "rpm" to "010C",
            "涡轮压力" to "bar" to "BOOST",
            "冷却液温度" to "℃" to "0105",
            "进气温度" to "℃" to "010F",
            "发动机负荷" to "%" to "0104",
            "节气门开度" to "%" to "0111",
            "车速" to "km/h" to "010D",
            "空气流量" to "g/s" to "0110",
            "点火提前角" to "°" to "010E"
        )
        items.forEach { pair ->
            val (label, unit) = pair.first
            val key = pair.second
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8.dp(), 12.dp(), 8.dp(), 12.dp()); setBackgroundColor(Color.parseColor("#1e1e1e")) }
            val labelTv = TextView(this).apply { text = label; setTextColor(Color.WHITE); textSize = 16f }
            val valueTv = TextView(this).apply { text = "-- $unit"; setTextColor(Color.parseColor("#FF9800")); textSize = 16f; gravity = Gravity.END; tag = "rt_$key" }
            row.addView(labelTv)
            row.addView(valueTv)
            container.addView(row)
        }
        scroll.addView(container)
        return scroll
    }

    inner class MultiWaveView(context: android.content.Context) : View(context) {
        private val channels = mutableListOf<WaveChannel>()
        private val maxPoints = 200
        inner class WaveChannel(val name: String, val color: Int) {
            val values = LinkedBlockingQueue<Float>(maxPoints)
            val paint = Paint().apply { this.color = color; strokeWidth = 2f; style = Paint.Style.STROKE; isAntiAlias = true }
            fun addValue(value: Float) { if (values.size >= maxPoints) values.poll(); values.offer(value) }
        }
        fun addChannel(name: String, color: Int) { channels.add(WaveChannel(name, color)) }
        fun addValue(index: Int, value: Float) { if (index in channels.indices) { channels[index].addValue(value); postInvalidate() } }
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
                    lastX = x; lastY = y; index++
                }
            }
        }
    }

    private fun buildRow(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; weightSum = 3f }
    private fun buildRowParam(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 3.dp() }
    private fun buildItemParam(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = 3.dp() }
    private fun buildItem(text: String, color: String, sizeSp: Int): TextView = TextView(this).apply { this.text = text; setTextColor(Color.parseColor(color)); textSize = sizeSp.toFloat(); gravity = Gravity.CENTER; setBackgroundColor(Color.parseColor("#1e1e1e")) }
    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private fun startPolling() {
        val cmds = listOf("010C", "010B", "0105", "010F", "0104", "0111", "010D", "0110", "0142", "010E")
        Thread {
            while (isPolling && bluetoothSocket?.isConnected == true) {
                try {
                    for (cmd in cmds) {
                        if (!isPolling) break
                        sendCommand(cmd)
                        dataMap[cmd] = parseResponse(cmd, readResponse())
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
        try { outputStream?.write((cmd + "\r").toByteArray()); outputStream?.flush() } catch (e: Exception) { }
    }

    private fun readResponse(): String {
        return try {
            val buffer = ByteArray(1024)
            Thread.sleep(50)
            val len = inputStream?.read(buffer) ?: 0
            String(buffer, 0, len).trim()
        } catch (e: Exception) { throw e }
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
                "010D" -> a.toFloat()
                "010B" -> a.toFloat()
                "0110" -> (a * 256 + b) / 100f
                "0142" -> (a * 256 + b) / 1000f
                "010E" -> (a - 64).toFloat()
                else -> 0f
            }
        } catch (e: Exception) { 0f }
    }

    private fun updateAllUI(dt: Float) {
        try {
            val rpm = dataMap["010C"] ?: 0f
            val map = dataMap["010B"] ?: 0f
            val atm = 101.3f
            val boost = (map - atm) / 100f
            val ect = dataMap["0105"] ?: 0f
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
            if (currentPower > tripMaxPower) tripMaxPower = currentPower

            if (lastIgnAdvance > 0 && (dataMap["010E"] ?: 0f) < lastIgnAdvance - 3f) {
                knockRetardCount++
                if (knockRetardCount == 1) toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
            }
            lastIgnAdvance = dataMap["010E"] ?: 0f

            tvRpm.text = "${rpm.toInt()}\nrpm"
            tvBoost.text = "${String.format("%.1f", boost)}\nbar"
            tvEct.text = "${ect.toInt()}\n℃水温"
            tvSpeed.text = "${speed.toInt()}\nkm/h"
            tvLoad.text = "${(dataMap["0104"] ?: 0f).toInt()}\n%负荷"
            tvThrottle.text = "${throttle.toInt()}\n%节气门"

            updateRealtimePage(boost)
        } catch (e: Exception) { }
    }

    private fun updateRealtimePage(boost: Float) {
        try {
            val map2 = mapOf(
                "rt_010C" to "${(dataMap["010C"] ?: 0f).toInt()} rpm",
                "rt_BOOST" to "${String.format("%.2f", boost)} bar",
                "rt_0105" to "${(dataMap["0105"] ?: 0f).toInt()} ℃",
                "rt_010F" to "${(dataMap["010F"] ?: 0f).toInt()} ℃",
                "rt_0104" to "${String.format("%.1f", dataMap["0104"] ?: 0f)} %",
                "rt_0111" to "${String.format("%.1f", dataMap["0111"] ?: 0f)} %",
                "rt_010D" to "${(dataMap["010D"] ?: 0f).toInt()} km/h",
                "rt_0110" to "${String.format("%.2f", dataMap["0110"] ?: 0f)} g/s",
                "rt_010E" to "${String.format("%.1f", dataMap["010E"] ?: 0f)} °",
                "rt_0142" to "${String.format("%.2f", dataMap["0142"] ?: 0f)} V"
            )
            map2.forEach { (tag, value) -> contentContainer.findViewWithTag<TextView>(tag)?.text = value }
        } catch (e: Exception) { }
    }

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
        val powerKw = fuelEnergy * 0.25f
        return powerKw * 1.36f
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
                        runOnUiThread { Toast.makeText(this, "故障码已清除", Toast.LENGTH_SHORT).show() }
                    } catch (e: Exception) { runOnUiThread { Toast.makeText(this, "清除失败", Toast.LENGTH_SHORT).show() } }
                }.start()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun writeCsvLog() {
        if (!isLogging || logWriter == null) return
        try {
            val time = logTimeFormat.format(Date())
            val boost = (dataMap["010B"] ?: 0f) - 101.3f
            val line = listOf(
                time,
                (dataMap["010C"] ?: 0f).toInt().toString(),
                String.format("%.2f", boost),
                (dataMap["0105"] ?: 0f).toInt().toString(),
                (dataMap["010F"] ?: 0f).toInt().toString(),
                String.format("%.2f", dataMap["0134"] ?: 14.7f),
                String.format("%.1f", dataMap["0104"] ?: 0f),
                String.format("%.1f", dataMap["0111"] ?: 0f),
                String.format("%.1f", dataMap["0106"] ?: 0f),
                String.format("%.1f", dataMap["0107"] ?: 0f),
                (dataMap["010B"] ?: 0f).toInt().toString(),
                (dataMap["010D"] ?: 0f).toInt().toString(),
                String.format("%.2f", dataMap["0110"] ?: 0f),
                String.format("%.1f", dataMap["010E"] ?: 0f),
                currentPower.toInt().toString(),
                currentTorque.toInt().toString()
            ).joinToString(",")
            logWriter?.write(line + "\n")
            logWriter?.flush()
        } catch (e: Exception) { }
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnect()
        lastConnectedDevice = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { stopBluetoothScan() } catch (e: Exception) { }
        try { logWriter?.close() } catch (e: Exception) { }
        try { toneGenerator.release() } catch (e: Exception) { }
    }
}
