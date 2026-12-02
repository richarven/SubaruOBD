package com.autoscan.legacyobd

class OneKeyTester {

    fun testBattery(voltage: Float): String {
        return buildString {
            append("【电瓶健康检测】\n\n")
            when {
                voltage <= 0f -> append("⚠️ 未读取到电瓶电压\n请确保设备已连接并怠速运行")
                voltage < 12.2f -> append("❌ 电瓶电压过低\n熄火状态低于12.2V，电瓶亏电或老化\n建议：检查电瓶寿命、充电系统")
                voltage in 12.2f..12.8f -> append("✅ 熄火电压正常\n电瓶静态电压在正常范围")
                voltage in 13.5f..14.5f -> append("✅ 充电系统正常\n发电机输出电压正常")
                voltage > 14.8f -> append("❌ 充电电压过高\n发电机调节器可能故障\n建议：检查发电机")
                else -> append("⚠️ 电压异常\n请结合怠速/熄火状态判断")
            }
        }
    }

    fun testThrottle(load: Float, throttle: Float): String {
        return buildString {
            append("【节气门积碳检测】\n\n")
            when {
                load <= 0f -> append("⚠️ 未读取到相关数据\n请确保设备已连接，保持怠速状态")
                load > 40f && throttle < 10f -> append("❌ 怠速负荷偏高\n节气门可能存在积碳，导致开度小但负荷大\n建议：清洗节气门并匹配")
                load in 20f..35f && throttle in 3f..8f -> append("✅ 怠速状态正常\n节气门开度与负荷匹配良好")
                else -> append("⚠️ 数据异常\n请保持怠速、不开空调状态下重新检测")
            }
            append("\n\n参考标准：怠速负荷<35%，节气门开度3~8%")
        }
    }

    fun testEmission(): String {
        return buildString {
            append("【排放就绪检测】\n\n")
            append("该功能通过氧传感器和三元催化状态判断排放系统是否就绪。\n\n")
            append("检测条件：\n")
            append("1. 水温达到正常工作温度（80℃以上）\n")
            append("2. 怠速运行2分钟以上\n")
            append("3. 无故障码\n\n")
            append("判断标准：\n")
            append("✅ 前氧快速波动，后氧平稳 = 三元工作正常\n")
            append("❌ 后氧大幅波动 = 三元催化效率下降\n")
            append("❌ 前氧无变化 = 氧传感器故障\n\n")
            append("建议：切换到「氧传感波形」页面实时观察")
        }
    }
}
