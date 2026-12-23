package com.sleeppulse.app.data.adapter

enum class GarminRegion(
    val displayZh: String,
    val baseUrl: String
) {
    CN(
        displayZh = "中国大陆 (.cn)",
        baseUrl = "https://personal.connectapi.garmin.cn"
    ),
    GLOBAL(
        displayZh = "国际区 (.com)",
        baseUrl = "https://personal.connectapi.garmin.com"
    )
}
