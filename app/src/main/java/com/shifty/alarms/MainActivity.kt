@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.shifty.alarms

import android.Manifest
import android.app.DatePickerDialog as AndroidDatePicker
import android.app.TimePickerDialog as AndroidTimePicker
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DTextStyle
import java.util.Collections
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Scheduler.reschedule(this)
        setContent { App() }
    }
}

fun <T> List<T>.toggle(x: T): List<T> = if (x in this) this - x else this + x
fun Context.open(i: Intent) {
    try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (e: Exception) { Toast.makeText(this, "مش متاح على جهازك", Toast.LENGTH_SHORT).show() }
}
fun shiftName(d: AppData, id: String) = if (id == "OFF") "إجازة" else d.shifts.firstOrNull { it.id == id }?.name ?: "؟"

@Composable fun App() {
    val ctx = LocalContext.current
    var data by remember { mutableStateOf(Store.load(ctx)) }
    var tab by remember { mutableStateOf(0) }
    Fmt.use24 = data.use24
    val up: (AppData) -> Unit = {
        val nd = it.copy(fired = Store.load(ctx).fired)
        Fmt.use24 = nd.use24
        data = nd; Store.save(ctx, nd); Scheduler.reschedule(ctx)
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Scheduler.reschedule(ctx) }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Scaffold(bottomBar = {
                NavigationBar {
                    listOf("اليوم" to "🏠", "المنبهات" to "⏰", "التقويم" to "📅", "الإعدادات" to "⚙️").forEachIndexed { i, p ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Text(p.second) }, label = { Text(p.first) })
                    }
                }
            }) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    when (tab) {
                        0 -> TodayScreen(data, up)
                        1 -> AlarmsScreen(data, up)
                        2 -> CalScreen(data, up)
                        else -> SettingsScreen(data, up)
                    }
                }
            }
        }
    }
}

@Composable fun Ch(t: String, sel: Boolean, onClick: () -> Unit) =
    FilterChip(selected = sel, onClick = onClick, label = { Text(t) })

@Composable fun NumField(label: String, v: Int, mod: Modifier = Modifier, onChange: (Int) -> Unit) {
    var t by remember(v) { mutableStateOf(v.toString()) }
    OutlinedTextField(
        value = t, onValueChange = { t = it.filter(Char::isDigit).take(4); t.toIntOrNull()?.let(onChange) },
        label = { Text(label) }, singleLine = true, modifier = mod,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

@Composable fun TimeBtn(h: Int, m: Int, label: String = "", onPick: (Int, Int) -> Unit) {
    val c = LocalContext.current
    OutlinedButton(onClick = { AndroidTimePicker(c, { _, hh, mm -> onPick(hh, mm) }, h, m, Fmt.use24).show() }) {
        Text("$label ${fmt(h, m)}")
    }
}

@Composable fun DateBtn(label: String, d: LocalDate, onPick: (LocalDate) -> Unit) {
    val c = LocalContext.current
    OutlinedButton(onClick = {
        AndroidDatePicker(c, { _, y, mo, da -> onPick(LocalDate.of(y, mo + 1, da)) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }) { Text("$label: $d") }
}

@Composable fun Sec(t: String, content: @Composable ColumnScope.() -> Unit) =
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }

@Composable fun SwitchRow(t: String, v: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(t, Modifier.weight(1f)); Switch(checked = v, onCheckedChange = onChange)
    }

@Composable fun GroupDialog(init: String, onApply: (String, Boolean) -> Unit, onClose: () -> Unit) {
    var sel by remember { mutableStateOf(init) }
    AlertDialog(onDismissRequest = onClose, confirmButton = {}, title = { Text("اختار جروبك") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("الجروب بيضبط الدورة تلقائياً من جدول الورادي 2026. وتقدر تضيف معاه منبهات مقترحة تعدلها بعدين زي ما تحب.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Groups.list.forEach { (g, _) -> Ch("جروب $g", sel == g) { sel = g } } }
            Button(onClick = { onApply(sel, true) }, enabled = sel in Groups.list.map { it.first }, modifier = Modifier.fillMaxWidth()) { Text("الجدول + منبهات مقترحة") }
            OutlinedButton(onClick = { onApply(sel, false) }, enabled = sel in Groups.list.map { it.first }, modifier = Modifier.fillMaxWidth()) { Text("الجدول بس") }
            TextButton(onClick = onClose) { Text("إلغاء") }
        }
    })
}

// ---------------- اليوم ----------------
@Composable fun TodayScreen(d: AppData, up: (AppData) -> Unit) {
    val now = LocalDateTime.now()
    val today = now.toLocalDate()
    val insts = remember(d) { Sched.instances(d, today.plusDays(3)) }
    var all by remember { mutableStateOf(false) }
    var grp by remember { mutableStateOf(false) }
    fun lab(date: LocalDate): String {
        val s = Sched.status(insts, date)
        val sh = d.shifts.firstOrNull { it.id == s }
        return if (sh == null) "إجازة" else "وردية ${sh.name} (${fmt(sh.hour, sh.minute)})"
    }
    val trig = remember(d) { Sched.triggers(d, now, 14) }
    val pt = remember(d) { Prayer.times(d.prayer, today) }
    val f = DateTimeFormatter.ofPattern(if (d.use24) "EEE d/M - HH:mm" else "EEE d/M - h:mm a", Locale.forLanguageTag("ar"))
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (d.group == "") Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("اختار جروبك من جدول الورادي 2026 عشان الجدول والمنبهات يتظبطوا لوحدهم.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { grp = true }) { Text("اختار الجروب") }
                    TextButton(onClick = { up(d.copy(group = "custom")) }) { Text("مش دلوقتي") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("النهارده" + if (d.group in Groups.list.map { it.first }) " - جروب ${d.group}" else "", style = MaterialTheme.typography.labelLarge)
                Text(lab(today), style = MaterialTheme.typography.headlineSmall)
                Text("بكرة: ${lab(today.plusDays(1))}")
            }
        }
        Text("المنبهات الجاية", style = MaterialTheme.typography.titleMedium)
        if (trig.isEmpty()) Text("مفيش منبهات مفعّلة. ضيف منبه من تبويب المنبهات.")
        (if (all) trig else trig.take(5)).forEach { t ->
            val sk = t.key in d.skipped
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.alarm.label + if (sk) " (متخطّى)" else "", style = MaterialTheme.typography.titleSmall)
                        Text(t.at.format(f))
                    }
                    TextButton(onClick = { up(d.copy(skipped = if (sk) d.skipped - t.key else d.skipped + t.key)) }) {
                        Text(if (sk) "إلغاء التخطي" else "تخطي")
                    }
                }
            }
        }
        if (trig.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "عرض أقل" else "عرض الكل (${trig.size})") }
        Text("مواقيت الصلاة - ${d.prayer.city.name}", style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Prayer.names.forEach { n ->
                    Row(Modifier.fillMaxWidth()) { Text(Prayer.ar[n]!!, Modifier.weight(1f)); Text(pt[n]?.let { fmt(it.hour, it.minute) } ?: "--") }
                }
            }
        }
    }
    if (grp) GroupDialog("", { g, withAlarms ->
        val nd = Groups.apply(d, g)
        up(if (withAlarms) nd.copy(alarms = nd.alarms + Groups.templateAlarms()) else nd); grp = false
    }, { grp = false })
}

// ---------------- المنبهات ----------------
fun describe(a: AlarmItem, d: AppData): String {
    val off = if (a.offset < 0) "قبل ${-a.offset} د" else if (a.offset > 0) "بعد ${a.offset} د" else "عند"
    val what = when (a.kind) {
        "FIXED" -> fmt(a.hour, a.minute)
        "SHIFT_START" -> "$off بداية الوردية"
        "SHIFT_END" -> "$off نهاية الوردية"
        else -> "$off ${Prayer.ar[a.prayer]}"
    }
    val sh = if (a.shifts.isEmpty()) "كل الورادي" else a.shifts.joinToString("، ") { shiftName(d, it) }
    val names = mapOf(6 to "سبت", 7 to "أحد", 1 to "اثنين", 2 to "ثلاثاء", 3 to "أربعاء", 4 to "خميس", 5 to "جمعة")
    val dd = if (a.days.isEmpty()) "" else " • " + a.days.joinToString("، ") { names[it] ?: "" }
    return "$what • $sh$dd"
}

@Composable fun AlarmsScreen(d: AppData, up: (AppData) -> Unit) {
    var edit by remember { mutableStateOf<AlarmItem?>(null) }
    var isNew by remember { mutableStateOf(false) }
    var onlyOn by remember { mutableStateOf(false) }
    val list = if (onlyOn) d.alarms.filter { it.enabled } else d.alarms
    Box(Modifier.fillMaxSize()) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Ch("عرض الكل (${d.alarms.size})", !onlyOn) { onlyOn = false }
                Ch("المفعّل بس (${d.alarms.count { it.enabled }})", onlyOn) { onlyOn = true }
            }
            LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { a ->
                    Card(Modifier.fillMaxWidth().clickable { edit = a; isNew = false }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.label, style = MaterialTheme.typography.titleMedium)
                                Text(describe(a, d), style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = a.enabled, onCheckedChange = { c ->
                                up(d.copy(alarms = d.alarms.map { if (it.id == a.id) it.copy(enabled = c) else it }))
                            })
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { edit = AlarmItem(UUID.randomUUID().toString(), "منبه جديد"); isNew = true },
            modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)
        ) { Text("+", fontSize = 28.sp) }
    }
    edit?.let { e ->
        AlarmEditor(e, d, isNew,
            onSave = { n -> up(d.copy(alarms = if (isNew) d.alarms + n else d.alarms.map { if (it.id == n.id) n else it })); edit = null },
            onDelete = { up(d.copy(alarms = d.alarms.filter { it.id != e.id })); edit = null },
            onClose = { edit = null })
    }
}

@Composable fun AlarmEditor(init: AlarmItem, d: AppData, isNew: Boolean, onSave: (AlarmItem) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var a by remember { mutableStateOf(init) }
    var before by remember { mutableStateOf(init.offset <= 0) }
    var tick by remember { mutableStateOf(0) }
    val players = remember { mutableListOf<MediaPlayer>() }
    DisposableEffect(Unit) { onDispose { players.forEach { try { it.release() } catch (e: Exception) { } }; players.clear() } }
    fun preview(id: String) {
        players.forEach { try { it.release() } catch (e: Exception) { } }
        players.clear()
        val rid = ctx.resources.getIdentifier(Sounds.res(id), "raw", ctx.packageName)
        if (rid != 0) MediaPlayer.create(ctx, rid)?.let { m ->
            players += m; m.start()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ try { m.release() } catch (e: Exception) { }; players.remove(m) }, 3500)
        }
    }
    val ring = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val u = r.data?.let { IntentCompat.getParcelableExtra(it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java) }
        if (u != null) a = a.copy(sound = u.toString())
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            try { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
            a = a.copy(sound = u.toString())
        }
    }
    val dayNames = listOf("سبت" to 6, "أحد" to 7, "اثنين" to 1, "ثلاثاء" to 2, "أربعاء" to 3, "خميس" to 4, "جمعة" to 5)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(a.label, { a = a.copy(label = it) }, label = { Text("اسم المنبه") }, modifier = Modifier.fillMaxWidth())
                Text("نوع المنبه", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("FIXED" to "وقت ثابت", "SHIFT_START" to "بداية الوردية", "SHIFT_END" to "نهاية الوردية", "PRAYER" to "صلاة").forEach { (k, t) ->
                        Ch(t, a.kind == k) { a = a.copy(kind = k) }
                    }
                }
                if (a.kind == "PRAYER") FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Prayer.names.forEach { Ch(Prayer.ar[it]!!, a.prayer == it) { a = a.copy(prayer = it) } }
                }
                if (a.kind == "FIXED") TimeBtn(a.hour, a.minute, "الوقت:") { h, m -> a = a.copy(hour = h, minute = m) }
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ch("قبل", before) { before = true; a = a.copy(offset = -abs(a.offset)) }
                    Ch("بعد", !before) { before = false; a = a.copy(offset = abs(a.offset)) }
                    NumField("دقيقة", abs(a.offset), Modifier.width(120.dp)) { v -> a = a.copy(offset = if (before) -v else v) }
                }
                Text("يشتغل في (من غير اختيار = كل الورادي والإجازات)", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    d.shifts.forEach { s -> Ch("وردية ${s.name}", s.id in a.shifts) { a = a.copy(shifts = a.shifts.toggle(s.id)) } }
                    Ch("إجازة", "OFF" in a.shifts) { a = a.copy(shifts = a.shifts.toggle("OFF")) }
                }
                Text("الأيام (من غير اختيار = كل الأيام)", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    dayNames.forEach { (n, v) -> Ch(n, v in a.days) { a = a.copy(days = a.days.toggle(v)) } }
                }
                Text("الصوت: " + Sounds.label(a.sound), style = MaterialTheme.typography.titleSmall)
                Text("عادي (اضغط تسمع):")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Sounds.normal.forEach { (id, n) -> Ch(n, a.sound == id) { a = a.copy(sound = id); preview(id) } }
                    Ch("🔀 عشوائي", a.sound == "rnd_n") { a = a.copy(sound = "rnd_n") }
                }
                Text("Loud:")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Sounds.loud.forEach { (id, n) -> Ch(n, a.sound == id) { a = a.copy(sound = id); preview(id) } }
                    Ch("🔀 عشوائي", a.sound == "rnd_l") { a = a.copy(sound = "rnd_l") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Ch("🔀 عشوائي من الكل", a.sound == "rnd_all") { a = a.copy(sound = "rnd_all") }
                    Ch("نغمة من الموبايل", false) {
                        ring.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false))
                    }
                    Ch("ملف صوتي", false) { file.launch(arrayOf("audio/*")) }
                }
                Text("مستوى الصوت ${a.volume}%")
                Slider(value = a.volume / 100f, onValueChange = { a = a.copy(volume = (it * 100).roundToInt()) })
                NumField("مدة الغفوة بالدقايق (0 = من غير غفوة)", a.snooze, Modifier.fillMaxWidth()) { a = a.copy(snooze = it) }
                SwitchRow("اهتزاز", a.vibrate) { a = a.copy(vibrate = it) }
                SwitchRow("الصوت يعلى تدريجياً", a.gradual) { a = a.copy(gradual = it) }
                SwitchRow("مسألة حسابية عشان توقفه", a.math) { a = a.copy(math = it) }
                if (a.math) {
                    Text("نوع المسائل", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ADD" to "جمع وطرح", "MUL" to "ضرب", "MIX" to "مختلط").forEach { (k, t) -> Ch(t, a.mathType == k) { a = a.copy(mathType = k) } }
                    }
                    Text("الصعوبة", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("سهل", "متوسط", "صعب", "صعب جداً").forEachIndexed { i, t -> Ch(t, a.mathLevel == i + 1) { a = a.copy(mathLevel = i + 1) } }
                    }
                    Text("عدد المسائل", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 3, 5).forEach { n -> Ch("$n", a.mathCount == n) { a = a.copy(mathCount = n) } }
                    }
                    val sample = remember(a.mathType, a.mathLevel, tick) { MathQ.gen(a.mathType, a.mathLevel).first }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("مثال: $sample", Modifier.weight(1f))
                        TextButton(onClick = { tick++ }) { Text("مثال تاني") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSave(a) }) { Text("حفظ") }
                    OutlinedButton(onClick = {
                        ContextCompat.startForegroundService(ctx, Intent(ctx, RingService::class.java).putExtra("json", Store.enc(a)))
                    }) { Text("تجربة") }
                    if (!isNew) TextButton(onClick = onDelete) { Text("حذف") }
                    TextButton(onClick = onClose) { Text("إلغاء") }
                }
            }
        }
    }
}

// ---------------- التقويم ----------------
fun loadEvents(ctx: Context, ym: YearMonth): Map<LocalDate, List<Pair<String, Boolean>>> {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyMap()
    val zone = ZoneId.systemDefault()
    val b = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() - 86_400_000L
    val e = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() + 86_400_000L
    val out = HashMap<LocalDate, MutableList<Pair<String, Boolean>>>()
    val holIds = HashSet<Long>()
    try {
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(1) ?: ""
                if (n.contains("holiday", true) || n.contains("عطل") || n.contains("إجاز") || n.contains("رسمي")) holIds += c.getLong(0)
            }
        }
    } catch (e: Exception) { }
    try {
        val proj = arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_ID
        )
        CalendarContract.Instances.query(ctx.contentResolver, proj, b, e)?.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0) ?: continue
                val bg = c.getLong(1); val en = c.getLong(2); val allDay = c.getInt(3) == 1
                val hol = c.getLong(4) in holIds
                val z: ZoneId = if (allDay) ZoneOffset.UTC else zone
                var day = Instant.ofEpochMilli(bg).atZone(z).toLocalDate()
                val last = Instant.ofEpochMilli(maxOf(bg, en - 1)).atZone(z).toLocalDate()
                var n = 0
                while (!day.isAfter(last) && n++ < 14) {
                    if (day.year == ym.year && day.monthValue == ym.monthValue) out.getOrPut(day) { mutableListOf() } += (title to hol)
                    day = day.plusDays(1)
                }
            }
        }
    } catch (e: Exception) { }
    return out
}

@Composable fun CalScreen(d: AppData, up: (AppData) -> Unit) {
    val ctx = LocalContext.current
    var ym by remember { mutableStateOf(YearMonth.now()) }
    var pick by remember { mutableStateOf<LocalDate?>(null) }
    var perm by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) }
    val askPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { perm = it }
    val insts = remember(d, ym) { Sched.instances(d, ym.atEndOfMonth()) }
    val events = remember(ym, perm) { if (perm) loadEvents(ctx, ym) else emptyMap() }
    val pal = listOf(Color(0xFFFFB74D), Color(0xFF64B5F6), Color(0xFF9575CD), Color(0xFF81C784), Color(0xFFF06292), Color(0xFF4DB6AC))
    val today = LocalDate.now()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { ym = ym.minusMonths(1) }) { Text("›", fontSize = 24.sp) }
            Text("${ym.month.getDisplayName(DTextStyle.FULL, Locale.forLanguageTag("ar"))} ${ym.year}", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { ym = ym.plusMonths(1) }) { Text("‹", fontSize = 24.sp) }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("سبت", "أحد", "اثنين", "ثلاثاء", "أربعاء", "خميس", "جمعة").forEach {
                Text(it, Modifier.weight(1f), fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
        val lead = (ym.atDay(1).dayOfWeek.value + 1) % 7
        val cells: List<LocalDate?> = List(lead) { null } + (1..ym.lengthOfMonth()).map { ym.atDay(it) }
        cells.chunked(7).forEach { w ->
            Row(Modifier.fillMaxWidth()) {
                for (i in 0 until 7) {
                    val dt = w.getOrNull(i)
                    val st = if (dt != null) Sched.status(insts, dt) else "OFF"
                    val idx = d.shifts.indexOfFirst { it.id == st }
                    val ev = if (dt != null) events[dt] else null
                    val hol = ev?.any { it.second } == true
                    val col = if (dt == null) Color.Transparent else if (idx < 0) Color.Gray.copy(alpha = 0.25f) else pal[idx % pal.size].copy(alpha = 0.55f)
                    var m = Modifier.weight(1f).height(60.dp).padding(2.dp).background(col)
                    if (dt == today) m = m.border(2.dp, MaterialTheme.colorScheme.primary)
                    Box(m.clickable(enabled = dt != null) { pick = dt }, contentAlignment = Alignment.Center) {
                        if (dt != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${dt.dayOfMonth}", fontSize = 13.sp, color = if (hol) Color(0xFFD32F2F) else Color.Unspecified)
                            Text(shiftName(d, st) + if (dt.toString() in d.overrides) "*" else "", fontSize = 11.sp)
                            if (ev != null) Text(if (hol) "🎉" else "•", fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (!perm) OutlinedButton(onClick = { askPerm.launch(Manifest.permission.READ_CALENDAR) }) { Text("اربط تقويم التلفون (الإجازات الرسمية والمواعيد)") }
        else Text("🎉 = إجازة رسمية من تقويم التلفون، • = مواعيد. فعّل تقويم \"Holidays in Egypt\" من Google Calendar عشان تظهر الإجازات.", style = MaterialTheme.typography.bodySmall)
        Text("اضغط على أي يوم تشوف مواعيده وتغيّر وردية اليوم ده. النجمة * = يوم معدّل.", style = MaterialTheme.typography.bodySmall)
    }
    pick?.let { dt ->
        AlertDialog(onDismissRequest = { pick = null }, confirmButton = {}, title = { Text("$dt") }, text = {
            Column {
                events[dt]?.forEach { Text((if (it.second) "🎉 " else "• ") + it.first) }
                d.shifts.forEach { s ->
                    TextButton(onClick = { up(d.copy(overrides = d.overrides + (dt.toString() to s.id))); pick = null }) { Text("وردية ${s.name}") }
                }
                TextButton(onClick = { up(d.copy(overrides = d.overrides + (dt.toString() to "OFF"))); pick = null }) { Text("إجازة") }
                if (dt.toString() in d.overrides) TextButton(onClick = { up(d.copy(overrides = d.overrides - dt.toString())); pick = null }) { Text("رجّع للجدول الأصلي") }
            }
        })
    }
}

// ---------------- الإعدادات ----------------
@Composable fun SettingsScreen(d: AppData, up: (AppData) -> Unit) {
    val ctx = LocalContext.current
    val c = d.cycle
    val p = d.prayer
    var menu by remember { mutableStateOf(false) }
    var grp by remember { mutableStateOf(false) }
    var sync by remember { mutableStateOf(Store.syncUri(ctx)) }
    var nm by remember(p.city) { mutableStateOf(p.city.name) }
    var la by remember(p.city) { mutableStateOf(p.city.lat.toString()) }
    var lo by remember(p.city) { mutableStateOf(p.city.lng.toString()) }
    var zn by remember(p.city) { mutableStateOf(p.city.zone) }
    fun toast(t: String) = Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show()
    fun readFile(u: Uri): String = ctx.contentResolver.openInputStream(u)?.bufferedReader()?.readText() ?: ""
    val exportL = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) try { ctx.contentResolver.openOutputStream(u, "wt")?.use { it.write(Store.export(d).toByteArray()) }; toast("اتحفظت النسخة") } catch (e: Exception) { toast("فشل الحفظ") }
    }
    val importL = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) try { up(Store.imp(readFile(u))); toast("اتسترجعت") } catch (e: Exception) { toast("الملف مش نسخة صالحة") }
    }
    val syncL = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u != null) {
            try { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { }
            Store.setSyncUri(ctx, u.toString()); sync = u.toString(); Store.writeSync(ctx, Store.export(d)); toast("النسخة التلقائية اشتغلت")
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Sec("جروبك") {
            Text("الجروب الحالي: " + (Groups.list.firstOrNull { it.first == d.group }?.let { "جروب ${it.first}" } ?: "مخصص"))
            Button(onClick = { grp = true }) { Text("اختيار / تغيير الجروب") }
        }
        Sec("عام") {
            SwitchRow("نظام 24 ساعة (لو مقفول يبقى 12 ساعة)", d.use24) { up(d.copy(use24 = it)) }
            SwitchRow("إشعار دايم بالصلاة والمنبه الجاي", d.statusNotif) { up(d.copy(statusNotif = it)) }
        }
        Sec("دورة الشغل") {
            NumField("أيام الشغل ورا بعض", c.workDays, Modifier.fillMaxWidth()) { up(d.copy(cycle = c.copy(workDays = it))) }
            NumField("عدد ورادي الإجازة", c.offShifts, Modifier.fillMaxWidth()) { up(d.copy(cycle = c.copy(offShifts = it))) }
            NumField("ساعات الوردية", c.shiftHours, Modifier.fillMaxWidth()) { up(d.copy(cycle = c.copy(shiftHours = it))) }
            NumField("الورادي اللي بتبدأ قبل الساعة (دي) بتتحسب على اليوم اللي قبلها", c.nightCutoff, Modifier.fillMaxWidth()) { up(d.copy(cycle = c.copy(nightCutoff = it))) }
            DateBtn("أول يوم شغل في دورة", LocalDate.parse(c.anchorDate)) { up(d.copy(cycle = c.copy(anchorDate = it.toString()))) }
            Text("الوردية اللي بدأت بيها في اليوم ده:")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                c.order.forEachIndexed { i, id -> Ch("${shiftName(d, id)} (${i + 1})", c.anchorIndex == i) { up(d.copy(cycle = c.copy(anchorIndex = i))) } }
            }
            Text("ترتيب الورادي (بعد كل إجازة بتنتقل للّي بعدها):")
            c.order.forEachIndexed { i, id ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}. ${shiftName(d, id)}", Modifier.weight(1f))
                    TextButton(onClick = { if (i > 0) up(d.copy(cycle = c.copy(order = c.order.toMutableList().also { Collections.swap(it, i, i - 1) }))) }) { Text("↑") }
                    TextButton(onClick = { if (i < c.order.size - 1) up(d.copy(cycle = c.copy(order = c.order.toMutableList().also { Collections.swap(it, i, i + 1) }))) }) { Text("↓") }
                    TextButton(onClick = { up(d.copy(cycle = c.copy(order = c.order.filterIndexed { j, _ -> j != i }))) }) { Text("✕") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                d.shifts.forEach { s -> AssistChip(onClick = { up(d.copy(cycle = c.copy(order = c.order + s.id))) }, label = { Text("+ ${s.name}") }) }
            }
        }
        Sec("الورادي") {
            d.shifts.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(s.name, { n -> up(d.copy(shifts = d.shifts.map { if (it.id == s.id) it.copy(name = n) else it })) },
                        Modifier.weight(1f), singleLine = true)
                    TimeBtn(s.hour, s.minute) { h, m -> up(d.copy(shifts = d.shifts.map { if (it.id == s.id) it.copy(hour = h, minute = m) else it })) }
                    TextButton(onClick = {
                        up(d.copy(
                            shifts = d.shifts.filter { it.id != s.id },
                            cycle = c.copy(order = c.order.filter { it != s.id }, anchorIndex = 0),
                            alarms = d.alarms.map { it.copy(shifts = it.shifts.filter { x -> x != s.id }) }
                        ))
                    }) { Text("✕") }
                }
            }
            Button(onClick = { up(d.copy(shifts = d.shifts + Shift(UUID.randomUUID().toString(), "وردية جديدة", 8))) }) { Text("+ وردية جديدة") }
        }
        Sec("مواقيت الصلاة") {
            Text("المدينة الحالية: ${p.city.name}")
            Box {
                Button(onClick = { menu = true }) { Text("اختيار مدينة جاهزة") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    cities.forEach { ct -> DropdownMenuItem(text = { Text(ct.name) }, onClick = { up(d.copy(prayer = p.copy(city = ct))); menu = false }) }
                }
            }
            Text("أو مدينة تانية (إحداثيات + المنطقة الزمنية):")
            OutlinedTextField(nm, { nm = it }, label = { Text("الاسم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(la, { la = it }, label = { Text("خط العرض") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(lo, { lo = it }, label = { Text("خط الطول") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            OutlinedTextField(zn, { zn = it }, label = { Text("المنطقة الزمنية مثل Africa/Cairo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val a = la.toDoubleOrNull(); val b = lo.toDoubleOrNull()
                val okZ = try { ZoneId.of(zn); true } catch (e: Exception) { false }
                if (a != null && b != null && okZ) up(d.copy(prayer = p.copy(city = City(nm, a, b, zn)))) else toast("بيانات غلط")
            }) { Text("تطبيق") }
            Text("طريقة الحساب:")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Prayer.methods.forEach { (k, m) -> Ch(m.ar, p.method == k) { up(d.copy(prayer = p.copy(method = k))) } }
            }
            Text("تعديل بالدقايق لكل صلاة (لو عايز تطابق مواقيت جامعك):")
            Prayer.names.forEach { n ->
                val v = p.adj[n] ?: 0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Prayer.ar[n]!!, Modifier.weight(1f))
                    TextButton(onClick = { up(d.copy(prayer = p.copy(adj = p.adj + (n to v - 1)))) }) { Text("−") }
                    Text("$v د")
                    TextButton(onClick = { up(d.copy(prayer = p.copy(adj = p.adj + (n to v + 1)))) }) { Text("+") }
                }
            }
        }
        Sec("أذونات النظام (مهمة عشان المنبه يرن)") {
            OutlinedButton(onClick = { ctx.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }) { Text("الإشعارات") }
            OutlinedButton(onClick = { ctx.open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }) { Text("استثناء من توفير البطارية") }
            if (Build.VERSION.SDK_INT >= 34) OutlinedButton(onClick = {
                ctx.open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
            }) { Text("عرض المنبه بملء الشاشة") }
            if (Build.VERSION.SDK_INT >= 31) OutlinedButton(onClick = {
                ctx.open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
            }) { Text("المنبهات والتذكيرات الدقيقة") }
        }
        Sec("نسخة احتياطية") {
            Text("النسخة بتشمل كل حاجة: الدورة والورادي والصلاة والمنبهات والتعديلات. وبتتفتح حتى لو جاية من إصدار أقدم.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exportL.launch("shifty-alarms-backup.json") }) { Text("حفظ نسخة في ملف") }
                OutlinedButton(onClick = { importL.launch(arrayOf("application/json", "text/*", "*/*")) }) { Text("استرجاع من ملف") }
            }
            Text("نسخة تلقائية: " + if (sync != null) "شغالة (بتتحدث مع كل تعديل)" else "مقفولة", style = MaterialTheme.typography.titleSmall)
            Text("اختار مكان الملف مرة واحدة (في التلفون أو على Google Drive) وبعدها بيتحدث لوحده.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { syncL.launch("shifty-alarms-sync.json") }) { Text(if (sync != null) "غيّر مكان الملف" else "تفعيل") }
                if (sync != null) TextButton(onClick = { Store.setSyncUri(ctx, null); sync = null }) { Text("إيقاف") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("shifty", Store.export(d)))
                    toast("اتنسخت في الحافظة")
                }) { Text("نسخ كنص") }
                TextButton(onClick = {
                    try {
                        val s = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                        up(Store.imp(s)); toast("اتسترجعت")
                    } catch (e: Exception) { toast("الحافظة مفيهاش إعدادات صالحة") }
                }) { Text("لصق من الحافظة") }
            }
        }
    }
    if (grp) GroupDialog(d.group, { g, withAlarms ->
        val nd = Groups.apply(d, g)
        up(if (withAlarms) nd.copy(alarms = nd.alarms + Groups.templateAlarms()) else nd); grp = false
    }, { grp = false })
}
