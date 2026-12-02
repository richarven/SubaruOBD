package com.autoscan.legacyobd

class DtcManager {
    fun parseDtc(raw: String): List<String> {
        val list = mutableListOf<String>()
        val data = raw.replace("43", "").replace("\n", "").replace(" ", "").trim()
        if (data.length < 4) return list
        for (i in data.indices step 4) {
            if (i + 3 >= data.length) break
            val chunk = data.substring(i, i + 4)
            list.add(decodeCode(chunk))
        }
        return list.filter { it != "P0000" }
    }

    private fun decodeCode(hex: String): String {
        val value = hex.toIntOrNull(16) ?: return "P0000"
        val first = value shr 14 and 0x03
        val prefix = when (first) {
            0 -> "P"
            1 -> "C"
            2 -> "B"
            3 -> "U"
            else -> "P"
        }
        val second = value shr 12 and 0x03
        val rest = value and 0x0FFF
        return "$prefix$second${rest.toString(16).padStart(3, '0').uppercase()}"
    }

    val readCmd = "03"
    val clearCmd = "04"
}
