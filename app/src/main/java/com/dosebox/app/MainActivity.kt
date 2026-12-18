package com.dosebox.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var web: WebView
    private val worker = Executors.newSingleThreadExecutor()

    companion object {
        const val REQ_PICK = 41
        const val REQ_NOTIFY = 42
        const val REQ_CAL = 43
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Reminders.ensureChannel(this)
        web = WebView(this)
        web.setBackgroundColor(0xFF0E1A1F.toInt())
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true      // all your data lives here, on the phone
            allowFileAccess = true
        }
        web.addJavascriptInterface(Bridge(), "DoseNative")
        web.webChromeClient = WebChromeClient()   // lets confirm()/prompt() boxes show
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val url = r.url.toString()
                if (url.startsWith("file:///android_asset/")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (_: Exception) {}
                return true
            }
        }
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onResume() {
        super.onResume()
        js("window.DoseResume && DoseResume()")
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.DoseBack ? DoseBack() : false") { r ->
            if (r != "true") finish()
        }
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }
    private fun q(s: String) = JSONObject.quote(s)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            worker.execute {
                val text = try {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (e: Exception) { "" }
                js("window.DoseImportText && DoseImportText(${q(text)})")
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        val ok = res.isNotEmpty() && res.all { it == PackageManager.PERMISSION_GRANTED }
        val what = when (code) { REQ_NOTIFY -> "notify"; REQ_CAL -> "calendar"; else -> "" }
        js("window.DosePerm && DosePerm(${q(what)}, $ok)")
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    // ---------- phone calendar (syncs to Google Calendar if your Google account is on the phone) ----------
    private fun calendarId(): Long? {
        val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
        val sel = "${CalendarContract.Calendars.VISIBLE}=1"
        var best: Long? = null; var bestScore = -1
        contentResolver.query(CalendarContract.Calendars.CONTENT_URI, cols, sel, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val level = cur.getInt(3)
                if (level < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                var score = 0
                if (cur.getInt(1) == 1) score += 2
                if (cur.getString(2) == "com.google") score += 1
                if (score > bestScore) { bestScore = score; best = cur.getLong(0) }
            }
        }
        return best
    }

    private fun calUpsert(json: String): String {
        val o = JSONObject(json)
        val v = ContentValues().apply {
            put(CalendarContract.Events.TITLE, o.optString("title"))
            put(CalendarContract.Events.DTSTART, o.getLong("start"))
            put(CalendarContract.Events.DTEND, o.getLong("end"))
            put(CalendarContract.Events.EVENT_LOCATION, o.optString("location"))
            put(CalendarContract.Events.DESCRIPTION, o.optString("notes"))
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.ACCESS_LEVEL, CalendarContract.Events.ACCESS_PRIVATE)
        }
        val existing = o.optLong("eventId", 0L)
        if (existing > 0) {
            val n = contentResolver.update(
                android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existing), v, null, null)
            if (n > 0) return existing.toString()
        }
        val cal = calendarId() ?: throw IllegalStateException("No calendar found on this phone")
        v.put(CalendarContract.Events.CALENDAR_ID, cal)
        val uri = contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)
            ?: throw IllegalStateException("Calendar refused the event")
        val id = uri.lastPathSegment!!.toLong()
        for (mins in intArrayOf(1440, 60)) {
            contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, id)
                put(CalendarContract.Reminders.MINUTES, mins)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            })
        }
        return id.toString()
    }

    inner class Bridge {
        /** Installed apps that look like FreeStyle Libre, as [{p, n}]. */
        @JavascriptInterface fun libreApps(): String {
            val out = org.json.JSONArray()
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            for (ri in packageManager.queryIntentActivities(main, 0)) {
                val pkg = ri.activityInfo.packageName
                val name = ri.loadLabel(packageManager).toString()
                if (pkg.contains("libre", true) || name.contains("libre", true))
                    out.put(JSONObject().put("p", pkg).put("n", name))
            }
            return out.toString()
        }
        @JavascriptInterface fun openApp(pkg: String) = runOnUiThread {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) startActivity(i)
        }
        @JavascriptInterface fun openStore(query: String) = runOnUiThread {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(query)))) }
            catch (_: Exception) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=" + Uri.encode(query))))
            }
        }

        @JavascriptInterface fun setSchedule(json: String) { Reminders.saveSchedule(this@MainActivity, json) }
        @JavascriptInterface fun takePending(): String = Reminders.takePending(this@MainActivity)

        @JavascriptInterface fun notifyOk(): Boolean =
            Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS)
        @JavascriptInterface fun askNotify() {
            if (Build.VERSION.SDK_INT >= 33) runOnUiThread {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            } else js("window.DosePerm && DosePerm('notify', true)")
        }
        @JavascriptInterface fun exactOk(): Boolean = Reminders.canExact(this@MainActivity)
        @JavascriptInterface fun openAlarmSettings() = runOnUiThread {
            try {
                if (Build.VERSION.SDK_INT >= 31)
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        @JavascriptInterface fun openBatterySettings() = runOnUiThread {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (_: Exception) {}
        }
        @JavascriptInterface fun testReminder() {
            sendBroadcast(Intent(this@MainActivity, ReminderReceiver::class.java)
                .setAction("com.dosebox.TEST").putExtra("minute", 1439))
        }

        @JavascriptInterface fun saveCsv(name: String, text: String): String {
            return try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Dose Box")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                    contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
                    "Downloads/Dose Box/$name"
                } else {
                    val dir = getExternalFilesDir(null)!!
                    File(dir, name).writeText(text)
                    File(dir, name).absolutePath
                }
            } catch (e: Exception) { "ERROR: " + (e.message ?: "could not save") }
        }

        @JavascriptInterface fun pickCsv() = runOnUiThread {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            @Suppress("DEPRECATION") startActivityForResult(i, REQ_PICK)
        }

        @JavascriptInterface fun calendarOk(): Boolean =
            has(Manifest.permission.WRITE_CALENDAR) && has(Manifest.permission.READ_CALENDAR)
        @JavascriptInterface fun askCalendar() = runOnUiThread {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), REQ_CAL)
        }
        /** Adds or updates an appointment; answers via DoseCalDone(apptId, eventId, error). */
        @JavascriptInterface fun calendarSave(apptId: String, json: String) {
            worker.execute {
                try { val id = calUpsert(json); js("DoseCalDone(${q(apptId)}, ${q(id)}, '')") }
                catch (e: Exception) { js("DoseCalDone(${q(apptId)}, '', ${q(e.message ?: "error")})") }
            }
        }
        @JavascriptInterface fun calendarDelete(eventId: String) {
            worker.execute {
                try {
                    eventId.toLongOrNull()?.let {
                        contentResolver.delete(android.content.ContentUris.withAppendedId(
                            CalendarContract.Events.CONTENT_URI, it), null, null)
                    }
                } catch (_: Exception) {}
            }
        }
    }
}
