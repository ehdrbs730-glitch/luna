package com.luna.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale

object Weather {
    private fun codeKo(c: Int): String = when (c) {
        0 -> "맑음"
        1 -> "대체로 맑음"
        2 -> "구름 조금"
        3 -> "흐림"
        45, 48 -> "안개"
        51, 53, 55, 56, 57 -> "이슬비"
        61, 63, 65, 66, 67, 80, 81, 82 -> "비"
        71, 73, 75, 77, 85, 86 -> "눈"
        95, 96, 99 -> "천둥번개"
        else -> "흐림"
    }

    private fun isWet(c: Int) = c in 51..67 || c in 71..77 || c in 80..86 || c >= 95
    private fun isSnow(c: Int) = c in 71..77 || c == 85 || c == 86

    private fun loc(ctx: Context): Pair<Double, Double> {
        // 마지막으로 알았던 위치를 기억해 둔다 (브리핑은 백그라운드라 위치를 새로 못 얻는다)
        val sp = ctx.getSharedPreferences("luna", Context.MODE_PRIVATE)
        val seoul = if (sp.contains("lastLat")) Pair(sp.getFloat("lastLat", 37.5665f).toDouble(), sp.getFloat("lastLon", 126.978f).toDouble()) else Pair(37.5665, 126.9780)
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return seoul
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            var best: android.location.Location? = null
            for (p in lm.getProviders(true)) {
                val l = lm.getLastKnownLocation(p) ?: continue
                val b = best
                if (b == null || l.time > b.time) best = l
            }
            val b = best
            if (b != null) {
                sp.edit().putFloat("lastLat", b.latitude.toFloat()).putFloat("lastLon", b.longitude.toFloat()).apply()
                Pair(b.latitude, b.longitude)
            } else seoul
        } catch (e: Exception) { seoul }
    }

    @Suppress("DEPRECATION")
    private fun place(ctx: Context, lat: Double, lon: Double): String {
        return try {
            val a = Geocoder(ctx, Locale.KOREAN).getFromLocation(lat, lon, 1)?.firstOrNull()
            a?.subLocality ?: a?.locality ?: a?.thoroughfare ?: ""
        } catch (e: Exception) { "" }
    }

    /** 지금 있는 동네 이름 (모르면 빈 글자). 주차 기억에 쓴다. */
    fun areaName(ctx: Context): String {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return ""
        return try { val l = loc(ctx); place(ctx, l.first, l.second) } catch (e: Throwable) { "" }
    }

    private fun get(u: String): JSONObject {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 4000
        return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    }

    private fun dust(pm25: Double, pm10: Double): String {
        fun g25(v: Double) = when { v <= 15 -> 0; v <= 35 -> 1; v <= 75 -> 2; else -> 3 }
        fun g10(v: Double) = when { v <= 30 -> 0; v <= 80 -> 1; v <= 150 -> 2; else -> 3 }
        val names = listOf("좋음", "보통", "나쁨", "매우 나쁨")
        val a = g25(pm25)
        val b = g10(pm10)
        val worst = maxOf(a, b)
        val tip = when (worst) { 2 -> " 마스크를 쓰는 게 좋아요."; 3 -> " 바깥 활동은 줄이고 마스크를 꼭 쓰세요."; else -> "" }
        return "미세먼지는 ${names[b]}, 초미세먼지는 ${names[a]}이에요.$tip"
    }

    private fun clothes(feel: Long): String = when {
        feel <= -5 -> "아주 추워요. 패딩에 목도리와 장갑까지 챙기세요."
        feel <= 4 -> "추워요. 두꺼운 외투나 패딩을 입으세요."
        feel <= 9 -> "쌀쌀해요. 코트나 두꺼운 겉옷이 좋아요."
        feel <= 16 -> "선선해요. 가벼운 겉옷을 챙기세요."
        feel <= 22 -> "활동하기 좋은 날씨예요. 긴팔이 알맞아요."
        feel <= 27 -> "조금 더워요. 반팔이 좋아요."
        else -> "많이 더워요. 시원하게 입고 물을 자주 드세요."
    }

    private fun hourKo(h: Int): String {
        if (h == 0) return "밤 12시"
        val ampm = if (h < 12) "오전" else "오후"
        var x = h % 12
        if (x == 0) x = 12
        return "$ampm ${x}시"
    }

    /** 자세한 날씨. day: 0 오늘, 1 내일, 2 모레. 실패하면 빈 문자열. */
    fun detail(ctx: Context, day: Int = 0): String {
        return try {
            val (lat, lon) = loc(ctx)
            val o = get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
                "&hourly=temperature_2m,precipitation_probability,weather_code" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max,sunrise,sunset" +
                "&timezone=auto&forecast_days=3&wind_speed_unit=ms")
            val cur = o.getJSONObject("current")
            val d = o.getJSONObject("daily")
            val h = o.getJSONObject("hourly")
            val where = if (lat == 37.5665 && lon == 126.9780) "서울(현재 위치를 몰라서 서울 기준)" else place(ctx, lat, lon)
            val sb = StringBuilder()
            val hi = Math.round(d.getJSONArray("temperature_2m_max").getDouble(day))
            val lo = Math.round(d.getJSONArray("temperature_2m_min").getDouble(day))
            val pp = d.getJSONArray("precipitation_probability_max").optInt(day, 0)
            val dayCode = d.getJSONArray("weather_code").getInt(day)
            val feel: Long

            if (day == 0) {
                val t = Math.round(cur.getDouble("temperature_2m"))
                feel = Math.round(cur.getDouble("apparent_temperature"))
                val hum = cur.optInt("relative_humidity_2m", 0)
                val wind = cur.optDouble("wind_speed_10m", 0.0)
                if (where.isNotBlank()) sb.append("$where 날씨예요. ")
                sb.append("지금은 ${t}도이고 ${codeKo(cur.getInt("weather_code"))}이에요. ")
                if (Math.abs(feel - t) >= 2) sb.append("체감 온도는 ${feel}도예요. ")
                sb.append("오늘 최저 ${lo}도, 최고 ${hi}도예요. ")
                if (hi - lo >= 10) sb.append("일교차가 커요. ")
                sb.append("습도는 ${hum}퍼센트")
                sb.append(if (wind >= 8) ", 바람이 강하게 불어요. " else if (wind >= 4) ", 바람이 조금 불어요. " else "예요. ")
            } else {
                feel = (hi + lo) / 2
                val dn = if (day == 1) "내일" else "모레"
                if (where.isNotBlank()) sb.append("$where $dn 날씨예요. ")
                sb.append("${dn}은 ${codeKo(dayCode)}, 최저 ${lo}도, 최고 ${hi}도예요. ")
                if (hi - lo >= 10) sb.append("일교차가 커요. ")
            }

            val nowHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

            // 비나 눈이 오는 시간대
            try {
                val probs = h.getJSONArray("precipitation_probability")
                val codes = h.getJSONArray("weather_code")
                val from = if (day == 0) nowHour else day * 24
                val to = (day + 1) * 24
                var first = -1
                var last = -1
                var snow = false
                for (i in from until minOf(to, probs.length())) {
                    val wet = probs.optInt(i, 0) >= 50 || isWet(codes.optInt(i, 0))
                    if (wet) {
                        if (first < 0) first = i
                        last = i
                        if (isSnow(codes.optInt(i, 0))) snow = true
                    }
                }
                val what = if (snow) "눈" else "비"
                if (first >= 0) {
                    val f = first % 24
                    val l = (last % 24) + 1
                    if (day == 0 && first == nowHour) sb.append("지금부터 ${hourKo(l % 24)}쯤까지 $what 소식이 있어요. ")
                    else sb.append("${hourKo(f)}쯤부터 ${hourKo(l % 24)}쯤까지 $what 소식이 있어요. ")
                    sb.append("우산을 챙기세요. ")
                } else {
                    sb.append(if (pp >= 30) "$what 올 확률은 ${pp}퍼센트로 높지 않아요. " else "$what 소식은 없어요. ")
                }
            } catch (e: Exception) { }

            if (day == 0) {
                try {
                    val aq = get("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=pm10,pm2_5&timezone=auto")
                        .getJSONObject("current")
                    sb.append(dust(aq.getDouble("pm2_5"), aq.getDouble("pm10"))).append(" ")
                } catch (e: Exception) { }
                val uv = d.getJSONArray("uv_index_max").optDouble(0, 0.0)
                if (uv >= 6 && nowHour < 16) sb.append("자외선이 강하니 선크림을 바르세요. ")
            }
            sb.append(clothes(feel))
            sb.toString().trim()
        } catch (e: Exception) { "" }
    }

    fun summary(ctx: Context): String = detail(ctx, 0)

    /** 일주일 예보 (AI에게 참고 정보로 주는 용도). 실패하면 빈 문자열. */
    fun week(ctx: Context): String {
        return try {
            val (lat, lon) = loc(ctx)
            val d = get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=7")
                .getJSONObject("daily")
            val days = d.getJSONArray("time")
            val sb = StringBuilder()
            val inF = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outF = java.text.SimpleDateFormat("M월 d일 EEEE", Locale.KOREAN)
            for (i in 0 until days.length()) {
                val day = inF.parse(days.getString(i)) ?: continue
                sb.append(outF.format(day)).append(": ")
                    .append(codeKo(d.getJSONArray("weather_code").getInt(i)))
                    .append(", 최저 ").append(Math.round(d.getJSONArray("temperature_2m_min").getDouble(i))).append("도")
                    .append(", 최고 ").append(Math.round(d.getJSONArray("temperature_2m_max").getDouble(i))).append("도")
                    .append(", 비나 눈 올 확률 ").append(d.getJSONArray("precipitation_probability_max").optInt(i, 0)).append("퍼센트\n")
            }
            sb.toString().trim()
        } catch (e: Exception) { "" }
    }
}
