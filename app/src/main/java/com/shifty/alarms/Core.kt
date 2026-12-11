package com.shifty.alarms

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.*
import kotlin.math.*

@Serializable data class Shift(val id: String, val name: String, val hour: Int, val minute: Int = 0)

@Serializable data class Cycle(
    val workDays: Int = 5,
    val offShifts: Int = 7,
    val shiftHours: Int = 8,
    val order: List<String> = listOf("s1", "s3", "s2"),
    val anchorDate: String = LocalDate.now().toString(),
    val anchorIndex: Int = 0,
    val nightCutoff: Int = 3   // ورديات بتبدأ قبل الساعة دي بتتحسب على اليوم اللي قبله (12 ص = ليلة اليوم السابق)
)

@Serializable data class City(val name: String, val lat: Double, val lng: Double, val zone: String)

@Serializable data class PrayerCfg(
    val city: City = City("6 أكتوبر", 29.9285, 30.9188, "Africa/Cairo"),
    val method: String = "EGYPT",
    val adj: Map<String, Int> = emptyMap()
)

@Serializable data class AlarmItem(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val kind: String = "FIXED",          // FIXED | SHIFT_START | SHIFT_END | PRAYER
    val hour: Int = 7, val minute: Int = 0,
    val offset: Int = 0,                 // minutes, negative = before
    val prayer: String = "FAJR",
    val shifts: List<String> = emptyList(), // shift ids and/or "OFF"; empty = all
    val days: List<Int> = emptyList(),      // DayOfWeek 1=Mon..7=Sun; empty = all
    val sound: String = "normal",           // normal | loud | uri
    val volume: Int = 80,
    val vibrate: Boolean = true,
    val gradual: Boolean = false,
    val snooze: Int = 5,
    val math: Boolean = false,
    val mathType: String = "MUL",   // ADD | MUL | MIX
    val mathLevel: Int = 2,         // 1..4
    val mathCount: Int = 1          // عدد المسائل
)

@Serializable data class AppData(
    val shifts: List<Shift> = listOf(Shift("s1", "أولى", 8), Shift("s2", "ثانية", 16), Shift("s3", "ثالثة", 0)),
    val cycle: Cycle = Cycle(),
    val prayer: PrayerCfg = PrayerCfg(),
    val alarms: List<AlarmItem> = emptyList(),
    val overrides: Map<String, String> = emptyMap(),
    val skipped: List<String> = emptyList(),
    val fired: List<String> = emptyList(),
    val use24: Boolean = true,
    val statusNotif: Boolean = true,
    val group: String = ""
)

val cities = listOf(
    City("6 أكتوبر", 29.9285, 30.9188, "Africa/Cairo"), City("القاهرة", 30.0444, 31.2357, "Africa/Cairo"),
    City("الجيزة", 30.0131, 31.2089, "Africa/Cairo"), City("الإسكندرية", 31.2001, 29.9187, "Africa/Cairo"),
    City("بورسعيد", 31.2653, 32.3019, "Africa/Cairo"), City("السويس", 29.9668, 32.5498, "Africa/Cairo"),
    City("الإسماعيلية", 30.5965, 32.2715, "Africa/Cairo"), City("المنصورة", 31.0409, 31.3785, "Africa/Cairo"),
    City("طنطا", 30.7865, 31.0004, "Africa/Cairo"), City("أسيوط", 27.1783, 31.1859, "Africa/Cairo"),
    City("الأقصر", 25.6872, 32.6396, "Africa/Cairo"), City("أسوان", 24.0889, 32.8998, "Africa/Cairo"),
    City("الغردقة", 27.2579, 33.8116, "Africa/Cairo"), City("شرم الشيخ", 27.9158, 34.3300, "Africa/Cairo"),
    City("مكة", 21.3891, 39.8579, "Asia/Riyadh"), City("المدينة", 24.4672, 39.6024, "Asia/Riyadh"),
    City("الرياض", 24.7136, 46.6753, "Asia/Riyadh"), City("دبي", 25.2048, 55.2708, "Asia/Dubai")
)

fun defaultAlarms() = listOf(
    AlarmItem("a1", "صحيان الشغل", kind = "SHIFT_START", offset = -90, shifts = listOf("s1", "s2", "s3")),
    AlarmItem("a2", "الفجر", enabled = false, kind = "PRAYER", prayer = "FAJR", offset = -15, shifts = listOf("s1", "s2", "OFF")),
    AlarmItem("a3", "الجمعة", enabled = false, kind = "FIXED", hour = 10, minute = 30, days = listOf(5), sound = "loud")
)

object Store {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun enc(a: AlarmItem): String = json.encodeToString(AlarmItem.serializer(), a)
    fun dec(s: String): AlarmItem = json.decodeFromString(AlarmItem.serializer(), s)
    fun export(d: AppData): String = json.encodeToString(AppData.serializer(), d)
    fun imp(s: String): AppData = json.decodeFromString(AppData.serializer(), s)
    fun load(c: Context): AppData {
        val s = c.getSharedPreferences("d", 0).getString("data", null)
        if (s != null) try { return imp(s).also { Fmt.use24 = it.use24 } } catch (e: Exception) { }
        val d = AppData(alarms = defaultAlarms())
        save(c, d)
        return d
    }
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    fun syncUri(c: Context): String? = c.getSharedPreferences("d", 0).getString("syncUri", null)
    fun setSyncUri(c: Context, u: String?) { c.getSharedPreferences("d", 0).edit().putString("syncUri", u).apply() }
    fun writeSync(c: Context, s: String) {
        val u = syncUri(c) ?: return
        val app = c.applicationContext
        io.execute {
            try { app.contentResolver.openOutputStream(android.net.Uri.parse(u), "wt")?.use { it.write(s.toByteArray()) } } catch (e: Exception) { }
        }
    }
    fun save(c: Context, d: AppData) {
        val s = export(d)
        c.getSharedPreferences("d", 0).edit().putString("data", s).apply()
        Fmt.use24 = d.use24
        writeSync(c, s)
    }
}

object Fmt { var use24 = true }
fun fmt(h: Int, m: Int): String =
    if (Fmt.use24) "%02d:%02d".format(h, m)
    else "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "ص" else "م")

object Sounds {
    val normal = listOf("normal" to "بيب", "n2_chime" to "رنة", "n3_bell" to "جرس", "n4_digital" to "ديجيتال")
    val loud = listOf("loud" to "سرينة", "l2_buzzer" to "صفارة", "l3_horn" to "بوق", "l4_rapid" to "سريع")
    fun res(id: String) = when (id) { "normal" -> "alarm_normal"; "loud" -> "alarm_loud"; else -> id }
    fun pickRandom(id: String): String = when (id) {
        "rnd_n" -> normal.random().first
        "rnd_l" -> loud.random().first
        "rnd_all" -> (normal + loud).random().first
        else -> id
    }
    fun label(id: String): String = (normal + loud).firstOrNull { it.first == id }?.second
        ?: when (id) { "rnd_n" -> "عشوائي (عادي)"; "rnd_l" -> "عشوائي (Loud)"; "rnd_all" -> "عشوائي (الكل)"; else -> "مخصص" }
}

object Groups {
    // مأخوذة من جدول ورادي 2026 (الدورة بتتكرر كل 20 يوم)
    val list = listOf("A" to ("2025-12-28" to 2), "B" to ("2025-12-25" to 0), "C" to ("2025-12-26" to 1), "D" to ("2025-12-30" to 0))
    fun apply(d: AppData, g: String): AppData {
        val a = list.first { it.first == g }.second
        return d.copy(group = g, cycle = d.cycle.copy(workDays = 5, offShifts = 7, shiftHours = 8,
            order = listOf("s1", "s3", "s2"), anchorDate = a.first, anchorIndex = a.second, nightCutoff = 3))
    }
    fun templateAlarms(): List<AlarmItem> {
        fun id() = java.util.UUID.randomUUID().toString()
        return listOf(
            AlarmItem(id(), "صحيان الشغل", kind = "SHIFT_START", offset = -75, shifts = listOf("s1", "s2", "s3"), sound = "loud", gradual = true, math = true),
            AlarmItem(id(), "الفجر", kind = "PRAYER", prayer = "FAJR", offset = -15, shifts = listOf("s1", "s2", "OFF"), gradual = true, math = true),
            AlarmItem(id(), "الجمعة", kind = "PRAYER", prayer = "DHUHR", offset = -60, shifts = listOf("s2", "s3", "OFF"), days = listOf(5), gradual = true),
            AlarmItem(id(), "صلاة الظهر", kind = "PRAYER", prayer = "DHUHR", shifts = listOf("s2", "s3"), gradual = true),
            AlarmItem(id(), "صلاة العصر", kind = "PRAYER", prayer = "ASR", shifts = listOf("s2", "s3"), gradual = true),
            AlarmItem(id(), "صلاة المغرب", kind = "PRAYER", prayer = "MAGHRIB", shifts = listOf("s3"), gradual = true),
            AlarmItem(id(), "صلاة العشاء", kind = "PRAYER", prayer = "ISHA", shifts = listOf("s3", "s1"), gradual = true)
        )
    }
}

object MathQ {
    fun gen(type: String, lvl: Int): Pair<String, Int> {
        val l = lvl.coerceIn(1, 4)
        val t = if (type == "ADD" || type == "MUL" || type == "MIX") type else "MUL"
        return when (t) {
            "ADD" -> {
                val r = listOf(10..30, 30..99, 100..499, 500..2999)[l - 1]
                val a = r.random(); val b = r.random()
                if (listOf(true, false).random()) "$a + $b" to a + b else "${maxOf(a, b)} − ${minOf(a, b)}" to abs(a - b)
            }
            "MUL" -> {
                val (ra, rb) = listOf(2..9 to 2..9, 12..29 to 3..9, 12..29 to 11..19, 21..99 to 11..39)[l - 1]
                val a = ra.random(); val b = rb.random(); "$a × $b" to a * b
            }
            else -> {
                val x = listOf(Triple(2..9, 2..9, 1..20), Triple(11..19, 3..9, 10..50), Triple(12..29, 6..12, 20..99), Triple(21..49, 11..29, 100..499))[l - 1]
                val a = x.first.random(); val b = x.second.random(); val c = x.third.random()
                if (listOf(true, false).random()) "$a × $b + $c" to a * b + c else "${a * b + c} − $c" to a * b
            }
        }
    }
}

data class Inst(val start: LocalDateTime, val end: LocalDateTime, val shift: Shift, val day: LocalDate)
data class Trig(val alarm: AlarmItem, val at: LocalDateTime) { val key: String get() = "${alarm.id}@$at" }

object Sched {
    fun instances(d: AppData, upTo: LocalDate): List<Inst> {
        val c = d.cycle
        val byId = d.shifts.associateBy { it.id }
        if (c.order.isEmpty()) return emptyList()
        val hrs = c.shiftHours.coerceIn(1, 24).toLong()
        val wd = c.workDays.coerceAtLeast(1)
        val cut = c.nightCutoff
        fun dayOf(st: LocalDateTime, s: Shift): LocalDate = if (s.hour < cut) st.toLocalDate().minusDays(1) else st.toLocalDate()
        fun startOf(day: LocalDate, s: Shift): LocalDateTime =
            day.plusDays(if (s.hour < cut) 1L else 0L).atTime(s.hour, s.minute)
        val out = ArrayList<Inst>()
        var idx = c.anchorIndex.mod(c.order.size)
        var sh = byId[c.order[idx]] ?: return emptyList()
        var start = startOf(LocalDate.parse(c.anchorDate), sh)
        var guard = 0
        while (!dayOf(start, sh).isAfter(upTo) && guard++ < 3000) {
            var last = start
            for (i in 0 until wd) {
                val s = start.plusDays(i.toLong())
                out += Inst(s, s.plusHours(hrs), sh, dayOf(s, sh))
                last = s
            }
            val offEnd = last.plusHours(hrs * (1 + c.offShifts.coerceAtLeast(0)))
            idx = (idx + 1) % c.order.size
            sh = byId[c.order[idx]] ?: break
            var cand = offEnd.toLocalDate().atTime(sh.hour, sh.minute)
            if (cand.isBefore(offEnd)) cand = cand.plusDays(1)
            start = cand
        }
        val ov = d.overrides
        val res = ArrayList<Inst>(out.filter { it.day.toString() !in ov })
        for ((ds, sid) in ov) {
            val s = byId[sid] ?: continue
            val day = try { LocalDate.parse(ds) } catch (e: Exception) { continue }
            if (day.isAfter(upTo)) continue
            val st = startOf(day, s)
            res += Inst(st, st.plusHours(hrs), s, day)
        }
        return res.sortedBy { it.start.toEpochSecond(ZoneOffset.UTC) }
    }

    fun status(insts: List<Inst>, date: LocalDate): String =
        insts.firstOrNull { it.day == date }?.shift?.id ?: "OFF"

    private fun ok(a: AlarmItem, st: String, date: LocalDate) =
        (a.shifts.isEmpty() || st in a.shifts) && (a.days.isEmpty() || date.dayOfWeek.value in a.days)

    fun triggers(d: AppData, from: LocalDateTime, days: Int = 10): List<Trig> {
        val today = from.toLocalDate()
        val insts = instances(d, today.plusDays(days + 3L))
        val ptCache = HashMap<LocalDate, Map<String, LocalTime>>()
        val out = ArrayList<Trig>()
        for (a in d.alarms) {
            if (!a.enabled) continue
            if (a.kind == "SHIFT_START" || a.kind == "SHIFT_END") {
                for (i in insts) {
                    if (!ok(a, i.shift.id, i.day)) continue
                    val base = if (a.kind == "SHIFT_START") i.start else i.end
                    out += Trig(a, base.plusMinutes(a.offset.toLong()))
                }
            } else {
                for (k in -1..days) {
                    val date = today.plusDays(k.toLong())
                    if (!ok(a, status(insts, date), date)) continue
                    if (a.kind == "FIXED") {
                        out += Trig(a, date.atTime(a.hour, a.minute))
                    } else {
                        val t = ptCache.getOrPut(date) { Prayer.times(d.prayer, date) }[a.prayer] ?: continue
                        out += Trig(a, date.atTime(t).plusMinutes(a.offset.toLong()))
                    }
                }
            }
        }
        return out.filter { !it.at.isBefore(from) }.sortedBy { it.at.toEpochSecond(ZoneOffset.UTC) }
    }
}

object Prayer {
    class M(val ar: String, val fajr: Double, val isha: Double)
    val names = listOf("FAJR", "SUNRISE", "DHUHR", "ASR", "MAGHRIB", "ISHA")
    val ar = mapOf("FAJR" to "الفجر", "SUNRISE" to "الشروق", "DHUHR" to "الظهر", "ASR" to "العصر", "MAGHRIB" to "المغرب", "ISHA" to "العشاء")
    val methods = mapOf(
        "EGYPT" to M("الهيئة المصرية", 19.5, 17.5), "MWL" to M("رابطة العالم الإسلامي", 18.0, 17.0),
        "KARACHI" to M("كراتشي", 18.0, 18.0), "ISNA" to M("أمريكا الشمالية", 15.0, 15.0),
        "UMM" to M("أم القرى", 18.5, -90.0)
    )
    private fun ds(x: Double) = sin(Math.toRadians(x))
    private fun dc(x: Double) = cos(Math.toRadians(x))
    private fun fixA(a: Double) = a - 360 * floor(a / 360)

    fun times(p: PrayerCfg, date: LocalDate): Map<String, LocalTime> {
        val m = methods[p.method] ?: methods.getValue("EGYPT")
        val zone = ZoneId.of(p.city.zone)
        val tz = zone.rules.getOffset(date.atTime(12, 0).atZone(zone).toInstant()).totalSeconds / 3600.0
        val lat = p.city.lat
        val lng = p.city.lng
        var y = date.year
        var mo = date.monthValue
        if (mo <= 2) { y -= 1; mo += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4)
        val jd = floor(365.25 * (y + 4716)) + floor(30.6001 * (mo + 1)) + date.dayOfMonth + b - 1524.5 + 0.5 - lng / 360
        val d0 = jd - 2451545.0
        val g = fixA(357.529 + 0.98560028 * d0)
        val q = fixA(280.459 + 0.98564736 * d0)
        val l = fixA(q + 1.915 * ds(g) + 0.020 * ds(2 * g))
        val e = 23.439 - 0.00000036 * d0
        var ra = Math.toDegrees(atan2(dc(e) * ds(l), dc(l))) / 15
        ra -= 24 * floor(ra / 24)
        var eqt = q / 15 - ra
        if (eqt > 12) eqt -= 24
        if (eqt < -12) eqt += 24
        val decl = Math.toDegrees(asin(ds(e) * ds(l)))
        val noon = 12 + tz - lng / 15 - eqt
        fun ang(x: Double): Double =
            Math.toDegrees(acos((-ds(x) - ds(decl) * ds(lat)) / (dc(decl) * dc(lat)))) / 15
        val sunrise = noon - ang(0.833)
        val sunset = noon + ang(0.833)
        val xAng = Math.toDegrees(atan(1.0 / (1 + tan(Math.toRadians(abs(lat - decl))))))
        val asr = noon + Math.toDegrees(acos((ds(xAng) - ds(decl) * ds(lat)) / (dc(decl) * dc(lat)))) / 15
        val fajr = noon - ang(m.fajr)
        val isha = if (m.isha > 0) noon + ang(m.isha) else sunset - m.isha / 60
        val raw = mapOf("FAJR" to fajr, "SUNRISE" to sunrise, "DHUHR" to noon, "ASR" to asr, "MAGHRIB" to sunset, "ISHA" to isha)
        return raw.filterValues { !it.isNaN() }.mapValues { (k, v) ->
            val s = Math.floorMod(Math.round(v * 60).toInt() + (p.adj[k] ?: 0), 1440)
            LocalTime.of(s / 60, s % 60)
        }
    }
}
