package app.centinela

import android.app.*
import android.content.*
import android.media.RingtoneManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.WindowManager
import android.widget.LinearLayout
import android.view.Gravity

fun alert(c: Context, id: Int, title: String, text: String, alarm: Boolean = false) {
    val nm = c.getSystemService(NotificationManager::class.java)
    val ch = NotificationChannel(if (alarm) "alarma" else "aviso", if (alarm) "Alarma" else "Avisos",
        NotificationManager.IMPORTANCE_HIGH)
    if (alarm) ch.setSound(null, null) else ch.setSound(
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
    nm.createNotificationChannel(ch)
    val target = if (alarm) AlarmActivity::class.java else MainActivity::class.java
    val open = PendingIntent.getActivity(c, id, Intent(c, target), PendingIntent.FLAG_IMMUTABLE)
    val n = Notification.Builder(c, ch.id).setSmallIcon(R.drawable.ic_stat).setContentTitle(title)
        .setColor(TEAL).setContentText(text).setContentIntent(open).setCategory(Notification.CATEGORY_ALARM)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
    if (alarm) n.setFullScreenIntent(open, true).setOngoing(true)
    nm.notify(id, n.build())
}

/** Si el fabricante mata el proceso, esta alarma avisa a los 3 minutos. */
fun watchdog(c: Context, on: Boolean) {
    val am = c.getSystemService(AlarmManager::class.java)
    val pi = PendingIntent.getBroadcast(c, 9, Intent(c, Guard::class.java), PendingIntent.FLAG_IMMUTABLE)
    if (!on) return am.cancel(pi)
    val at = SystemClock.elapsedRealtime() + 180_000
    if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
    else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
}

class Guard : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (!c.getSharedPreferences("c", Context.MODE_PRIVATE).getBoolean("wanted", false)) return
        if (Monitor.running && SystemClock.elapsedRealtime() - Monitor.lastTick < 120_000) return
        alert(c, 4, "Vigilancia detenida", "El sistema la cerró. Toca para reanudar")
    }
}

class AlarmActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(CORAL); setPadding(dp(32), dp(48), dp(32), dp(48))
        }
        box.addView(label("Alarma de Centinela", 34f, BG, true).apply { gravity = Gravity.CENTER })
        box.addView(label("Revisa los avisos oficiales.", 18f, BG).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(40)) })
        box.addView(tappable("Silenciar alarma", BG, INK) {
            if (Monitor.running) startService(Intent(this, Monitor::class.java).setAction("silence"))
            finish()
        }, LinearLayout.LayoutParams(-1, dp(72)))
        setContentView(box)
    }
}

/** Abre el ajuste de segundo plano propio de cada marca; si no existe, la ficha de la app. */
fun openBrandSettings(c: Context) {
    val screens = listOf(
        "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
        "com.huawei.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager/.optimize.process.ProtectActivity",
        "com.hihonor.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
        "com.oneplus.security/.chainlaunch.view.ChainLaunchAppListActivity",
        "com.coloros.safecenter/.permission.startup.StartupAppListActivity",
        "com.vivo.permissionmanager/.activity.BgStartUpManagerActivity",
        "com.samsung.android.lool/com.samsung.android.sm.ui.battery.BatteryActivity")
    for (s in screens) try {
        c.startActivity(Intent().setComponent(ComponentName.unflattenFromString(s))); return
    } catch (e: Exception) {}
    c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
}

fun brandHelp(): String = when (Build.MANUFACTURER.lowercase()) {
    "samsung" -> "Samsung: Batería > Sin restricciones y quítala de las apps en suspensión."
    "xiaomi", "redmi", "poco" -> "Xiaomi: activa Inicio automático, Batería sin restricciones y, en Otros permisos, Mostrar en pantalla de bloqueo."
    "huawei", "honor" -> "Huawei/Honor: Inicio de aplicaciones > Gestionar manualmente, activa las tres opciones."
    "oneplus", "oppo", "realme" -> "OnePlus/Oppo: permite actividad en segundo plano e inicio automático y bloquea la app en recientes."
    "vivo" -> "Vivo: permite inicio en segundo plano y alto consumo."
    else -> "Pon la batería de Centinela en Sin restricciones."
}
