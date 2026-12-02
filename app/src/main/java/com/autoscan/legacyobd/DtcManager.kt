package com.autoscan.legacyobd

class DtcManager {
    private val dtcDict = hashMapOf(
        "P0300" to "检测到随机/多缸失火\n可能原因：火花塞老化、点火线圈故障、喷油嘴堵塞、进气漏气",
        "P0301" to "1缸失火\n可能原因：1缸火花塞、点火线圈、喷油嘴故障",
        "P0302" to "2缸失火\n可能原因：2缸火花塞、点火线圈、喷油嘴故障",
        "P0303" to "3缸失火\n可能原因：3缸火花塞、点火线圈、喷油嘴故障",
        "P0304" to "4缸失火\n可能原因：4缸火花塞、点火线圈、喷油嘴故障",
        "P0171" to "混合气过稀（第1排）\n可能原因：进气歧管漏气、燃油压力不足、氧传感器故障",
        "P0172" to "混合气过浓（第1排）\n可能原因：喷油嘴滴漏、空气流量计脏污、燃油压力过高",
        "P0420" to "三元催化器效率低于阈值\n可能原因：三元催化老化失效、后氧传感器故障",
        "P0128" to "冷却液温度低于节温器调节温度\n可能原因：节温器常开、水温传感器故障",
        "P0118" to "水温传感器电路电压过高\n可能原因：水温传感器断线、插头松动",
        "P0113" to "进气温度传感器电路电压过高\n可能原因：进气温度传感器故障、线路问题",
        "P0234" to "涡轮增压器增压过度\n可能原因：泄压阀卡滞、增压管路漏气、传感器故障",
        "P0505" to "怠速控制系统故障\n可能原因：怠速马达卡滞、节气门积碳、进气漏气",
        "P0401" to "EGR流量不足\n可能原因：EGR阀积碳堵塞、管路堵塞",
        "P0442" to "蒸发排放系统检测到少量泄漏\n可能原因：油箱盖没拧紧、碳罐管路泄漏",
        "P0134" to "前氧传感器无活动\n可能原因：前氧传感器损坏、线路断路",
        "P0140" to "后氧传感器无活动\n可能原因：后氧传感器损坏、线路断路"
    )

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

    fun getDescription(code: String): String {
        return dtcDict[code] ?: "暂无内置释义，建议查询对应车型维修手册"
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
