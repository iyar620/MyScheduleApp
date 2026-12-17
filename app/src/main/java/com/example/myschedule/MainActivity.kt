package com.example.myschedule

/*
 * ============================================================================
 * הוראות התקנה מהירות ל-Android Studio (להפקת APK ל-QIN F21 Pro):
 * ============================================================================
 * 1. פתח פרויקט חדש ב-Android Studio מסוג "Empty Views Activity" (שפה: Kotlin, Min SDK: API 26).
 * 2. החלף את תוכן MainActivity.kt בקוד שכאן למטה.
 * 3. הוסף ל-AndroidManifest.xml (בתוך <manifest>):
 *      <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
 *      <uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" />
 *      <uses-permission android:name="android.permission.USE_EXACT_ALARM" />
 *      <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
 *      <uses-permission android:name="android.permission.VIBRATE" />
 * 4. הוסף ל-AndroidManifest.xml (בתוך <application>):
 *      <receiver android:name=".AlarmReceiver" android:exported="false" />
 *      <receiver android:name=".BootReceiver" android:exported="false">
 *          <intent-filter>
 *              <action android:name="android.intent.action.BOOT_COMPLETED" />
 *          </intent-filter>
 *      </receiver>
 * 5. לחץ בתפריט: Build -> Build Bundle(s) / APK(s) -> Build APK(s).
 * 6. העבר את קובץ ה-APK שנוצר ל-QIN F21 Pro והתקן אותו.
 * ============================================================================
 */

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

// ---------------------------------------------------------------------------
// מודל נתונים של שלב בלו"ז כולל קטגוריה לצביעה ברורה
// ---------------------------------------------------------------------------
data class ScheduleItem(
    var hour: Int,
    var minute: Int,
    var title: String,
    var endHour: Int? = null,
    var endMinute: Int? = null,
    var category: String = "study" // study, prayer, sleep, break, walk, event
)

// ---------------------------------------------------------------------------
// צבעי קטגוריות לטבלה צבעונית ונוחה לקריאה מהירה
// ---------------------------------------------------------------------------
object CategoryStyle {
    fun bgColor(category: String): Int = when (category) {
        "study" -> Color.parseColor("#DBEAFE")  // כחול בהיר - לימוד
        "prayer" -> Color.parseColor("#EDE9FE") // סגול בהיר - תפילה
        "sleep" -> Color.parseColor("#E2E8F0")  // אפור-כחלחל - שינה
        "break" -> Color.parseColor("#DCFCE7")  // ירוק בהיר - ארוחות והפסקות
        "walk" -> Color.parseColor("#FFEDD5")   // כתום בהיר - הליכה/תנועה
        "event" -> Color.parseColor("#FEF08A")  // צהוב - אירוע חד"פ
        else -> Color.WHITE
    }

    fun accentColor(category: String): Int = when (category) {
        "study" -> Color.parseColor("#2563EB")
        "prayer" -> Color.parseColor("#7C3AED")
        "sleep" -> Color.parseColor("#475569")
        "break" -> Color.parseColor("#16A34A")
        "walk" -> Color.parseColor("#EA580C")
        "event" -> Color.parseColor("#CA8A04")
        else -> Color.parseColor("#6B7280")
    }

    fun label(category: String): String = when (category) {
        "study" -> "לימוד"
        "prayer" -> "תפילה"
        "sleep" -> "שינה"
        "break" -> "ארוחה/הפסקה"
        "walk" -> "הליכה/תנועה"
        "event" -> "אירוע/חד\"פ"
        else -> "כללי"
    }

    val allKeys = arrayOf("study", "prayer", "sleep", "break", "walk", "event")
    val allLabels = allKeys.map { label(it) }.toTypedArray()
}

// ---------------------------------------------------------------------------
// מאגר ושמירה מקומית (SharedPreferences + JSON) ללו"ז קבוע ולשינויים חד-פעמיים
// ---------------------------------------------------------------------------
object ScheduleData {
    private const val PREFS_NAME = "ScheduleStorage"
    private val dateKeyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun dateKey(cal: Calendar): String = dateKeyFormat.format(cal.time)

    fun hasOneTimeOverride(context: Context, dateKey: String): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .contains("override_$dateKey")
    }

    /**
     * מחזיר את הלו"ז האפקטיבי לתאריך נתון:
     * 1. אם הוגדר שינוי חד-פעמי לתאריך זה -> מחזיר אותו.
     * 2. אחרת, אם נשמר לו"ז ערוך ליום זה בשבוע -> מחזיר אותו.
     * 3. אחרת -> מחזיר את ברירת המחדל המובנית.
     */
    fun getEffectiveSchedule(context: Context, cal: Calendar): MutableList<ScheduleItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dKey = dateKey(cal)
        val overrideJson = prefs.getString("override_$dKey", null)
        if (overrideJson != null) {
            return parseJson(overrideJson)
        }
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val dayJson = prefs.getString("day_$dayOfWeek", null)
        if (dayJson != null) {
            return parseJson(dayJson)
        }
        return getDefaultScheduleForDay(dayOfWeek)
    }

    fun saveRecurringDay(context: Context, dayOfWeek: Int, items: List<ScheduleItem>) {
        val sorted = sortItems(items)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("day_$dayOfWeek", toJson(sorted)).apply()
    }

    fun saveOneTimeOverride(context: Context, dateKey: String, items: List<ScheduleItem>) {
        val sorted = sortItems(items)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("override_$dateKey", toJson(sorted)).apply()
    }

    fun clearOneTimeOverride(context: Context, dateKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove("override_$dateKey").apply()
    }

    fun resetDayToDefault(context: Context, dayOfWeek: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove("day_$dayOfWeek").apply()
    }

    // מיון חכם: שלבים בין 00:00 ל-04:00 מופיעים בסוף יום הלימודים
    fun sortItems(items: List<ScheduleItem>): MutableList<ScheduleItem> {
        return items.sortedBy { item ->
            val h = if (item.hour < 4) item.hour + 24 else item.hour
            h * 60 + item.minute
        }.toMutableList()
    }

    private fun toJson(items: List<ScheduleItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject().apply {
                put("h", item.hour)
                put("m", item.minute)
                put("t", item.title)
                if (item.endHour != null && item.endMinute != null) {
                    put("eh", item.endHour)
                    put("em", item.endMinute)
                }
                put("c", item.category)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun parseJson(json: String): MutableList<ScheduleItem> {
        val list = mutableListOf<ScheduleItem>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val eh = if (obj.has("eh")) obj.getInt("eh") else null
                val em = if (obj.has("em")) obj.getInt("em") else null
                list.add(
                    ScheduleItem(
                        hour = obj.getInt("h"),
                        minute = obj.getInt("m"),
                        title = obj.getString("t"),
                        endHour = eh,
                        endMinute = em,
                        category = obj.optString("c", "study")
                    )
                )
            }
        } catch (_: Exception) { }
        return list
    }

    fun getDefaultScheduleForDay(dayOfWeek: Int): MutableList<ScheduleItem> {
        val list = mutableListOf<ScheduleItem>()

        list.addAll(
            listOf(
                ScheduleItem(6, 25, "שעת קימה", category = "sleep"),
                ScheduleItem(6, 45, "שחרית", 7, 45, "prayer"),
                ScheduleItem(7, 45, "לימוד אמונה (באור פניך, מידות הראי\"ה)", 8, 15, "study"),
                ScheduleItem(8, 15, "שינת בוקר", 9, 15, "sleep"),
                ScheduleItem(9, 30, "סדר בוקר (עד 15 דק' הפסקה)", 12, 0, "study"),
                ScheduleItem(12, 0, "שיעור עיון", 13, 5, "study"),
                ScheduleItem(13, 10, "מנחה", 13, 30, "prayer"),
                ScheduleItem(13, 30, "ארוחת צהריים", 14, 0, "break"),
                ScheduleItem(14, 0, "פרק יומי במשנה", 14, 20, "study"),
                ScheduleItem(14, 20, "חברותא פנינה יומית עם אבא", 14, 40, "study"),
                ScheduleItem(14, 40, "שנ\"צ", 15, 30, "sleep"),
                ScheduleItem(15, 40, "המשך מידות הראי\"ה", 16, 0, "study"),
                ScheduleItem(16, 0, "חברותא סדר צהריים", 18, 0, "study"),
                ScheduleItem(18, 0, "חזרות על סדר ערב של היום הקודם", 18, 20, "study"),
                ScheduleItem(18, 20, "חזרות על סדר צהריים של אותו היום", 18, 40, "study"),
                ScheduleItem(18, 45, "שיעור אמונה (להקשיב לחידושים!)", 19, 30, "study"),
                ScheduleItem(19, 35, "ערבית", 19, 50, "prayer"),
                ScheduleItem(19, 50, "חפץ חיים יומי", 19, 55, "study"),
                ScheduleItem(19, 55, "ארוחת ערב", 20, 20, "break")
            )
        )

        if (dayOfWeek == Calendar.THURSDAY) {
            list.add(ScheduleItem(20, 30, "התחלת סדר ערב", 22, 0, "study"))
        } else {
            list.add(ScheduleItem(20, 20, "חבור'ה כוזרי שלום יחזקאל", 20, 50, "study"))
            list.add(ScheduleItem(20, 50, "זמן לשאלות / זמן חופשי", 21, 5, "break"))
            list.add(ScheduleItem(21, 5, "סדר ערב", 22, 0, "study"))
        }

        when (dayOfWeek) {
            Calendar.SUNDAY -> list.add(ScheduleItem(22, 0, "חברותא אורות", 22, 45, "study"))
            Calendar.MONDAY -> list.add(ScheduleItem(22, 0, "חבור'ה הרב יוחאי", 22, 45, "study"))
            Calendar.TUESDAY -> list.add(ScheduleItem(22, 0, "חברותא אורות", 22, 45, "study"))
            Calendar.WEDNESDAY -> list.add(ScheduleItem(22, 0, "המשך סדר ערב", 22, 45, "study"))
            Calendar.THURSDAY -> list.add(ScheduleItem(22, 0, "שיעור הרב משה כהן", 22, 45, "study"))
            else -> list.add(ScheduleItem(22, 0, "לימוד משתנה", 22, 45, "study"))
        }

        list.add(ScheduleItem(22, 45, "הליכה נינוחה עם מוזיקה לרגיעה", 23, 5, "walk"))

        when (dayOfWeek) {
            Calendar.SUNDAY -> {
                list.add(ScheduleItem(23, 10, "כתיבת אורות", 0, 10, "study"))
                list.add(ScheduleItem(0, 10, "חזרות מסילת ישרים", 0, 25, "study"))
                list.add(ScheduleItem(0, 25, "עקבי הצאן", 0, 50, "study"))
            }
            Calendar.MONDAY -> {
                list.add(ScheduleItem(23, 10, "כתיבת אורות", 0, 10, "study"))
                list.add(ScheduleItem(0, 10, "חזרות אורות התשובה", 0, 25, "study"))
                list.add(ScheduleItem(0, 25, "עולת ראייה", 0, 50, "study"))
                list.add(ScheduleItem(0, 50, "פניני הלכה", 1, 10, "study"))
            }
            Calendar.TUESDAY -> {
                list.add(ScheduleItem(23, 10, "כתיבת אורות", 0, 10, "study"))
                list.add(ScheduleItem(0, 10, "חזרות אורות התורה", 0, 25, "study"))
                list.add(ScheduleItem(0, 25, "השלמות עיון", 0, 50, "study"))
                list.add(ScheduleItem(0, 50, "פניני הלכה", 1, 10, "study"))
            }
            Calendar.WEDNESDAY -> {
                list.add(ScheduleItem(23, 10, "כתיבה תפילה", 0, 40, "study"))
                list.add(ScheduleItem(0, 40, "זוגיות", 1, 10, "study"))
            }
            Calendar.THURSDAY -> {
                list.add(ScheduleItem(23, 10, "חבור'ה אצל ידידיה כ\"ץ + שניים מקרא + מהר\"ל נצח", 1, 10, "study"))
            }
            else -> {
                list.add(ScheduleItem(23, 10, "המשך הלימוד היומי", 1, 10, "study"))
            }
        }

        list.add(ScheduleItem(1, 10, "התארגנות לשינה (אם מסיים לפני - לישון)", 1, 40, "break"))
        list.add(ScheduleItem(1, 40, "שעת הליכה לישון", category = "sleep"))

        return list
    }

    fun getDayName(dayOfWeek: Int): String = when (dayOfWeek) {
        Calendar.SUNDAY -> "יום ראשון"
        Calendar.MONDAY -> "יום שני"
        Calendar.TUESDAY -> "יום שלישי"
        Calendar.WEDNESDAY -> "יום רביעי"
        Calendar.THURSDAY -> "יום חמישי"
        Calendar.FRIDAY -> "יום שישי"
        Calendar.SATURDAY -> "שבת קודש"
        else -> ""
    }
}

// ---------------------------------------------------------------------------
// מתזמן ההתראות ברקע (מתחשב גם בשינויים קבועים וגם בחד-פעמיים לפי תאריך)
// ---------------------------------------------------------------------------
object AlarmScheduler {
    private const val PREFS_NAME = "SchedulePrefs"
    private const val KEY_LEAD_MINUTES = "lead_minutes"
    private const val KEY_ENABLED = "alarms_enabled"

    fun getLeadMinutes(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_LEAD_MINUTES, 5)

    fun setLeadMinutes(context: Context, minutes: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_LEAD_MINUTES, minutes).apply()
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun scheduleAllForUpcomingDays(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelAllAlarms(context, alarmManager)

        if (!isEnabled(context)) return

        val leadMinutes = getLeadMinutes(context)
        val now = System.currentTimeMillis()
        var requestCode = 100

        for (dayOffset in 0..1) {
            val baseCal = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }
            val items = ScheduleData.getEffectiveSchedule(context, baseCal)

            for (item in items) {
                val eventCal = (baseCal.clone() as Calendar).apply {
                    if (item.hour < 4) add(Calendar.DAY_OF_YEAR, 1)
                    set(Calendar.HOUR_OF_DAY, item.hour)
                    set(Calendar.MINUTE, item.minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                val exactTime = eventCal.timeInMillis
                val preTime = exactTime - (leadMinutes * 60_000L)

                if (leadMinutes > 0 && preTime > now) {
                    setExactAlarm(
                        context, alarmManager, requestCode++, preTime,
                        "בעוד $leadMinutes דק': ${item.title}",
                        String.format("%02d:%02d", item.hour, item.minute)
                    )
                }

                if (exactTime > now) {
                    setExactAlarm(
                        context, alarmManager, requestCode++, exactTime,
                        "עכשיו: ${item.title}",
                        String.format("%02d:%02d", item.hour, item.minute)
                    )
                }
            }
        }
    }

    private fun setExactAlarm(
        context: Context,
        alarmManager: AlarmManager,
        reqCode: Int,
        triggerAtMillis: Long,
        title: String,
        timeStr: String
    ) {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("TITLE", title)
            putExtra("TIME", timeStr)
            putExtra("ID", reqCode)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pendingIntent = PendingIntent.getBroadcast(context, reqCode, intent, flags)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
    }

    private fun cancelAllAlarms(context: Context, alarmManager: AlarmManager) {
        val flags = PendingIntent.FLAG_NO_CREATE or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        for (reqCode in 100..500) {
            val intent = Intent(context, AlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(context, reqCode, intent, flags)
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
    }
}

// ---------------------------------------------------------------------------
// קולט ההתראות
// ---------------------------------------------------------------------------
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("TITLE") ?: "התראת לו\"ז"
        val time = intent.getStringExtra("TIME") ?: ""
        val id = intent.getIntExtra("ID", 1)

        val channelId = "schedule_alerts_channel"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "התראות לו\"ז",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "התראות לפני שלבים בלו\"ז ובזמן התחלתם"
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText("שעה: $time")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0, 300, 150, 300))
            .setAutoCancel(true)
            .build()

        nm.notify(id, notification)
        AlarmScheduler.scheduleAllForUpcomingDays(context)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            AlarmScheduler.scheduleAllForUpcomingDays(context)
        }
    }
}

// ---------------------------------------------------------------------------
// מסך ראשי: טבלה צבעונית, מעבר בין תאריכים, עריכה קבועה או חד-פעמית
// ---------------------------------------------------------------------------
class MainActivity : AppCompatActivity() {

    private var selectedDate: Calendar = Calendar.getInstance()
    private val displayDateFormat = SimpleDateFormat("dd/MM", Locale.US)

    private lateinit var dateTitleTv: TextView
    private lateinit var modeBadgeTv: TextView
    private lateinit var listLayout: LinearLayout
    private lateinit var leadInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                } catch (_: Exception) { }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F8FAFC"))
            setPadding(16, 16, 16, 12)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        // סרגל ניווט בין ימים / תאריכים
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }

        val prevBtn = makeSmallButton("◀") {
            selectedDate.add(Calendar.DAY_OF_YEAR, -1)
            refreshUI()
        }
        val nextBtn = makeSmallButton("▶") {
            selectedDate.add(Calendar.DAY_OF_YEAR, 1)
            refreshUI()
        }
        val todayBtn = makeSmallButton("היום") {
            selectedDate = Calendar.getInstance()
            refreshUI()
        }

        dateTitleTv = TextView(this).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F172A"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        navRow.addView(prevBtn)
        navRow.addView(todayBtn)
        navRow.addView(dateTitleTv)
        navRow.addView(nextBtn)
        root.addView(navRow)

        // תגית מצב (קבוע מול חד-פעמי)
        modeBadgeTv = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 6)
            setOnClickListener { showDayOptionsDialog() }
        }
        root.addView(modeBadgeTv)

        // שורת פעולות מהירות: התראה מראש + הוספת שלב
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }

        val leadLabel = TextView(this).apply {
            text = "לפני (דק'):"
            textSize = 12f
            setTextColor(Color.parseColor("#334155"))
        }

        leadInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(AlarmScheduler.getLeadMinutes(this@MainActivity).toString())
            textSize = 13f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(90, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val saveLeadBtn = makeSmallButton("עדכן") {
            val mins = leadInput.text.toString().toIntOrNull() ?: 5
            AlarmScheduler.setLeadMinutes(this@MainActivity, mins.coerceIn(0, 60))
            AlarmScheduler.setEnabled(this@MainActivity, true)
            AlarmScheduler.scheduleAllForUpcomingDays(this@MainActivity)
            Toast.makeText(this, "תוזמן: $mins דק' לפני + בזמן", Toast.LENGTH_SHORT).show()
        }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val addBtn = Button(this).apply {
            text = "+ שלב"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2563EB"))
            setPadding(16, 4, 16, 4)
            setOnClickListener { showEditItemDialog(null, -1) }
        }

        actionRow.addView(leadLabel)
        actionRow.addView(leadInput)
        actionRow.addView(saveLeadBtn)
        actionRow.addView(spacer)
        actionRow.addView(addBtn)
        root.addView(actionRow)

        // טבלת הלו"ז הצבעונית
        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollView.addView(listLayout)
        root.addView(scrollView)

        setContentView(root)
        refreshUI()
        AlarmScheduler.scheduleAllForUpcomingDays(this)
    }

    private fun refreshUI() {
        val dKey = ScheduleData.dateKey(selectedDate)
        val dayName = ScheduleData.getDayName(selectedDate.get(Calendar.DAY_OF_WEEK))
        val dateStr = displayDateFormat.format(selectedDate.time)
        dateTitleTv.text = "$dayName ($dateStr)"

        val isOverride = ScheduleData.hasOneTimeOverride(this, dKey)
        if (isOverride) {
            modeBadgeTv.text = "מצב: שינוי חד\"פ לתאריך זה (לחץ לאפשרויות)"
            modeBadgeTv.setTextColor(Color.parseColor("#B45309"))
            modeBadgeTv.setBackgroundColor(Color.parseColor("#FEF3C7"))
        } else {
            modeBadgeTv.text = "מצב: לו\"ז קבוע (לחץ לשחזור/ניהול)"
            modeBadgeTv.setTextColor(Color.parseColor("#475569"))
            modeBadgeTv.setBackgroundColor(Color.TRANSPARENT)
        }

        listLayout.removeAllViews()
        val items = ScheduleData.getEffectiveSchedule(this, selectedDate)

        for ((index, item) in items.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val bg = GradientDrawable().apply {
                    setColor(CategoryStyle.bgColor(item.category))
                    cornerRadius = 12f
                    setStroke(2, CategoryStyle.accentColor(item.category))
                }
                background = bg
                setPadding(12, 10, 12, 10)
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, 0, 0, 8)
                layoutParams = lp
                setOnClickListener { showEditItemDialog(item, index) }
            }

            val startStr = String.format("%02d:%02d", item.hour, item.minute)
            val timeRange = if (item.endHour != null && item.endMinute != null) {
                "$startStr\n${String.format("%02d:%02d", item.endHour, item.endMinute)}"
            } else {
                startStr
            }

            val timeTv = TextView(this).apply {
                text = timeRange
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(CategoryStyle.accentColor(item.category))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(95, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            val divider = View(this).apply {
                setBackgroundColor(CategoryStyle.accentColor(item.category))
                val dlp = LinearLayout.LayoutParams(3, ViewGroup.LayoutParams.MATCH_PARENT)
                dlp.setMargins(8, 2, 8, 2)
                layoutParams = dlp
            }

            val titleTv = TextView(this).apply {
                text = item.title
                textSize = 13f
                setTextColor(Color.parseColor("#0F172A"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            row.addView(timeTv)
            row.addView(divider)
            row.addView(titleTv)
            listLayout.addView(row)
        }
    }

    private fun showEditItemDialog(existing: ScheduleItem?, index: Int) {
        val isNew = existing == null
        val dKey = ScheduleData.dateKey(selectedDate)
        val dayOfWeek = selectedDate.get(Calendar.DAY_OF_WEEK)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 8)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val titleEt = EditText(this).apply {
            hint = "שם השלב (למשל: נסיעה לאירוע)"
            setText(existing?.title ?: "")
        }

        val startEt = EditText(this).apply {
            hint = "שעת התחלה (למשל 18:30)"
            setText(
                if (existing != null) String.format("%02d:%02d", existing.hour, existing.minute) else ""
            )
        }

        val endEt = EditText(this).apply {
            hint = "שעת סיום (אופציונלי, למשל 19:30)"
            setText(
                if (existing?.endHour != null && existing.endMinute != null)
                    String.format("%02d:%02d", existing.endHour, existing.endMinute)
                else ""
            )
        }

        val categorySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                CategoryStyle.allLabels
            )
            val currentIdx = if (existing != null) {
                CategoryStyle.allKeys.indexOf(existing.category).coerceAtLeast(0)
            } else 0
            setSelection(currentIdx)
        }

        val scopeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }
        val rbOneTime = RadioButton(this).apply {
            text = "שמור חד\"פ לתאריך ${displayDateFormat.format(selectedDate.time)} בלבד"
            id = View.generateViewId()
        }
        val rbRecurring = RadioButton(this).apply {
            text = "שמור קבוע לכל ${ScheduleData.getDayName(dayOfWeek)}"
            id = View.generateViewId()
        }
        scopeGroup.addView(rbOneTime)
        scopeGroup.addView(rbRecurring)
        if (ScheduleData.hasOneTimeOverride(this, dKey)) {
            rbOneTime.isChecked = true
        } else {
            rbRecurring.isChecked = true
        }

        container.addView(titleEt)
        container.addView(startEt)
        container.addView(endEt)
        container.addView(categorySpinner)
        container.addView(scopeGroup)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (isNew) "הוספת שלב" else "עריכת שלב")
            .setView(container)
            .setPositiveButton("שמור") { _, _ ->
                val title = titleEt.text.toString().trim()
                val startPair = parseTime(startEt.text.toString().trim())
                if (title.isEmpty() || startPair == null) {
                    Toast.makeText(this, "יש להזין שם ושעת התחלה (HH:MM)", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val endPair = parseTime(endEt.text.toString().trim())
                val catKey = CategoryStyle.allKeys[categorySpinner.selectedItemPosition]
                val updatedItem = ScheduleItem(
                    hour = startPair.first,
                    minute = startPair.second,
                    title = title,
                    endHour = endPair?.first,
                    endMinute = endPair?.second,
                    category = catKey
                )

                val list = ScheduleData.getEffectiveSchedule(this, selectedDate)
                if (isNew) {
                    list.add(updatedItem)
                } else if (index in list.indices) {
                    list[index] = updatedItem
                }

                if (rbOneTime.isChecked) {
                    ScheduleData.saveOneTimeOverride(this, dKey, list)
                } else {
                    ScheduleData.saveRecurringDay(this, dayOfWeek, list)
                }
                AlarmScheduler.scheduleAllForUpcomingDays(this)
                refreshUI()
            }
            .setNegativeButton("ביטול", null)

        if (!isNew) {
            builder.setNeutralButton("מחק") { _, _ ->
                val list = ScheduleData.getEffectiveSchedule(this, selectedDate)
                if (index in list.indices) {
                    list.removeAt(index)
                    if (rbOneTime.isChecked) {
                        ScheduleData.saveOneTimeOverride(this, dKey, list)
                    } else {
                        ScheduleData.saveRecurringDay(this, dayOfWeek, list)
                    }
                    AlarmScheduler.scheduleAllForUpcomingDays(this)
                    refreshUI()
                }
            }
        }
        builder.show()
    }

    private fun showDayOptionsDialog() {
        val dKey = ScheduleData.dateKey(selectedDate)
        val dayOfWeek = selectedDate.get(Calendar.DAY_OF_WEEK)
        val options = mutableListOf<String>()
        if (ScheduleData.hasOneTimeOverride(this, dKey)) {
            options.add("בטל שינוי חד\"פ וחזור ללו\"ז הקבוע")
        }
        options.add("אפס את ${ScheduleData.getDayName(dayOfWeek)} לברירת המחדל המקורית")

        AlertDialog.Builder(this)
            .setTitle("אפשרויות יום")
            .setItems(options.toTypedArray()) { _, which ->
                val chosen = options[which]
                if (chosen.startsWith("בטל")) {
                    ScheduleData.clearOneTimeOverride(this, dKey)
                } else {
                    ScheduleData.resetDayToDefault(this, dayOfWeek)
                }
                AlarmScheduler.scheduleAllForUpcomingDays(this)
                refreshUI()
            }
            .show()
    }

    private fun parseTime(str: String): Pair<Int, Int>? {
        val parts = str.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return Pair(h, m)
    }

    private fun makeSmallButton(text: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            textSize = 12f
            setPadding(12, 4, 12, 4)
            minimumWidth = 0
            minWidth = 0
            setOnClickListener { onClick() }
        }
    }
}
