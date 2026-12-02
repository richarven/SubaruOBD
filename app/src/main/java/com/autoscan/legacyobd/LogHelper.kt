package com.autoscan.legacyobd

import android.content.Context
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogHelper(private val context: Context) {
    private val format = SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)

    fun append(text: String) {
        runCatching {
            val file = File(context.filesDir, "obd_log.txt")
            FileWriter(file, true).use {
                it.write("[${format.format(Date())}] $text\r\n")
            }
        }
    }

    fun readAll(): String {
        val file = File(context.filesDir, "obd_log.txt")
        return if (file.exists()) file.readText() else "暂无日志记录"
    }

    fun clear() {
        runCatching {
            File(context.filesDir, "obd_log.txt").delete()
        }
    }
}
