package com.cocbot.companion

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The frozen picture the user teaches on (taken a few seconds after pressing the button, while the game is on screen). */
object Snap {
    @Volatile var bmp: Bitmap? = null
    @Volatile var version = 0
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Templates.init(applicationContext)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { App() }
            }
        }
    }
}

@Composable
fun App() {
    var screen by remember { mutableStateOf("main") }
    if (screen == "teach") TeachScreen(onBack = { screen = "main" }) else MainScreen(onTeach = { screen = "teach" })
}

@Composable
fun NumField(label: String, key: String, def: Int) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(Config.getInt(ctx, key, def).toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            text = t.filter { it.isDigit() }.take(9)
            val v = text.toIntOrNull()
            if (v != null) Config.setInt(ctx, key, v)
        },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun KeyField(label: String, provider: String) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(Llm.key(ctx, provider)) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; Llm.setKey(ctx, provider, it) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun MainScreen(onTeach: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var record by remember { mutableStateOf(Config.record(ctx)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(700)
            tick++
        }
    }
    val projLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == Activity.RESULT_OK && d != null) {
            ctx.startForegroundService(Intent(ctx, CaptureService::class.java).putExtra("code", r.resultCode).putExtra("data", d))
        }
    }
    val tickRead = tick
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("CocBot", style = MaterialTheme.typography.headlineSmall)
        val lastLine = BotLog.last(1).firstOrNull() ?: ""
        if (lastLine.isNotEmpty()) Text("آخرین پیام: " + lastLine, style = MaterialTheme.typography.bodyMedium)
        Text("هشدار: بازی خودکار خلاف قوانین Supercell است و حساب ممکن است مسدود شود. با مسئولیت خودت استفاده کن.", style = MaterialTheme.typography.bodySmall)
        Text(
            "تصویر: " + (if (CaptureService.running) "فعال" else "خاموش") +
                " | لمس: " + (if (TouchService.connected()) "فعال" else "خاموش") +
                " | ربات: " + FarmBot.statusText + " | حمله‌ها: " + FarmBot.attacks
        )
        Button(onClick = {
            val m = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projLauncher.launch(m.createScreenCaptureIntent())
        }, modifier = Modifier.fillMaxWidth()) { Text("۱) شروع دریافت تصویر") }
        Button(onClick = {
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }, modifier = Modifier.fillMaxWidth()) { Text("۲) فعال‌سازی لمس (دسترسی‌پذیری → CocBot)") }
        Button(onClick = onTeach, modifier = Modifier.fillMaxWidth()) { Text("۳) آموزش دکمه‌ها و نقطه‌ها") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { FarmBot.start(ctx) }, modifier = Modifier.weight(1f)) { Text("۴) شروع کشت") }
            OutlinedButton(onClick = { FarmBot.stop() }, modifier = Modifier.weight(1f)) { Text("توقف") }
        }
        OutlinedButton(onClick = {
            ctx.startService(Intent(ctx, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
        }, modifier = Modifier.fillMaxWidth()) { Text("توقف دریافت تصویر") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = record, onCheckedChange = { record = it; Config.setInt(ctx, Config.RECORD, if (it) 1 else 0); if (it) Recorder.reset() })
            Text("ضبط تصویر هر ۲٫۵ ثانیه (Download/CocBot) برای بهتر شدن ربات")
        }
        Text("بررسی اینکه کار می‌کند", style = MaterialTheme.typography.titleMedium)
        Text("برای دیدن لمس‌ها: تنظیمات گوشی > گزینه‌های توسعه‌دهنده > Show taps را روشن کن؛ هر لمس ربات یک نقطه نشان می‌دهد.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            Thread {
                if (!TouchService.connected()) {
                    BotLog.e("آزمایش لمس: سرویس لمس خاموش است؛ در دسترسی‌پذیری CocBot را روشن کن")
                } else {
                    BotLog.i("آزمایش لمس: ۳ ثانیه دیگر وسط صفحه لمس و کشیدن انجام می‌شود؛ به صفحهٔ دلخواه برو")
                    try { Thread.sleep(3000) } catch (_: InterruptedException) { }
                    val a = TouchService.tap(0.5f, 0.5f)
                    try { Thread.sleep(400) } catch (_: InterruptedException) { }
                    val b = TouchService.swipe(0.3f, 0.5f, 0.7f, 0.5f, 400L)
                    BotLog.i("آزمایش لمس: ضربه " + (if (a) "موفق" else "ناموفق") + " | کشیدن " + (if (b) "موفق" else "ناموفق"))
                }
            }.start()
        }, modifier = Modifier.fillMaxWidth()) { Text("آزمایش لمس (وسط صفحه)") }
        OutlinedButton(onClick = {
            Thread {
                val names = Templates.listAll().filter { it.startsWith("tpl:") }.map { it.removePrefix("tpl:") }
                if (names.isEmpty()) BotLog.e("هنوز دکمه‌ای یاد داده نشده")
                val age = FrameStore.age()
                BotLog.i("تصویر: " + (if (age == Long.MAX_VALUE) "هیچ" else (age.toString() + " میلی‌ثانیه پیش")))
                for (n in names) {
                    val h = FrameStore.use { Templates.find(it, n, 0.01f) }
                    BotLog.i("«" + n + "» شباهت " + (if (h == null) "کمتر از ۰٫۰۱ یا نیست" else String.format("%.2f", h.score)) + " (لازم ۰٫۸۰)")
                }
            }.start()
        }, modifier = Modifier.fillMaxWidth()) { Text("بررسی زنده: ربات الان چه می‌بیند؟") }
        val preview = FrameStore.copy()
        if (preview != null) {
            Text("آخرین تصویر دریافتی (" + preview.width + "×" + preview.height + "):", style = MaterialTheme.typography.bodySmall)
            Image(
                bitmap = preview.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().aspectRatio(preview.width.toFloat() / preview.height.toFloat())
            )
        } else {
            Text("هنوز تصویری دریافت نشده؛ «۱) شروع دریافت تصویر» را بزن.", style = MaterialTheme.typography.bodySmall)
        }
        Text("تنظیمات", style = MaterialTheme.typography.titleMedium)
        NumField("حداقل طلا", Config.MIN_GOLD, 300000)
        NumField("حداقل اکسیر", Config.MIN_ELIXIR, 300000)
        NumField("حداقل اکسیر تیره (۰ = بی‌اهمیت)", Config.MIN_DARK, 0)
        NumField("حداکثر تعداد «بعدی» پشت‌سرهم", Config.MAX_SKIPS, 60)
        NumField("تعداد لمس برای هر نیرو", Config.TAPS_PER_TROOP, 12)
        NumField("فاصلهٔ لمس‌ها (میلی‌ثانیه)", Config.TAP_GAP_MS, 110)
        NumField("حداکثر زمان نبرد (ثانیه)", Config.MAX_BATTLE_SEC, 170)
        Text("هوش مصنوعی (انتخاب خودکار مدل رایگان)", style = MaterialTheme.typography.titleMedium)
        Text("برای بررسی هر بیس، عکس بیس به سرویس انتخاب‌شده فرستاده می‌شود. کلیدها فقط روی همین گوشی می‌مانند؛ هرگز در چت یا GitHub نگذار.", style = MaterialTheme.typography.bodySmall)
        KeyField("کلید Gemini (Google AI Studio)", "gemini")
        KeyField("کلید OpenRouter", "openrouter")
        var useAi by remember { mutableStateOf(Llm.enabled(ctx)) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = useAi, onCheckedChange = { useAi = it; Llm.setEnabled(ctx, it) })
            Text("هوش مصنوعی بیس را بررسی کند و نقطهٔ حمله را انتخاب کند")
        }
        OutlinedButton(onClick = {
            Thread {
                val r = Llm.ask(ctx, "Reply with JSON {\"ok\": true}", null)
                BotLog.i(if (r != null) "هوش مصنوعی وصل است: " + Llm.lastModel else "هیچ مدلی جواب نداد (کلید و اینترنت را بررسی کن)")
            }.start()
        }, modifier = Modifier.fillMaxWidth()) { Text("آزمایش اتصال هوش مصنوعی") }
        Text("گزارش", style = MaterialTheme.typography.titleMedium)
        Text(BotLog.last(30).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
    }
}

private val TPL_NAMES = listOf("attack_home", "find_match", "next_base", "end_battle", "end_confirm", "return_home", "ok_button")
private val PT_NAMES = listOf(
    "troop_1", "troop_2", "troop_3", "troop_4", "troop_5", "troop_6", "siege_1", "hero_1", "hero_2",
    "deploy_1", "deploy_2", "deploy_3", "deploy_4", "deploy_5", "deploy_6"
)
private val RECT_NAMES = listOf("gold", "elixir", "dark", "result_percent")

@Composable
fun TeachScreen(onBack: () -> Unit) {
    var mode by remember { mutableStateOf("tpl") }
    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf<Offset?>(null) }
    var cur by remember { mutableStateOf<Offset?>(null) }
    var tapPoint by remember { mutableStateOf<Offset?>(null) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var msg by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            tick++
        }
    }
    val tickRead = tick
    val frame = Snap.bmp
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onBack) { Text("بازگشت") }
            Button(onClick = {
                msg = "تا ۵ ثانیه دیگر به بازی برو و صفحهٔ مورد نظر را باز بگذار..."
                Thread {
                    try { Thread.sleep(5000) } catch (_: InterruptedException) { }
                    val c = FrameStore.copy()
                    if (c != null) {
                        Snap.bmp = c
                        Snap.version++
                        BotLog.i("تصویر برای آموزش گرفته شد (" + c.width + "×" + c.height + ")")
                    } else {
                        BotLog.e("تصویری نیست؛ اول دریافت تصویر را شروع کن")
                    }
                }.start()
            }) { Text("گرفتن تصویر (۵ ثانیه بعد)") }
        }
        Text(msg, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == "tpl", onClick = { mode = "tpl"; name = ""; start = null; cur = null }, label = { Text("دکمه (کادر)") })
            FilterChip(selected = mode == "pt", onClick = { mode = "pt"; name = ""; tapPoint = null }, label = { Text("نقطه (لمس)") })
            FilterChip(selected = mode == "rect", onClick = { mode = "rect"; name = ""; start = null; cur = null }, label = { Text("عدد (کادر)") })
        }
        val names = if (mode == "tpl") TPL_NAMES else if (mode == "pt") PT_NAMES else RECT_NAMES
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(names) { n -> FilterChip(selected = name == n, onClick = { name = n }, label = { Text(n) }) }
        }
        Text(
            when (mode) {
                "tpl" -> "دور دکمه با انگشت کادر بکش (فقط خود دکمه، مثلاً «Attack»)، نام را انتخاب کن و ذخیره بزن."
                "pt" -> "روی جای لمس بزن (مثلاً آیکون نیرو در نوار پایین، یا نقطهٔ فرود بیرون بیس) و نام را انتخاب کن."
                else -> "دور عدد (مثلاً مقدار طلای بیس) کادر بکش؛ فقط خود عدد."
            },
            style = MaterialTheme.typography.bodySmall
        )
        if (frame == null) {
            Text("هنوز تصویری گرفته نشده است.")
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(frame.width.toFloat() / frame.height.toFloat())
                    .onSizeChanged { box = it }
                    .pointerInput(mode) {
                        if (mode == "pt") {
                            detectTapGestures { p -> tapPoint = p }
                        } else {
                            detectDragGestures(
                                onDragStart = { p -> start = p; cur = p },
                                onDrag = { change, _ -> cur = change.position }
                            )
                        }
                    }
            ) {
                Image(bitmap = frame.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    val s = start
                    val c = cur
                    if (mode != "pt" && s != null && c != null) {
                        drawRect(
                            Color.Red,
                            topLeft = Offset(Math.min(s.x, c.x), Math.min(s.y, c.y)),
                            size = Size(Math.abs(c.x - s.x), Math.abs(c.y - s.y)),
                            style = Stroke(width = 4f)
                        )
                    }
                    val t = tapPoint
                    if (mode == "pt" && t != null) {
                        drawCircle(Color.Red, radius = 18f, center = t, style = Stroke(width = 4f))
                    }
                }
            }
            Button(onClick = {
                if (name.isBlank()) {
                    msg = "اول یک نام انتخاب کن"
                } else if (box.width <= 0 || box.height <= 0) {
                    msg = "تصویر هنوز آماده نیست"
                } else if (mode == "pt") {
                    val t = tapPoint
                    if (t == null) {
                        msg = "اول روی تصویر بزن"
                    } else {
                        Templates.savePoint(name, t.x / box.width, t.y / box.height)
                        msg = "نقطهٔ " + name + " ذخیره شد"
                    }
                } else {
                    val s = start
                    val c = cur
                    if (s == null || c == null || Math.abs(c.x - s.x) < 6f || Math.abs(c.y - s.y) < 6f) {
                        msg = "اول یک کادر بکش"
                    } else {
                        val x = Math.min(s.x, c.x) / box.width
                        val y = Math.min(s.y, c.y) / box.height
                        val w = Math.abs(c.x - s.x) / box.width
                        val h = Math.abs(c.y - s.y) / box.height
                        if (mode == "tpl") {
                            Templates.saveTemplate(name, frame, x, y, w, h)
                            msg = "دکمهٔ " + name + " ذخیره شد"
                        } else {
                            Templates.saveRect(name, x, y, w, h)
                            msg = "ناحیهٔ " + name + " ذخیره شد"
                        }
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره") }
        }
        Text("یاد گرفته‌شده‌ها", style = MaterialTheme.typography.titleMedium)
        val all = Templates.listAll()
        if (all.isEmpty()) Text("چیزی یاد داده نشده است.")
        for (item in all) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(item)
                OutlinedButton(onClick = {
                    val kind = item.substringBefore(":")
                    Templates.delete(kind, item.substringAfter(":"))
                    msg = "حذف شد"
                }) { Text("حذف") }
            }
        }
    }
}
