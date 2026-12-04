import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.autoscan.legacyobd.R
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class MainActivity : AppCompatActivity() {

    // 蓝牙核心变量
    private var bluetoothSocket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var isPolling = false
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    // 实时数据缓存
    private val dataMap = mutableMapOf<String, Float>()

    // 仪表板视图
    private var dashboardView: android.view.View? = null

    // 前台服务绑定
    private var obdService: ObdForegroundService? = null
    private var isBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as ObdForegroundService.LocalBinder
            obdService = binder.getService()
            isBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // 启动并绑定前台服务
        val serviceIntent = Intent(this, ObdForegroundService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, BIND_AUTO_CREATE)

        // 默认加载仪表板页面
        loadDashboard()

        // 侧边菜单点击事件
        findViewById<TextView>(R.id.btn_dashboard).setOnClickListener { loadDashboard() }
        findViewById<TextView>(R.id.btn_realtime).setOnClickListener { loadRealtime() }
        findViewById<TextView>(R.id.btn_boost_wave).setOnClickListener { loadBoostWave() }
        findViewById<TextView>(R.id.btn_fault).setOnClickListener { loadFault() }
        findViewById<TextView>(R.id.btn_scan).setOnClickListener { startFullScan() }

        // 初始化蓝牙连接
        initBluetooth()
    }

    // ---------- 页面加载 ----------
    private fun loadDashboard() {
        val container = findViewById<android.view.ViewGroup>(R.id.content_container)
        container.removeAllViews()
        dashboardView = layoutInflater.inflate(R.layout.view_dashboard, container, false)
        container.addView(dashboardView)
    }

    private fun loadRealtime() {
        val container = findViewById<android.view.ViewGroup>(R.id.content_container)
        container.removeAllViews()
        val view = layoutInflater.inflate(R.layout.view_realtime, container, false)
        container.addView(view)
    }

    private fun loadBoostWave() {
        val container = findViewById<android.view.ViewGroup>(R.id.content_container)
        container.removeAllViews()
        val view = layoutInflater.inflate(R.layout.view_boost_wave, container, false)
        container.addView(view)
    }

    private fun loadFault() {
        val container = findViewById<android.view.ViewGroup>(R.id.content_container)
        container.removeAllViews()
        val view = layoutInflater.inflate(R.layout.view_fault, container, false)
        container.addView(view)
    }

    // ---------- 一键故障检测 ----------
    private fun startFullScan() {
        Thread {
            try {
                sendCommand("03")
                val resp = readResponse()
                runOnUiThread {
                    val resultView = findViewById<TextView>(R.id.tv_fault_result)
                    resultView?.text = if (resp.contains("NO DATA") || resp.isBlank()) {
                        "系统正常，无故障码"
                    } else {
                        "故障码：$resp"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    val resultView = findViewById<TextView>(R.id.tv_fault_result)
                    resultView?.text = "检测失败：${e.message}"
                }
            }
        }.start()
    }

    // ---------- 蓝牙与ELM初始化 ----------
    private fun initBluetooth() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) return

        // 自动匹配已配对的ELM设备
        val device: BluetoothDevice? = adapter.bondedDevices.firstOrNull {
            it.name.contains("ELM", true) || it.name.contains("OBD", true)
        }
        if (device == null) return

        Thread {
            try {
                bluetoothSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                bluetoothSocket?.connect()
                inputStream = bluetoothSocket?.inputStream
                outputStream = bluetoothSocket?.outputStream

                // ELM初始化序列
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
                startPolling()

            } catch (e: IOException) {
                e.printStackTrace()
            }
        }.start()
    }

    // ---------- 数据轮询核心 ----------
    private fun startPolling() {
        // 12项参数OBD指令，按优先级排序
        val cmds = listOf(
            "010C", // 转速
            "010B", // 进气歧管压力
            "0105", // 水温
            "010F", // 进气温度
            "0104", // 发动机负荷
            "0111", // 节气门开度
            "0106", // 短期燃油修正
            "0107", // 长期燃油修正
            "010D", // 车速
            "0110", // 进气流量MAF
            "0133", // 大气压力（计算涡轮压力用）
            "0134"  // 空燃比
        )

        Thread {
            while (isPolling && bluetoothSocket?.isConnected == true) {
                try {
                    for (cmd in cmds) {
                        if (!isPolling) break
                        sendCommand(cmd)
                        val resp = readResponse()
                        val value = parseResponse(cmd, resp)
                        dataMap[cmd] = value
                    }

                    // 主线程更新UI
                    runOnUiThread { updateDashboard() }
                    Thread.sleep(200) // 刷新间隔

                } catch (e: Exception) {
                    // 轮询异常不崩溃，1秒后重试
                    Thread.sleep(1000)
                }
            }
        }.start()
    }

    // ---------- 指令收发 ----------
    private fun sendCommand(cmd: String) {
        try {
            outputStream?.write((cmd + "\r").toByteArray())
            outputStream?.flush()
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    private fun readResponse(): String {
        return try {
            val buffer = ByteArray(1024)
            Thread.sleep(50)
            val len = inputStream?.read(buffer) ?: 0
            String(buffer, 0, len).trim()
        } catch (e: IOException) {
            ""
        }
    }

    // ---------- 数据解析（带异常保护） ----------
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
                "0134" -> {
                    val ratio = (a * 256 + b) / 32768f
                    ratio * 14.7f
                }
                else -> 0f
            }
        } catch (e: Exception) {
            0f
        }
    }

    // ---------- 仪表板UI更新（带异常保护） ----------
    private fun updateDashboard() {
        dashboardView?.let { view ->
            try {
                val rpm = dataMap["010C"] ?: 0f
                val map = dataMap["010B"] ?: 0f
                val atm = dataMap["0133"] ?: 101.3f
                val boost = (map - atm) / 100f // 计算涡轮压力 bar

                view.findViewById<TextView>(R.id.tv_rpm).text =
                    "${String.format("%.0f", rpm)}\nrpm"
                view.findViewById<TextView>(R.id.tv_boost).text =
                    "${String.format("%.1f", boost)}\nbar"
                view.findViewById<TextView>(R.id.tv_afr).text =
                    "${String.format("%.1f", dataMap["0134"] ?: 14.7f)}\n空燃比"
                view.findViewById<TextView>(R.id.tv_ect).text =
                    "${String.format("%.0f", dataMap["0105"] ?: 0f)}\n℃水温"
                view.findViewById<TextView>(R.id.tv_iat).text =
                    "${String.format("%.0f", dataMap["010F"] ?: 0f)}\n℃进气"
                view.findViewById<TextView>(R.id.tv_load).text =
                    "${String.format("%.0f", dataMap["0104"] ?: 0f)}\n%负荷"
                view.findViewById<TextView>(R.id.tv_throttle).text =
                    "${String.format("%.0f", dataMap["0111"] ?: 0f)}\n%节气门"
                view.findViewById<TextView>(R.id.tv_stft).text =
                    "${String.format("%.1f", dataMap["0106"] ?: 0f)}\n%短修"
                view.findViewById<TextView>(R.id.tv_map).text =
                    "${String.format("%.0f", map)}\nkPa歧管"
                view.findViewById<TextView>(R.id.tv_speed).text =
                    "${String.format("%.0f", dataMap["010D"] ?: 0f)}\nkm/h"
                view.findViewById<TextView>(R.id.tv_maf).text =
                    "${String.format("%.1f", dataMap["0110"] ?: 0f)}\ng/s进气"
                view.findViewById<TextView>(R.id.tv_ltft).text =
                    "${String.format("%.1f", dataMap["0107"] ?: 0f)}\n%长修"
            } catch (e: Exception) {
                // 忽略UI更新异常，主流程不崩溃
            }
        }
    }

    // ---------- 生命周期销毁 ----------
    override fun onDestroy() {
        super.onDestroy()
        isPolling = false
        try {
            bluetoothSocket?.close()
        } catch (e: IOException) {
            e.printStackTrace()
        }
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
    }
}
