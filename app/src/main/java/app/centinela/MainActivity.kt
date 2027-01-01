package app.centinela

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.net.Uri
import android.provider.Settings
import android.os.*
import android.view.View
import android.widget.*

class Chart(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val d = resources.displayMetrics.density
        fun y(v: Float) = height - (v / 50f).coerceIn(0f, 1f) * height
        p.style = Paint.Style.FILL; p.textSize = 11 * d
        for (v in listOf(10f, 20f, 30f, 40f)) {
            p.color = 0xFF243644.toInt(); cv.drawRect(0f, y(v), width.toFloat(), y(v) + d, p)
            p.color = 0xFF8499A8.toInt(); cv.drawText("${v.toInt()}", 0f, y(v) - 3 * d, p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d
        if (Monitor.samples >= 60) {
            p.color = 0xFFE8B45A.toInt()
            val t = y(Monitor.baseline - 10); cv.drawLine(0f, t, width.toFloat(), t, p)
        }
        p.color = 0xFF5ED3C6.toInt()
        val path = Path()
        Monitor.history.forEachIndexed { i, v ->
            val x = width * i / 119f
            if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
        }
        cv.drawPath(path, p)
    }
}

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var value: TextView
    private lateinit var sats: TextView
    private lateinit var chart: Chart
    private lateinit var toggle: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(40), dp(24), dp(24)) }
        fun text(s: String, size: Float, color: Long = 0xFFE8F0F4) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color.toInt()); setPadding(0, dp(6), 0, dp(6)); box.addView(this)
        }
        text("Centinela", 16f, 0xFF8499A8)
        status = text("Detenido", 28f)
        value = text("0 dB-Hz", 48f, 0xFF5ED3C6)
        chart = Chart(this); box.addView(chart, LinearLayout.LayoutParams(-1, dp(200)))
        text("Últimos 2 minutos. Línea ámbar: umbral de interrupción.", 13f, 0xFF8499A8)
        sats = text("Sin datos", 16f)
        val prefs = getSharedPreferences("c", MODE_PRIVATE)
        box.addView(Switch(this).apply {
            text = "Alarma sonora"; textSize = 18f; setPadding(0, dp(16), 0, dp(16))
            isChecked = prefs.getBoolean("armed", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("armed", on).apply() }
        })
        fun button(s: String, action: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { action() }; box.addView(this)
        }
        button("Silenciar esta alarma") {
            if (Monitor.running) startService(Intent(this, Monitor::class.java).setAction("silence"))
        }
        button("Permitir sin límite de batería") {
            val pm = getSystemService(PowerManager::class.java)
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Ya está permitido", Toast.LENGTH_SHORT).show()
            } else startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")))
        }
        toggle = button("Iniciar vigilancia") {
            if (Monitor.running) stopService(Intent(this, Monitor::class.java)) else start()
        }
        text("Un corte de señal no confirma un ataque. Puede deberse a estar bajo techo, a un fallo del teléfono o a interferencias sin ataque. Sigue siempre los avisos oficiales.", 13f, 0xFFE8B45A)
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF0E1A24.toInt()); addView(box) })
    }

    private fun start() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(list.toTypedArray(), 1)
        } else startForegroundService(Intent(this, Monitor::class.java))
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) start()
        else status.text = "Falta permiso de ubicación precisa"
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (Monitor.running) {
                status.text = when {
                    Monitor.interrupted -> "Interrupción detectada: posible alerta"
                    Monitor.samples < 60 -> "Calibrando ${Monitor.samples}/60, sal al exterior"
                    else -> "Señal normal"
                }
                value.text = "${Monitor.level.toInt()} dB-Hz"
                sats.text = Monitor.counts
            } else status.text = "Detenido"
            toggle.text = if (Monitor.running) "Detener vigilancia" else "Iniciar vigilancia"
            chart.invalidate()
            handler.postDelayed(this, 1000)
        }
    }
    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }
}
