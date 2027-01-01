package app.centinela

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.*
import android.media.*
import android.os.*
import kotlin.math.PI
import kotlin.math.sin

class Monitor : Service(), LocationListener {
    companion object {
        var running = false
        var level = 0f
        var baseline = 0f
        var samples = 0
        var interrupted = false
        var sounding = false
        var counts = "Sin datos"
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

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            val all = (0 until s.satelliteCount).filter { s.getCn0DbHz(it) > 0 }
            // Media de los 4 satélites más fuertes
            latest = all.map { s.getCn0DbHz(it) }.sortedDescending().take(4).let { t ->
                if (t.isEmpty()) 0f else t.sum() / 4
            }
            fun n(type: Int) = all.count { s.getConstellationType(it) == type }
            counts = "GPS ${n(GnssStatus.CONSTELLATION_GPS)}   GLONASS ${n(GnssStatus.CONSTELLATION_GLONASS)}\n" +
                "Galileo ${n(GnssStatus.CONSTELLATION_GALILEO)}   BeiDou ${n(GnssStatus.CONSTELLATION_BEIDOU)}"
            lastData = SystemClock.elapsedRealtime()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            level = if (SystemClock.elapsedRealtime() - lastData < 5000) latest else 0f
            history.addLast(level)
            if (history.size > 120) history.removeFirst()
            val ready = samples >= 60
            val drop = ready && level < baseline - 10f
            if (drop) { bad++; good = 0 } else { good++; bad = 0 }
            if (!ready && level > 25f) {
                baseline = (baseline * samples + level) / (samples + 1); samples++
            } else if (ready && level > baseline - 5f) {
                baseline = baseline * 0.99f + level * 0.01f
            }
            if (bad >= 15) interrupted = true
            if (good >= 10) { interrupted = false; silenced = false }
            val armed = getSharedPreferences("c", MODE_PRIVATE).getBoolean("armed", false)
            if (interrupted && armed && !silenced) startSiren() else if (sounding && interrupted) stopSiren()
            if (!interrupted && sounding) stopSiren()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("m", "Monitorización", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "m").setSmallIcon(R.drawable.icono)
            .setContentTitle("Centinela está vigilando la señal").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Silenciar",
                PendingIntent.getService(this, 1, Intent(this, Monitor::class.java).setAction("silence"),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(1, note)
            lm = getSystemService(LocationManager::class.java)
            lm.registerGnssStatusCallback(gnss, handler)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        } catch (e: Exception) { stopSelf(); return }
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "centinela:m").apply { acquire() }
        samples = 0; baseline = 0f; interrupted = false; history.clear(); running = true
        handler.post(tick)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "silence") { silenced = true; stopSiren() }
        return START_STICKY
    }

    private fun startSiren() {
        if (sounding) return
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

    private fun stopSiren() { siren?.release(); siren = null; sounding = false }

    override fun onLocationChanged(l: Location) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}
    @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onBind(i: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (::lm.isInitialized) { lm.unregisterGnssStatusCallback(gnss); lm.removeUpdates(this) }
        wake?.release(); stopSiren(); running = false
        super.onDestroy()
    }
}
