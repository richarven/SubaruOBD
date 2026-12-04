package com.autoscan.legacyobd

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private var bluetoothSocket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var isPolling = false
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val dataMap = mutableMapOf<String, Float>()

    // 12个数据显示控件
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 纯代码创建整个界面
        setContentView(buildDashboard())
        // 启动蓝牙连接
        initBluetooth()
    }

    // 构建12项仪表板界面
    private fun buildDashboard(): FrameLayout {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4.dp(), 4.dp(), 4.dp(), 4.dp())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // 第1行：核心大参数
        val row1 = buildRow()
        tvRpm = buildItem("0\nrpm", "#ffffff", 22)
        tvBoost = buildItem("0.0\nbar", "#FF9800", 22)
        tvAfr = buildItem("0.0\n空燃比", "#ffffff", 22)
        tvEct = buildItem("0\n℃水温", "#4CAF50", 22)
        row1.addView(tvRpm, buildItemParam())
        row1.addView(tvBoost, buildItemParam())
        row1.addView(tvAfr, buildItemParam())
        row1.addView(tvEct, buildItemParam())

        // 第2行
        val row2 = buildRow()
        tvIat = buildItem("0\n℃进气", "#ffffff", 18)
        tvLoad = buildItem("0\n%负荷", "#ffffff", 18)
        tvThrottle = buildItem("0\n%节气门", "#ffffff", 18)
        tvStft = buildItem("0.0\n%短修", "#ffffff", 18)
        row2.addView(tvIat, buildItemParam())
        row2.addView(tvLoad, buildItemParam())
        row2.addView(tvThrottle, buildItemParam())
        row2.addView(tvStft, buildItemParam())

        // 第3行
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

        root.addView(mainLayout)
        return root
    }

    // 辅助方法：构建行
    private fun buildRow(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 4f
        }
    }

    // 辅助方法：构建行参数
    private fun buildRowParam(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply {
            topMargin = 3.dp()
        }
    }

    // 辅助方法：构建条目参数
    private fun buildItemParam(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1f
        ).apply {
            marginEnd = 3.dp()
        }
    }

    // 辅助方法：构建文本条目
    private fun buildItem(text: String, color: String, sizeSp: Int): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor(color))
            textSize = sizeSp.toFloat()
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#1e1e1e"))
        }
    }

    // dp转像素
    private fun Int.dp(): Int {
        val density = resources.displayMetrics.density
        return (this * density).toInt()
    }

    private fun initBluetooth() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) return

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

    private fun startPolling() {
        val cmds = listOf(
            "010C", "010B", "0105", "010F",
            "0104", "0111", "0106", "0107",
            "010D", "0110", "0133", "0134"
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
                    runOnUiThread { updateDashboard() }
                    Thread.sleep(200)
                } catch (e: Exception) {
                    Thread.sleep(1000)
                }
            }
        }.start()
    }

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
                else -> 0f
            }
        } catch (e: Exception) {
            0f
        }
    }

    private fun updateDashboard() {
        try {
            val rpm = dataMap["010C"] ?: 0f
            val map = dataMap["010B"] ?: 0f
            val atm = dataMap["0133"] ?: 101.3f
            val boost = (map - atm) / 100f

            tvRpm.text = "${String.format("%.0f", rpm)}\nrpm"
            tvBoost.text = "${String.format("%.1f", boost)}\nbar"
            tvAfr.text = "${String.format("%.1f", dataMap["0134"] ?: 14.7f)}\n空燃比"
            tvEct.text = "${String.format("%.0f", dataMap["0105"] ?: 0f)}\n℃水温"
            tvIat.text = "${String.format("%.0f", dataMap["010F"] ?: 0f)}\n℃进气"
            tvLoad.text = "${String.format("%.0f", dataMap["0104"] ?: 0f)}\n%负荷"
            tvThrottle.text = "${String.format("%.0f", dataMap["0111"] ?: 0f)}\n%节气门"
            tvStft.text = "${String.format("%.1f", dataMap["0106"] ?: 0f)}\n%短修"
            tvMap.text = "${String.format("%.0f", map)}\nkPa歧管"
            tvSpeed.text = "${String.format("%.0f", dataMap["010D"] ?: 0f)}\nkm/h"
            tvMaf.text = "${String.format("%.1f", dataMap["0110"] ?: 0f)}\ng/s进气"
            tvLtft.text = "${String.format("%.1f", dataMap["0107"] ?: 0f)}\n%长修"
        } catch (e: Exception) { }
    }

    override fun onDestroy() {
        super.onDestroy()
        isPolling = false
        try { bluetoothSocket?.close() } catch (e: IOException) { }
    }
}
