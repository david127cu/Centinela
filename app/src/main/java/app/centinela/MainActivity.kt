package app.centinela

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.Gravity
import android.net.Uri
import android.provider.Settings
import android.os.*
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var hint: TextView
    private lateinit var dial: Dial
    private lateinit var chart: Chart
    private lateinit var toggle: TextView
    private lateinit var silence: TextView
    private val counts = mutableListOf<TextView>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val prefs = getSharedPreferences("c", MODE_PRIVATE)
        val side = dp(maxOf(20, (resources.configuration.screenWidthDp - 560) / 2))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(side, dp(20), side, dp(24)) }
        fun add(v: View, top: Int = 0, height: Int = -2, to: LinearLayout = box) =
            to.addView(v, LinearLayout.LayoutParams(-1, height).apply { topMargin = dp(top) })
        fun panel(top: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = shape(SURFACE, 24)
            setPadding(dp(20), dp(16), dp(20), dp(16)); add(this, top)
        }

        add(label("Centinela", 18f, MUTED, true))
        status = label("", 30f, INK, true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        add(status, 20)
        hint = label("", 15f, MUTED); add(hint, 4)
        dial = Dial(this); add(dial, 16, dp(240))
        silence = tappable("Silenciar alarma", CORAL, BG) {
            startService(Intent(this, Monitor::class.java).setAction("silence"))
        }
        add(silence, 8)

        panel(16).also { p ->
            add(label("Señal en los últimos 2 minutos", 15f, INK, true), to = p)
            chart = Chart(this); add(chart, 8, dp(140), p)
            add(label("La línea ámbar marca el umbral de alarma.", 13f, MUTED), 8, to = p)
        }
        panel(12).also { p ->
            add(label("Satélites recibidos", 15f, INK, true), to = p)
            val row = LinearLayout(this); add(row, 12, to = p)
            for (name in listOf("GPS", "GLONASS", "Galileo", "BeiDou")) {
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val n = label("0", 28f).apply { gravity = Gravity.CENTER }
                counts.add(n); col.addView(n)
                col.addView(label(name, 12f, MUTED).apply { gravity = Gravity.CENTER })
                row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        panel(12).also { p ->
            add(Switch(this).apply {
                text = "Alarma sonora"; textSize = 17f; setTextColor(INK); minHeight = dp(48)
                isChecked = prefs.getBoolean("armed", false)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("armed", on).apply() }
            }, to = p)
            add(tappable("Probar alarma en 15 segundos", 0xFF213644.toInt(), INK) {
                if (Monitor.running) {
                    startService(Intent(this, Monitor::class.java).setAction("test"))
                    Toast.makeText(this, "Apaga la pantalla ahora", Toast.LENGTH_LONG).show()
                } else Toast.makeText(this, "Primero inicia la vigilancia", Toast.LENGTH_SHORT).show()
            }, 8, to = p)
        }
        panel(12).also { p ->
            add(label("Que no se detenga con la pantalla apagada", 15f, INK, true), to = p)
            add(label(brandHelp(), 14f, MUTED), 6, to = p)
            fun option(s: String, action: () -> Unit) = add(tappable(s, 0xFF213644.toInt(), INK, action), 8, to = p)
            option("Abrir ajustes del teléfono") { openBrandSettings(this) }
            option("Permitir sin límite de batería") {
                if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
                    Toast.makeText(this, "Ya está permitido", Toast.LENGTH_SHORT).show()
                else startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
            if (Build.VERSION.SDK_INT >= 34 && !getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent())
                option("Permitir alarma a pantalla completa") {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                }
        }
        add(label("Un corte de señal no confirma un ataque. Puede deberse a estar bajo techo, a un fallo del teléfono o a interferencias. Sigue siempre los avisos oficiales.", 13f, MUTED), 20)

        toggle = tappable("", TEAL, BG) {
            if (Monitor.running) stopService(Intent(this, Monitor::class.java)) else start()
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(toggle, LinearLayout.LayoutParams(-1, -2).apply { setMargins(side, dp(8), side, dp(12)) })
        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { v, i ->
            v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i
        }
        setContentView(root)
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun start() {
        val need = mutableListOf<String>()
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION))
            need += listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS))
            need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isEmpty()) startForegroundService(Intent(this, Monitor::class.java))
        else requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) startForegroundService(Intent(this, Monitor::class.java))
        else status.text = "Falta permiso de ubicación precisa"
    }

    private val refresh = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 1000) }
    }

    private fun render() {
        val on = Monitor.running
        val calibrating = Monitor.samples < 60
        val (title, detail, color) = when {
            !on -> Triple("Detenido", "Inicia la vigilancia al aire libre.", MUTED)
            Monitor.blocked != null -> Triple("Sin datos", Monitor.blocked.orEmpty(), AMBER)
            Monitor.interrupted -> Triple("Señal interrumpida", "Posible alerta. Comprueba los avisos oficiales.", CORAL)
            calibrating -> Triple("Calibrando", "Quédate al exterior hasta completar el dial.", AMBER)
            else -> Triple("Señal normal", "Vigilando. Puedes apagar la pantalla.", TEAL)
        }
        if (status.text.toString() != title) status.text = title
        status.setTextColor(color); hint.text = detail
        dial.color = color
        dial.value = if (on) Monitor.level else 0f
        dial.fraction = if (!on) 0f else if (calibrating) Monitor.samples / 60f else (Monitor.level / 50f).coerceIn(0f, 1f)
        dial.caption = if (on && calibrating) "${Monitor.samples} de 60" else ""
        dial.contentDescription = "Nivel de señal ${dial.value.toInt()} decibelios hercio"
        dial.invalidate(); chart.invalidate()
        counts.forEachIndexed { i, t -> t.text = "${if (on) Monitor.sats[i] else 0}" }
        silence.visibility = if (Monitor.sounding) View.VISIBLE else View.GONE
        toggle.text = if (on) "Detener vigilancia" else "Iniciar vigilancia"
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }
}
