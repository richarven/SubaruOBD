package com.autoscan.legacyobd

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class BluetoothObdManager(private val listener: ObdDataListener) {
    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var isRunning = false
    private val uuid = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    interface ObdDataListener {
        fun onDataReceived(raw: String)
        fun onConnectSuccess()
        fun onConnectFail(msg: String)
        fun onDisconnect()
    }

    fun connect(device: BluetoothDevice) {
        Thread {
            try {
                socket = device.createRfcommSocketToServiceRecord(uuid)
                socket?.connect()
                inputStream = socket?.inputStream
                outputStream = socket?.outputStream
                isRunning = true
                listener.onConnectSuccess()
                readLoop()
            } catch (e: IOException) {
                listener.onConnectFail(e.message ?: "连接失败")
                close()
            }
        }.start()
    }

    private fun readLoop() {
        val buffer = ByteArray(1024)
        var read: Int
        while (isRunning) {
            try {
                read = inputStream?.read(buffer) ?: -1
                if (read > 0) {
                    val recv = String(buffer, 0, read)
                    listener.onDataReceived(recv)
                }
            } catch (_: IOException) {
                break
            }
        }
        listener.onDisconnect()
    }

    fun sendCommand(cmd: String) {
        Thread {
            try {
                outputStream?.write("$cmd\r".toByteArray())
                outputStream?.flush()
            } catch (_: IOException) {}
        }.start()
    }

    fun close() {
        isRunning = false
        try {
            inputStream?.close()
            outputStream?.close()
            socket?.close()
        } catch (_: IOException) {}
    }
}
