package com.shifty.alarms

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.ZoneId

object Scheduler {
    private fun pi(c: Context, code: Int, id: String?, key: String?, json: String? = null): PendingIntent {
        val i = Intent(c, AlarmReceiver::class.java).putExtra("id", id).putExtra("key", key).putExtra("json", json)
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun exact(am: AlarmManager, at: Long, p: PendingIntent) {
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
    }

    fun reschedule(c: Context) {
        val d = Store.load(c)
        Fmt.use24 = d.use24
        val am = c.getSystemService(AlarmManager::class.java)
        val now = LocalDateTime.now()
        val all = Sched.triggers(d, now.minusMinutes(2))
        val next = all.firstOrNull { it.key !in d.fired && it.key !in d.skipped }
        if (next == null) am.cancel(pi(c, 0, null, null))
        else {
            val show = PendingIntent.getActivity(c, 9, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(ms(next.at), show), pi(c, 0, next.alarm.id, next.key))
        }
        // إشعار الصلاة/المنبه الجاي + تحديثه في وقت الحدث
        val np = StatusNotif.nextPrayer(d, now)
        val shown = all.firstOrNull { !it.at.isBefore(now) && it.key !in d.skipped }
        StatusNotif.update(c, d, shown, np)
        val ev = listOfNotNull(np?.second, shown?.at).minByOrNull { ms(it) }
        if (d.statusNotif && ev != null) exact(am, ms(ev) + 2000, pi(c, 2, null, null)) else am.cancel(pi(c, 2, null, null))
    }

    fun snooze(c: Context, a: AlarmItem) {
        val am = c.getSystemService(AlarmManager::class.java)
        val at = System.currentTimeMillis() + a.snooze.coerceAtLeast(1) * 60_000L
        val show = PendingIntent.getActivity(c, 9, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi(c, 1, a.id, "snooze", Store.enc(a)))
    }
}

object StatusNotif {
    fun nextPrayer(d: AppData, now: LocalDateTime): Pair<String, LocalDateTime>? {
        for (k in 0..1) {
            val date = now.toLocalDate().plusDays(k.toLong())
            val t = try { Prayer.times(d.prayer, date) } catch (e: Exception) { emptyMap() }
            for (n in listOf("FAJR", "DHUHR", "ASR", "MAGHRIB", "ISHA")) {
                val tm = t[n] ?: continue
                val dt = date.atTime(tm)
                if (dt.isAfter(now)) return n to dt
            }
        }
        return null
    }

    fun update(c: Context, d: AppData, alarm: Trig?, np: Pair<String, LocalDateTime>?) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!d.statusNotif) { nm.cancel(2); return }
        nm.createNotificationChannel(NotificationChannel("status", "الصلاة والمنبه الجاي", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(c, 8, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(c, "status")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
        if (np != null) {
            b.setContentTitle("الصلاة الجاية: ${Prayer.ar[np.first]} ${fmt(np.second.hour, np.second.minute)}")
            b.setWhen(np.second.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        } else b.setContentTitle("Shifty Alarms")
        val day = alarm?.let { if (it.at.toLocalDate() == LocalDateTime.now().toLocalDate()) "النهارده" else "بكرة أو بعد" }
        b.setContentText(if (alarm == null) "مفيش منبه جاي" else "المنبه الجاي: ${alarm.alarm.label} - $day ${fmt(alarm.at.hour, alarm.at.minute)}")
        nm.notify(2, b.build())
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id")
        val key = i.getStringExtra("key") ?: ""
        if (id != null) {
            val d = Store.load(c)
            if (key != "snooze") Store.save(c, d.copy(fired = (d.fired + key).takeLast(40)))
            c.startForegroundService(
                Intent(c, RingService::class.java).putExtra("id", id).putExtra("json", i.getStringExtra("json"))
            )
        }
        Scheduler.reschedule(c)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Scheduler.reschedule(c) }
}

class RingService : Service() {
    private var mp: MediaPlayer? = null
    private var vib: Vibrator? = null
    private var cur: AlarmItem? = null
    private var vol = 1f
    private val h = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "STOP" -> { stopAll(); return START_NOT_STICKY }
            "SNOOZE" -> { cur?.let { Scheduler.snooze(this, it) }; stopAll(); return START_NOT_STICKY }
        }
        val json = i?.getStringExtra("json")
        val a: AlarmItem? = if (json != null) Store.dec(json)
        else Store.load(this).alarms.firstOrNull { it.id == i?.getStringExtra("id") }
        startForeground(1, notif(a ?: AlarmItem("x", "منبه")), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (a == null) { stopAll(); return START_NOT_STICKY }
        cur = a
        play(a)
        return START_NOT_STICKY
    }

    private fun notif(a: AlarmItem): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ring", "المنبهات", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false)
        })
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val act = PendingIntent.getActivity(
            this, 1, Intent(this, RingActivity::class.java).putExtra("json", Store.enc(a)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fl
        )
        fun svc(code: Int, action: String) = PendingIntent.getService(this, code, Intent(this, RingService::class.java).setAction(action), fl)
        val b = Notification.Builder(this, "ring")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(a.label).setContentText("منبه")
            .setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(act, true).setContentIntent(act).setOngoing(true)
        if (!a.math) {
            b.addAction(Notification.Action.Builder(0, "إيقاف", svc(2, "STOP")).build())
            if (a.snooze > 0) b.addAction(Notification.Action.Builder(0, "غفوة", svc(3, "SNOOZE")).build())
        }
        return b.build()
    }

    private fun uriFor(id: String): Uri {
        val rid = resources.getIdentifier(Sounds.res(id), "raw", packageName)
        return if (rid != 0) Uri.parse("android.resource://$packageName/$rid") else Uri.parse(id)
    }

    private fun make(u: Uri): MediaPlayer = MediaPlayer().apply {
        setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        )
        setDataSource(this@RingService, u)
        isLooping = true
        prepare()
    }

    private fun release() {
        h.removeCallbacksAndMessages(null)
        mp?.let { try { it.stop() } catch (e: Exception) { }; it.release() }
        mp = null
        vib?.cancel()
    }

    private fun play(a: AlarmItem) {
        release()
        val am = getSystemService(AudioManager::class.java)
        val mx = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        am.setStreamVolume(AudioManager.STREAM_ALARM, (mx * a.volume / 100).coerceAtLeast(1), 0)
        val sid = Sounds.pickRandom(a.sound)
        mp = try { make(uriFor(sid)) } catch (e: Exception) {
            try { make(uriFor("normal")) } catch (e2: Exception) { null }
        }
        mp?.let {
            vol = if (a.gradual) 0.05f else 1f
            it.setVolume(vol, vol)
            it.start()
        }
        if (a.gradual) h.postDelayed(object : Runnable {
            override fun run() {
                vol = (vol + 0.05f).coerceAtMost(1f)
                mp?.setVolume(vol, vol)
                if (vol < 1f) h.postDelayed(this, 1500)
            }
        }, 1500)
        if (a.vibrate) {
            vib = getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0))
        }
        h.postDelayed({ stopAll() }, 5 * 60_000L)
    }

    private fun stopAll() {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { release(); super.onDestroy() }
}

class RingActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val json = intent.getStringExtra("json")
        if (json == null) { finish(); return }
        val a = Store.dec(json)
        Fmt.use24 = Store.load(this).use24
        fun act(action: String) {
            startService(Intent(this, RingService::class.java).setAction(action))
            finish()
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.fillMaxSize().padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val now = java.time.LocalTime.now()
                            Text(fmt(now.hour, now.minute), fontSize = 64.sp)
                            Text(a.label, style = MaterialTheme.typography.headlineMedium)
                            if (a.math) {
                                val total = a.mathCount.coerceIn(1, 10)
                                var n by remember { mutableStateOf(0) }
                                var q by remember { mutableStateOf(MathQ.gen(a.mathType, a.mathLevel)) }
                                var ans by remember { mutableStateOf("") }
                                var wrong by remember { mutableStateOf(false) }
                                Text("حل المسألة عشان توقف المنبه (${n + 1} من $total)", style = MaterialTheme.typography.titleMedium)
                                Text("${q.first} = ؟", fontSize = 40.sp)
                                OutlinedTextField(
                                    ans, { ans = it.filter(Char::isDigit); wrong = false }, singleLine = true, isError = wrong,
                                    label = { Text(if (wrong) "غلط، جرب تاني" else "الإجابة") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                Button(onClick = {
                                    if (ans.toIntOrNull() == q.second) {
                                        if (n + 1 >= total) act("STOP")
                                        else { n++; q = MathQ.gen(a.mathType, a.mathLevel); ans = "" }
                                    } else { wrong = true; ans = "" }
                                }, modifier = Modifier.fillMaxWidth()) { Text("تأكيد", fontSize = 22.sp) }
                            } else {
                                if (a.snooze > 0) OutlinedButton(onClick = { act("SNOOZE") }, modifier = Modifier.fillMaxWidth()) {
                                    Text("غفوة ${a.snooze} دقيقة", fontSize = 20.sp)
                                }
                                Button(onClick = { act("STOP") }, modifier = Modifier.fillMaxWidth()) { Text("إيقاف", fontSize = 22.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}
