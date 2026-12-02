package com.hassan.gatealert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import org.json.JSONArray

/**
 * Keeps running in the background: listens for CLOSED reports on starred gates
 * and fires timetable alerts before scheduled trains.
 */
class GateService : Service() {

    companion object {
        const val CH_RUN = "running"
        const val CH_ALERT = "alerts"
        const val PREFS = "kga"
        fun start(ctx: Context) {
            val i = Intent(ctx, GateService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val gates = mutableMapOf<String, GateInfo>()
    private val warned = mutableSetOf<String>()
    private var startedAt = System.currentTimeMillis()
    private var regGates: ListenerRegistration? = null
    private var regReports: ListenerRegistration? = null
    private var nextId = 100

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        val n = NotificationCompat.Builder(this, CH_RUN)
            .setSmallIcon(R.drawable.ic_gate)
            .setContentTitle("Karaikal Gate Alert")
            .setContentText(if (lang() == "ta") "கேட் அலர்ட் இயங்குகிறது" else "Watching your gates")
            .setOngoing(true)
            .setContentIntent(openApp())
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 1, n, type)
        connect()
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        regGates?.remove(); regReports?.remove()
        super.onDestroy()
    }

    private fun connect() {
        val auth = FirebaseAuth.getInstance()
        val go = {
            val db = FirebaseFirestore.getInstance()
            regGates = db.collection("gates").addSnapshotListener { snap, _ ->
                if (snap == null) return@addSnapshotListener
                gates.clear()
                for (d in snap.documents) {
                    val name = d.getString("name") ?: continue
                    @Suppress("UNCHECKED_CAST")
                    val skip = (d.get("skip") as? List<String>)?.toSet() ?: emptySet()
                    gates[d.id] = GateInfo(d.id, name, d.getString("ta") ?: name, d.getString("line") ?: "", skip)
                }
            }
            regReports = db.collection("reports").orderBy("at", Query.Direction.DESCENDING).limit(30)
                .addSnapshotListener { snap, _ ->
                    if (snap == null) return@addSnapshotListener
                    for (ch in snap.documentChanges) {
                        if (ch.type != DocumentChange.Type.ADDED) continue
                        val d = ch.document
                        if (d.metadata.hasPendingWrites()) continue
                        val at = d.getLong("at") ?: continue
                        val g = d.getString("g") ?: continue
                        if (d.getString("s") != "closed" || at <= startedAt || g !in watched()) continue
                        val gi = gates[g] ?: continue
                        val kind = when (d.getString("k")) {
                            "g" -> if (lang() == "ta") " (சரக்கு ரயில்)" else " (Goods train)"
                            "e" -> if (lang() == "ta") " (என்ஜின் மட்டும்)" else " (Engine only)"
                            "p" -> if (lang() == "ta") " (பயணிகள் ரயில்)" else " (Passenger train)"
                            else -> ""
                        }
                        alert(
                            if (lang() == "ta") "${gname(gi)} கேட் மூடியுள்ளது$kind" else "${gname(gi)} gate is CLOSED now$kind",
                            d.getString("by")?.takeIf { it.isNotBlank() }?.let { "Reported by $it" } ?: ""
                        )
                    }
                }
        }
        if (auth.currentUser != null) go() else auth.signInAnonymously().addOnSuccessListener { go() }
            .addOnFailureListener { handler.postDelayed({ connect() }, 60_000) }
    }

    private val tick = object : Runnable {
        override fun run() {
            try { checkTimetable() } catch (_: Exception) {}
            handler.postDelayed(this, 30_000)
        }
    }

    private fun checkTimetable() {
        val now = System.currentTimeMillis()
        val am = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("alertMin", 10)
        for (id in watched()) {
            val g = gates[id] ?: continue
            val w = Timetable.windows(g, now).firstOrNull() ?: continue
            val mins = Math.ceil((w.closeAt - now) / 60_000.0).toInt()
            val key = id + w.train.no + w.closeAt
            if (mins in 1..am && warned.add(key)) {
                val t = java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH)
                alert(
                    if (lang() == "ta") "${gname(g)}: சுமார் $mins நிமிடத்தில் கேட் மூடும்" else "${gname(g)}: gate closes in about $mins min",
                    "${w.train.no} ${w.train.name} · ${t.format(w.closeAt)} – ${t.format(w.openAt)}"
                )
            }
        }
    }

    private fun watched(): Set<String> {
        val s = getSharedPreferences(PREFS, MODE_PRIVATE).getString("watch", "[]") ?: "[]"
        return try { val a = JSONArray(s); (0 until a.length()).map { a.getString(it) }.toSet() } catch (_: Exception) { emptySet() }
    }

    private fun lang() = getSharedPreferences(PREFS, MODE_PRIVATE).getString("lang", "en") ?: "en"
    private fun gname(g: GateInfo) = if (lang() == "ta") g.ta else g.name

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun alert(title: String, text: String) {
        val n: Notification = NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_gate)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(longArrayOf(0, 400, 150, 400, 150, 400))
            .setDefaults(NotificationCompat.DEFAULT_SOUND)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(nextId++, n) } catch (_: SecurityException) {}
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Running in background", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Gate alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 400, 150, 400, 150, 400)
        })
    }
}
