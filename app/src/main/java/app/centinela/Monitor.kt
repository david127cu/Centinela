package app.centinela

import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.media.*
import android.os.*
import kotlin.math.PI
import kotlin.math.sin

class Monitor : Service(), LocationListener {
    companion object {
        var running = false
        var lastTick = 0L
        var blocked: String? = null
        var level = 0f
        var baseline = 0f
        var samples = 0
        var interrupted = false
        var sounding = false
        var sats = IntArray(4)
        val history = ArrayDeque<Float>()
    }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private var wake: PowerManager.WakeLock? = null
    private var siren: AudioTrack? = null
    private var lastData = 0L
    private var latest = 0f
    private var bad = 0
    private var good = 0
    private var silenced = false
    private var testAt = 0L
    private var grace = 0L
    private var blockedFor = 0
    private var oldVolume = -1
    private var restarted = false

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            val all = (0 until s.satelliteCount).filter { s.getCn0DbHz(it) > 0 }
            // Media de los 4 satélites más fuertes
            latest = all.map { s.getCn0DbHz(it) }.sortedDescending().take(4).let { t ->
                if (t.isEmpty()) 0f else t.sum() / 4
            }
            fun n(type: Int) = all.count { s.getConstellationType(it) == type }
            sats = intArrayOf(n(GnssStatus.CONSTELLATION_GPS), n(GnssStatus.CONSTELLATION_GLONASS),
                n(GnssStatus.CONSTELLATION_GALILEO), n(GnssStatus.CONSTELLATION_BEIDOU))
            lastData = SystemClock.elapsedRealtime()
        }
    }

    private fun blockReason(): String? {
        val pm = getSystemService(PowerManager::class.java)
        return when {
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> "Falta el permiso de ubicación precisa"
            !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> "El GPS está apagado"
            Build.VERSION.SDK_INT >= 28 && pm.isPowerSaveMode && !pm.isInteractive &&
                pm.locationPowerSaveMode in listOf(1, 2, 4) -> "El ahorro de batería limita el GPS"
            else -> null
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            lastTick = now
            blocked = blockReason()
            if (blocked != null) {
                grace = now + 30_000
                bad = 0; good = 0
                if (++blockedFor == 15) alert(this@Monitor, 3, "Vigilancia sin datos", blocked!!)
            } else {
                if (blockedFor > 0) getSystemService(NotificationManager::class.java).cancel(3)
                blockedFor = 0
                if (now >= grace) detect(now)
            }
            val armed = getSharedPreferences("c", MODE_PRIVATE).getBoolean("armed", false)
            val test = testAt > 0 && now >= testAt
            if (test || (interrupted && armed && !silenced)) startSiren() else stopSiren()
            if ((now / 1000) % 60 == 0L) watchdog(this@Monitor, true)
            handler.postDelayed(this, 1000)
        }
    }

    private fun detect(now: Long) {
        level = if (now - lastData < 5000) latest else 0f
        history.addLast(level)
        if (history.size > 120) history.removeFirst()
        val ready = samples >= 60
        if (ready && level < baseline - 10f) { bad++; good = 0 } else { good++; bad = 0 }
        if (!ready && level > 25f) {
            baseline = (baseline * samples + level) / (samples + 1); samples++
        } else if (ready && level > baseline - 5f) {
            baseline = baseline * 0.99f + level * 0.01f
        }
        if (bad >= 15) interrupted = true
        if (good >= 10) { interrupted = false; silenced = false }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("m", "Monitorización", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "m").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Centinela está vigilando la señal").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Silenciar",
                PendingIntent.getService(this, 1, Intent(this, Monitor::class.java).setAction("silence"),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(1, note)
            lm = getSystemService(LocationManager::class.java)
            lm.registerGnssStatusCallback(gnss, handler)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        } catch (e: Exception) {
            restarted = true
            alert(this, 4, "Vigilancia detenida", "Toca para reanudarla")
            stopSelf(); return
        }
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "centinela:m").apply { acquire() }
        samples = 0; baseline = 0f; interrupted = false; history.clear(); running = true
        getSharedPreferences("c", MODE_PRIVATE).edit().putBoolean("wanted", true).apply()
        nm.cancel(4); blocked = null; lastTick = SystemClock.elapsedRealtime()
        watchdog(this, true)
        handler.post(tick)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i == null) { // reinicio del sistema: sin app visible no hay garantía de GPS ni audio
            restarted = true
            alert(this, 4, "Vigilancia interrumpida", "Toca para reanudarla")
            stopSelf(); return START_NOT_STICKY
        }
        if (i.action == "silence") { silenced = true; testAt = 0; stopSiren() }
        if (i.action == "test") testAt = SystemClock.elapsedRealtime() + 15_000
        return START_STICKY
    }

    private fun startSiren() {
        if (sounding) return
        val am = getSystemService(AudioManager::class.java)
        try {
            oldVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (e: SecurityException) { oldVolume = -1 }
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        alert(this, 2, if (testAt > 0) "PRUEBA de alarma" else "ALARMA: interrupción de señal", "Toca para silenciar", true)
        val rate = 22050
        val data = ShortArray(rate * 6)
        var phase = 0.0
        for (i in data.indices) {
            val t = i.toDouble() / data.size
            val f = 400 + 500 * sin(PI * t)
            phase += 2 * PI * f / rate
            data[i] = (sin(phase) * 30000).toInt().toShort()
        }
        siren = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build().apply {
                write(data, 0, data.size); setLoopPoints(0, data.size, -1); play()
            }
        sounding = true
    }

    private fun stopSiren() {
        if (!sounding) return
        siren?.release(); siren = null; sounding = false
        getSystemService(Vibrator::class.java).cancel()
        getSystemService(NotificationManager::class.java).cancel(2)
        if (oldVolume >= 0) try {
            getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0)
        } catch (e: SecurityException) {}
    }

    override fun onLocationChanged(l: Location) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}
    @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onBind(i: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (::lm.isInitialized) { lm.unregisterGnssStatusCallback(gnss); lm.removeUpdates(this) }
        wake?.let { if (it.isHeld) it.release() }; stopSiren(); running = false
        if (!restarted) {
            getSharedPreferences("c", MODE_PRIVATE).edit().putBoolean("wanted", false).apply()
            watchdog(this, false)
        }
        super.onDestroy()
    }
}
