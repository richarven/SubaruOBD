package com.autoscan.legacyobd

import java.util.HashMap

class ObdPidParser {
    val reference = hashMapOf(
        "RPM" to "怠速650±50rpm；红线6500rpm",
        "LOAD" to "怠速<30%；满负荷85~100%",
        "ECT" to "正常工作温度82~95℃",
        "IAT" to "高于环境温度10~25℃正常",
        "BOOST" to "原厂峰值0.6~0.8bar；怠速负压正常",
        "O2S1" to "前氧0.1~0.9V快速跳动；不跳动=传感器老化",
        "O2S2" to "后氧稳定0.4~0.6V；大幅波动=三元失效",
        "AFR" to "怠速14.5~15.2；增压工况11.5~13.5",
        "IGN" to "怠速8~15°；增压随负荷减小",
        "STFT" to "±10%以内正常；超±15%检查漏气/喷油",
        "LTFT" to "±10%以内正常；长期偏移需校准",
        "THROTTLE" to "怠速0~5%；全开>90%",
        "BATTERY" to "熄火12.2~12.8V；着车13.5~14.5V"
    )

    fun parse(raw: String): HashMap<String, Float> {
        val result = HashMap<String, Float>()
        val line = raw.replace(">", "").replace(" ", "").trim()

        if (line.startsWith("410C") && line.length >= 8) {
            val rpm = line.substring(4, 8).toInt(16) / 4f
            result["RPM"] = rpm
        }
        if (line.startsWith("4104") && line.length >= 6) {
            val load = line.substring(4, 6).toInt(16) * 100f / 255f
            result["LOAD"] = load
        }
        if (line.startsWith("4105") && line.length >= 6) {
            val ect = line.substring(4, 6).toInt(16) - 40f
            result["ECT"] = ect
        }
        if (line.startsWith("410F") && line.length >= 6) {
            val iat = line.substring(4, 6).toInt(16) - 40f
            result["IAT"] = iat
        }
        if (line.startsWith("410B") && line.length >= 6) {
            val map = line.substring(4, 6).toInt(16).toFloat()
            result["MAP_KPA"] = map
        }
        if (line.startsWith("4133") && line.length >= 6) {
            val atm = line.substring(4, 6).toInt(16).toFloat()
            result["ATM_KPA"] = atm
        }
        if (result.containsKey("MAP_KPA") && result.containsKey("ATM_KPA")) {
            val boost = (result["MAP_KPA"]!! - result["ATM_KPA"]!!) / 100f
            result["BOOST"] = boost
        }
        if (line.startsWith("4111") && line.length >= 6) {
            val throttle = line.substring(4, 6).toInt(16) * 100f / 255f
            result["THROTTLE"] = throttle
        }
        if (line.startsWith("4142") && line.length >= 8) {
            val a = line.substring(4, 6).toInt(16)
            val b = line.substring(6, 8).toInt(16)
            val bat = (256 * a + b) / 1000f
            result["BATTERY"] = bat
        }
        if (line.startsWith("4114") && line.length >= 6) {
            val o2 = line.substring(4, 6).toInt(16) / 200f
            result["O2S1"] = o2
        }
        if (line.startsWith("4115") && line.length >= 6) {
            val o2 = line.substring(4, 6).toInt(16) / 200f
            result["O2S2"] = o2
        }
        if (line.startsWith("4124") && line.length >= 8) {
            val a = line.substring(4, 6).toInt(16)
            val b = line.substring(6, 8).toInt(16)
            val afr = (256 * a + b) / 32768f * 14.7f
            result["AFR"] = afr
        }
        if (line.startsWith("410E") && line.length >= 6) {
            val ign = line.substring(4, 6).toInt(16) / 2f - 64f
            result["IGN"] = ign
        }
        if (line.startsWith("4106") && line.length >= 6) {
            val stft = line.substring(4, 6).toInt(16) / 2f - 128f
            result["STFT"] = stft
        }
        if (line.startsWith("4107") && line.length >= 6) {
            val ltft = line.substring(4, 6).toInt(16) / 2f - 128f
            result["LTFT"] = ltft
        }
        return result
    }

    fun getO2Guide(): String {
        return """【斯巴鲁力狮2.5GT 氧传感器参考】
前氧(O2S1)：0.1~0.9V快速循环摆动，约100ms/周期
✅ 正常：电压持续跳变
❌ 异常：固定0.45V=断线/无信号；持续高压=混合气过浓

后氧(O2S2)：稳定在0.4~0.6V，波动极小
✅ 正常：几乎平直
❌ 异常：跟随前氧大幅波动=三元催化失效

空燃比AFR：理论14.7
怠速14.5~15.2，急加速10~12，稳态增压11.5~13.5""".trimIndent()
    }
}
