package com.cocbot.companion

import android.content.Context

/**
 * The farming loop: home -> Attack -> Find a Match -> look at the base (read the loot) -> Next until the loot is enough
 * -> put the troops down -> wait for the end -> Return Home -> again.
 * Everything it looks for or touches was taught by the user (Templates), nothing is assumed about the screen.
 */
object FarmBot {
    @Volatile var running = false
        private set
    @Volatile var statusText = "متوقف"
        private set
    @Volatile var attacks = 0
        private set
    private var thread: Thread? = null

    private enum class S { HOME, SEARCH, SCOUT, ATTACK, WAIT_END, RESULT }

    private var state = S.HOME
    private var skips = 0
    private var idle = 0
    private var lastKnown = 0L
    private var battleStart = 0L
    private var plan: Planner.Plan? = null
    private var lastGold: Int? = null
    private var lastElixir: Int? = null

    fun start(ctx: Context) {
        if (running) return
        val app = ctx.applicationContext
        Templates.init(app)
        running = true
        state = S.HOME
        skips = 0
        idle = 0
        lastKnown = System.currentTimeMillis()
        // The bot looks at the screen: the game must be in front, not this app.
        try {
            val launch = app.packageManager.getLaunchIntentForPackage("com.supercell.clashofclans")
            if (launch != null) {
                launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(launch)
                BotLog.i("بازی را باز می‌کنم؛ اگر باز نشد خودت Clash of Clans را باز کن")
            } else {
                BotLog.e("Clash of Clans پیدا نشد؛ خودت بازی را باز کن")
            }
        } catch (e: Throwable) {
            BotLog.e("باز کردن بازی ناموفق: " + (e.message ?: ""))
        }
        thread = Thread { loop(app) }.also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        running = false
        statusText = "متوقف"
    }

    private fun now() = System.currentTimeMillis()

    private fun sleep(ms: Long) {
        var left = ms
        while (left > 0 && running) {
            val s = Math.min(left, 200L)
            try { Thread.sleep(s) } catch (_: InterruptedException) { }
            left -= s
        }
    }

    private fun find(name: String, thr: Float = 0.8f): Templates.Hit? = FrameStore.use { Templates.find(it, name, thr) }

    private fun tapHit(h: Templates.Hit) {
        TouchService.tap(h.fx, h.fy)
        lastKnown = now()
        idle = 0
    }

    private fun loop(ctx: Context) {
        BotLog.i("حلقهٔ کشت شروع شد")
        try {
            val needed = listOf("attack_home", "find_match", "next_base", "return_home")
            val missing = needed.filter { !Templates.hasTemplate(it) }
            if (missing.isNotEmpty()) {
                BotLog.e("اول در صفحهٔ «آموزش» این‌ها را یاد بده: " + missing.joinToString(", "))
                running = false
                return
            }
            if (Templates.point("deploy_1") == null || Templates.point("troop_1") == null) {
                BotLog.e("اول نقطهٔ نیروها (troop_1) و نقطهٔ فرود (deploy_1) را یاد بده")
                running = false
                return
            }
            if (!TouchService.connected()) {
                BotLog.e("سرویس لمس (دسترسی‌پذیری) فعال نیست")
                running = false
                return
            }
            sleep(4000)
            while (running) {
                if (FrameStore.age() > 5000L) {
                    statusText = "تصویر نمی‌آید"
                    BotLog.e("تصویر از بازی نمی‌آید؛ دریافت تصویر را دوباره شروع کن")
                    sleep(2000)
                    continue
                }
                step(ctx)
            }
        } catch (e: Throwable) {
            BotLog.e("خطای ربات: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            running = false
            statusText = "متوقف"
            Recorder.saveLog(ctx)
            BotLog.i("حلقهٔ کشت تمام شد")
        }
    }

    private fun step(ctx: Context) {
        when (state) {
            S.HOME -> {
                statusText = "صفحهٔ اصلی"
                val h = find("attack_home")
                if (h != null) {
                    tapHit(h)
                    state = S.SEARCH
                    sleep(1500)
                } else {
                    // Maybe a battle result or a window is still on the screen.
                    find("return_home")?.let { tapHit(it); sleep(1500) }
                    waitOrRecover()
                }
            }
            S.SEARCH -> {
                statusText = "جست‌وجوی حریف"
                val h = find("find_match")
                if (h != null) {
                    tapHit(h)
                    state = S.SCOUT
                    skips = 0
                    sleep(3500)
                } else {
                    waitOrRecover()
                }
            }
            S.SCOUT -> scout(ctx)
            S.ATTACK -> {
                statusText = "حمله"
                deploy(ctx)
                battleStart = now()
                attacks++
                state = S.WAIT_END
            }
            S.WAIT_END -> waitEnd(ctx)
            S.RESULT -> {
                statusText = "نتیجه"
                val h = find("return_home")
                if (h != null) {
                    finishAttack(ctx)
                    tapHit(h)
                    state = S.HOME
                    sleep(3000)
                } else {
                    waitOrRecover()
                }
            }
        }
    }

    /** Writes down how the attack went (the destruction percent is read from the result screen when it was taught). */
    private fun finishAttack(ctx: Context) {
        val p = plan ?: return
        val percent = readRect("result_percent")
        BotLog.i("نتیجهٔ حمله: " + (percent?.toString() ?: "؟") + "٪")
        Learner.record(ctx, p.entries, p.viaAi, p.reason, percent, lastGold, lastElixir)
        plan = null
    }

    private fun scout(ctx: Context) {
        statusText = "بررسی بیس"
        val next = find("next_base")
        if (next == null) {
            waitOrRecover()
            sleep(400)
            return
        }
        lastKnown = now()
        idle = 0
        val gold = readRect("gold")
        val elixir = readRect("elixir")
        val dark = readRect("dark")
        val ok = (gold == null || gold >= Config.minGold(ctx)) &&
            (elixir == null || elixir >= Config.minElixir(ctx)) &&
            (dark == null || dark >= Config.minDark(ctx))
        BotLog.i("بیس: طلا " + (gold ?: "؟") + " | اکسیر " + (elixir ?: "؟") + " | تیره " + (dark ?: "؟") + (if (ok) "  ← حمله" else "  ← بعدی"))
        if (ok || skips >= Config.maxSkips(ctx)) {
            if (!ok) BotLog.i("سقف رد کردن رسید؛ به این بیس حمله می‌کنم")
            // The AI looks at the base (only for bases that passed the loot test, to save the free quota).
            statusText = "هوش مصنوعی بیس را بررسی می‌کند"
            val frameCopy = FrameStore.copy()
            val p = Planner.plan(ctx, frameCopy)
            frameCopy?.recycle()
            if (!p.attack && skips < Config.maxSkips(ctx)) {
                BotLog.i("هوش مصنوعی: این بیس مناسب نیست؛ بعدی")
                skips++
                tapHit(next)
                sleep(2000)
                return
            }
            plan = p
            lastGold = gold
            lastElixir = elixir
            state = S.ATTACK
            return
        }
        skips++
        tapHit(next)
        sleep(2000)
    }

    private fun readRect(name: String): Int? {
        val r = Templates.rect(name) ?: return null
        val crop = FrameStore.use { Ocr.cropOf(it, r) } ?: return null
        return Ocr.readNumber(crop)
    }

    private fun deploy(ctx: Context) {
        val every = (1..6).mapNotNull { Templates.point("deploy_$it") }
        val chosen = plan?.entries?.mapNotNull { Templates.point("deploy_$it") } ?: emptyList()
        val points = if (chosen.isNotEmpty()) chosen else every
        if (points.isEmpty()) {
            BotLog.e("نقطهٔ فرود تعریف نشده")
            running = false
            return
        }
        val taps = Config.tapsPerTroop(ctx)
        val gap = Config.tapGapMs(ctx).toLong()
        for (i in 1..6) {
            if (!running) return
            val slot = Templates.point("troop_$i") ?: continue
            TouchService.tap(slot)
            sleep(250)
            for (k in 0 until taps) {
                if (!running) return
                TouchService.tap(points[k % points.size], 40L)
                sleep(gap)
            }
        }
        // Siege machine and heroes: one touch at the first place.
        for (name in listOf("siege_1", "hero_1", "hero_2")) {
            val slot = Templates.point(name) ?: continue
            if (!running) return
            TouchService.tap(slot)
            sleep(250)
            TouchService.tap(points[0], 40L)
            sleep(300)
        }
        BotLog.i("نیروها گذاشته شدند")
    }

    private fun waitEnd(ctx: Context) {
        statusText = "نبرد در جریان"
        val limit = Config.maxBattleSec(ctx) * 1000L
        while (running && now() - battleStart < limit) {
            sleep(1000)
            val h = find("return_home")
            if (h != null) {
                finishAttack(ctx)
                tapHit(h)
                state = S.HOME
                sleep(3000)
                return
            }
        }
        if (!running) return
        BotLog.i("زمان نبرد تمام شد؛ پایان نبرد")
        find("end_battle")?.let {
            tapHit(it)
            sleep(900)
            find("end_confirm")?.let { c -> tapHit(c) }
        }
        state = S.RESULT
        sleep(2000)
    }

    /** When nothing known is on the screen for a long time: close a window, else press back. */
    private fun waitOrRecover() {
        idle++
        if (idle % 5 == 1) {
            val want = when (state) {
                S.HOME -> "attack_home"
                S.SEARCH -> "find_match"
                S.SCOUT -> "next_base"
                else -> "return_home"
            }
            val sc = Templates.lastScore(want)
            BotLog.i("منتظر «" + want + "» هستم؛ نزدیک‌ترین شباهت " + (if (sc < 0f) "؟" else String.format("%.2f", sc)) + " (لازم ۰٫۸۰)")
        }
        sleep(800)
        if (now() - lastKnown > 25000L) {
            lastKnown = now()
            val ok = find("ok_button")
            if (ok != null) {
                BotLog.i("پنجره بسته شد (ok)")
                TouchService.tap(ok.fx, ok.fy)
            } else {
                BotLog.i("صفحهٔ ناشناس؛ دکمهٔ بازگشت")
                TouchService.back()
            }
            sleep(1500)
        }
    }
}
