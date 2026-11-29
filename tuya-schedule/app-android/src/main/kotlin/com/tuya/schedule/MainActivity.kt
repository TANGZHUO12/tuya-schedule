package com.tuya.schedule

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.tuya.ai.AiConfig
import com.tuya.ai.CommandTranslator
import com.tuya.ai.LlmClient
import com.tuya.ai.TaskParser
import com.tuya.data.MemoryRepo
import com.tuya.scheduler.*
import com.tuya.timeline.Marker
import com.tuya.timeline.TimelineLayoutBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 五色映射（测试壳固定色；涂鸦 UI 阶段换成贴纸素材） */
fun urgencyColor(u: Urgency): Color = when (u) {
    Urgency.RED -> Color(0xFFE53935)
    Urgency.ORANGE -> Color(0xFFFB8C00)
    Urgency.YELLOW -> Color(0xFFF9A825)
    Urgency.GREEN -> Color(0xFF43A047)
    Urgency.BLUE -> Color(0xFF1E88E5)
}


/**
 * 贴纸去底：从四边泛洪，只把与边缘连通的纸白变透明（内部白色保留）。
 * 用 IntArray 当栈，避免装箱，512×512 一次约 10ms。
 */
private fun loadSticker(res: android.content.res.Resources, id: Int): android.graphics.Bitmap {
    val src = android.graphics.BitmapFactory.decodeResource(res, id)
    val bmp = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    val w = bmp.width; val h = bmp.height
    val px = IntArray(w * h)
    bmp.getPixels(px, 0, w, 0, 0, w, h)

    val stack = IntArray(w * h)
    var top = 0
    val seen = BooleanArray(w * h)
    for (x in 0 until w) { stack[top++] = x; stack[top++] = (h - 1) * w + x }
    for (y in 0 until h) { stack[top++] = y * w; stack[top++] = y * w + w - 1 }

    while (top > 0) {
        val i = stack[--top]
        if (seen[i]) continue
        seen[i] = true
        val c = px[i]
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        val mn = if (r < g) (if (r < b) r else b) else (if (g < b) g else b)
        val mx = if (r > g) (if (r > b) r else b) else (if (g > b) g else b)
        if (mn < 214 || mx - mn > 24) continue
        px[i] = 0
        val x = i % w; val y = i / w
        if (x > 0 && top < stack.size) stack[top++] = i - 1
        if (x < w - 1 && top < stack.size) stack[top++] = i + 1
        if (y > 0 && top < stack.size) stack[top++] = i - w
        if (y < h - 1 && top < stack.size) stack[top++] = i + w
    }
    bmp.setPixels(px, 0, w, 0, 0, w, h)
    // 裁掉四周透明边，贴图内容自动顶边
    var minX = w; var minY = h; var maxX = -1; var maxY = -1
    for (y in 0 until h) for (x in 0 until w) {
        if ((px[y * w + x] ushr 24) != 0) {
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
        }
    }
    if (maxX > minX && maxY > minY) {
        return android.graphics.Bitmap.createBitmap(bmp, minX, minY, maxX - minX + 1, maxY - minY + 1)
    }
    return bmp
}

private data class Pocket(
    val name: String,
    val cx: Float, val cy: Float,   // 中心（屏幕虚拟坐标 0..1000）
    val w: Float, val h: Float,
)

/** 五个口袋：上排两个（回收站/色环），下排三个（时钟/说明/明天），宽约屏宽 1/6 */
private fun makePockets(): List<Pocket> {
    val w = 1000f / 6f
    val h = 118f
    return listOf(
        Pocket("回收站", 235f, 95f, w, h),
        Pocket("色环",   765f, 95f, w, h),
        Pocket("时钟",   170f, 895f, w, h),
        Pocket("说明",   500f, 895f, w, h),
        Pocket("明天",   830f, 895f, w, h),
    )
}

/** 松手后的惯性滑动：速度逐帧衰减，手感接近原生 */
private suspend fun flingScroll(velocityPxPerMs: Float, apply: (Float) -> Boolean) {
    // iOS UIScrollView 的减速曲线：v(t) = v0 * 0.998^(毫秒)
    var v = velocityPxPerMs.coerceIn(-6f, 6f)
    if (kotlin.math.abs(v) < 0.1f) return
    var last = 0L
    while (kotlin.math.abs(v) > 0.02f) {
        val now = androidx.compose.runtime.withFrameNanos { it }
        if (last != 0L) {
            val dtMs = ((now - last) / 1_000_000f).coerceIn(4f, 40f)
            if (!apply(v * dtMs)) return
            v *= Math.pow(0.9965, dtMs.toDouble()).toFloat()
        }
        last = now
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 跟随系统：不做沉浸式、不干预输入法，行为与其他 App 一致
        setContent { ScaffoldApp() }
    }
}

@Composable
fun ScaffoldApp() {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val prefs = remember { appContext.getSharedPreferences("tuya", android.content.Context.MODE_PRIVATE) }
    // 启动恢复：同一天 → 全部恢复；跨天 → 只保留草稿箱（昨天派今天的）
    val restored = remember {
        val savedDate = prefs.getString("savedDate", null)
        val raw = prefs.getString("tasks", null)
        val list = if (raw != null) com.tuya.data.TaskCodec.decode(raw) else emptyList()
        val today0 = LocalDate.now()
        if (savedDate == today0.toString()) list
        else list.filter { t ->
            val d = t.deferredOn
            t.status == TaskStatus.DEFERRED && d != null && !d.isBefore(today0.minusDays(1))
        }
    }
    val repo = remember {
        MemoryRepo(restored) { list ->
            prefs.edit()
                .putString("tasks", com.tuya.data.TaskCodec.encode(list))
                .putString("savedDate", LocalDate.now().toString())
                .apply()
        }
    }
    var settings by remember {
        mutableStateOf(
            UserSettings(
                workStart = runCatching { LocalTime.parse(prefs.getString("workStart", "09:00")) }.getOrDefault(LocalTime.of(9, 0)),
                workEnd = runCatching { LocalTime.parse(prefs.getString("workEnd", "18:00")) }.getOrDefault(LocalTime.of(18, 0)),
                showNowLine = prefs.getBoolean("showNowLine", true),
            ),
        )
    }
    val undo = remember { UndoStack() }
    var config by remember {
        mutableStateOf(
            AiConfig(
                apiKey = prefs.getString("apiKey", null) ?: BuildConfig.DEMO_KEY,
                fastModel = prefs.getString("model", null) ?: AiConfig.DeepSeek.DEFAULT_FAST_MODEL,
                fastThinking = AiConfig.ThinkingMode.entries.find { it.name == prefs.getString("thinking", "LOW") }
                    ?: AiConfig.ThinkingMode.LOW,
            ),
        )
    }
    val client = remember(config) { LlmClient(config) }
    val parser = remember(config) { TaskParser(config, client) }
    val translator = remember(config) { CommandTranslator(config, client) }

    var now by remember { mutableStateOf(LocalDateTime.now().withSecond(0).withNano(0)) }
    var version by remember { mutableIntStateOf(0) }
    val executor = remember(settings) {
        EditExecutor(repo, DayPlan(now.toLocalDate(), now), Scheduler(settings), undo).also {
            // 初始排程：不排的话画布只有轴没有块
            it.setPlan(Scheduler(settings).schedule(repo.todayTasks(), now.toLocalDate(), now))
        }
    }

    var pendingTasks by remember { mutableStateOf<List<Task>>(emptyList()) }
    var scrollToTask by remember { mutableStateOf<String?>(null) }
    var nagSticker by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var titleSticker by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var draftsSticker by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var settingsSticker by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var showNag by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var showDrafts by remember { mutableStateOf(false) }
    var detailTask by remember { mutableStateOf<Task?>(null) }
    var colorTask by remember { mutableStateOf<Task?>(null) }
    var clockTask by remember { mutableStateOf<Task?>(null) }
    var chatTask by remember { mutableStateOf<Task?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }

    /** 统一刷新：重排 + 触发重组 */
    /** 只重画，不重排。任何"执行器已经改过计划"的路径都必须用它 */
    fun repaint(msg: String? = null) {
        version++
        msg?.let { toast = it }
    }
    /** 全量重排：只用于"确认排程"和"撤销"这类需要从头算的场合 */
    fun refresh(msg: String? = null) {
        executor.setPlan(Scheduler(settings).schedule(repo.todayTasks(), now.toLocalDate(), now))
        version++
        msg?.let { toast = it }
    }
    // 跨天自动清空：App 一直开着跨过零点也能自动换新的一天
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            val today = LocalDate.now()
            if (today != executor.currentPlan.date) {
                repo.clearDay(today)
                now = LocalDateTime.of(today, LocalTime.of(9, 0))
                refresh("新的一天，今日日程已清空")
            }
        }
    }
    fun applyCmd(cmd: EditCommand) {
        // 执行器内部已按语义更新计划（改色不动时间、改时间钉住落点），
        // 这里绝不能再整表重排一次，否则用户的手动调整会被冲掉。
        val r = executor.apply(cmd)
        version++
        toast = r.message
    }

    val paper = Color(0xFFF7F2E4)
    val ink = Color(0xFF2B2B2B)
    var booting by remember { mutableStateOf(true) }
    // 启动即预加载文字贴图，供开机动画与顶栏使用
    LaunchedEffect(Unit) {
        val ctx0 = appContext
        val loaded = withContext(Dispatchers.IO) {
            listOf(
                R.drawable.sticker_title,
                R.drawable.sticker_nag,
                R.drawable.sticker_drafts,
                R.drawable.sticker_settings,
            ).map { loadSticker(ctx0.resources, it).asImageBitmap() }
        }
        titleSticker = loaded[0]; nagSticker = loaded[1]
        draftsSticker = loaded[2]; settingsSticker = loaded[3]
    }
    LaunchedEffect(Unit) {
        val t0 = System.currentTimeMillis()
        while (titleSticker == null && System.currentTimeMillis() - t0 < 1500) delay(50)
        delay(1800)
        booting = false
    }
    if (booting) {
        SplashOverlay(titleSticker)
        return
    }
    Column(Modifier.fillMaxSize().background(paper).padding(10.dp)) {
        // 顶条
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (titleSticker != null) {
                androidx.compose.foundation.Image(
                    bitmap = titleSticker!!,
                    contentDescription = "涂鸦日程",
                    modifier = Modifier.height(44.dp).width(150.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
                Spacer(Modifier.weight(1f))
            } else {
                Text("涂鸦日程", fontSize = 18.sp, color = ink, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
            // 草稿箱 / 设置：涂鸦字贴图（未加载时回退文字）
            listOf(
                Triple("草稿箱", draftsSticker) { showDrafts = true },
                Triple("设置", settingsSticker) { showSettings = true },
            ).forEach { (label, img, action) ->
                Box(
                    Modifier.height(34.dp).width(76.dp).clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { action() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (img != null) {
                        androidx.compose.foundation.Image(
                            bitmap = img, contentDescription = label,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                    } else {
                        Text(label, color = Color(0xFF5030B0), fontSize = 15.sp)
                    }
                }
            }
        }
        toast?.let {
            Text(it, fontSize = 12.sp, color = Color(0xFF5030B0), maxLines = 2)
            LaunchedEffect(it, version) { delay(4000); toast = null }
        }

        // 中轴时间线画布 + 拖拽
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val density = LocalDensity.current
            val bwPx = with(density) { maxWidth.toPx() }
            val bhPx = with(density) { maxHeight.toPx() }
            val layout = remember(version) { TimelineLayoutBuilder(settings).build(executor.currentPlan, repo) }
            // 横向 3 屏宽的可滑卷轴：色块因此宽很多；口袋固定在屏幕上，不随滑动
            val sx = bwPx / 1000f
            val sy = bhPx / 1000f
            val u = minOf(sx, sy)                              // 圆形口袋用各向较小值保持正圆
            val contentWpx = layout.canvasW * sx
            // 用浮点偏移自己管滚动：1:1 跟手，且滚动时不触发任何 layout，只重绘
            var scrollX by remember { mutableFloatStateOf(0f) }
            val maxScroll = (layout.canvasW * sx - bwPx).coerceAtLeast(0f)
            val textMeasurer = rememberTextMeasurer()
            val haptics = LocalHapticFeedback.current
            val uiScope = rememberCoroutineScope()

            fun px(vx: Int) = vx * sx                 // 内容坐标（随滚动）
            fun py(vy: Int) = vy * sy
            fun spx(v: Float) = v * sx                // 屏幕坐标（口袋层用）

            // 首次进入滚到"现在"；新增任务后滚到那个任务，避免"加了却看不到"
            LaunchedEffect(Unit) {
                val nowX = layout.markers.firstOrNull { it.kind == Marker.Kind.NOW }?.x ?: 0
                val target = (nowX * sx - bwPx / 3f).toInt()
                    .coerceIn(0, (contentWpx - bwPx).toInt().coerceAtLeast(0))
                scrollX = target.toFloat()
            }
            LaunchedEffect(scrollToTask, version) {
                val id = scrollToTask ?: return@LaunchedEffect
                val b = layout.blocks.firstOrNull { it.taskId == id }
                if (b != null) {
                    val target = (b.x * sx - bwPx / 3f).toInt()
                        .coerceIn(0, (contentWpx - bwPx).toInt().coerceAtLeast(0))
                    scrollX = target.toFloat()
                }
                scrollToTask = null
            }
            val pockets = makePockets()
            // 五张贴纸（libtv 生成，马克笔涂鸦风）
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var stickers by remember { mutableStateOf<Map<String, androidx.compose.ui.graphics.ImageBitmap>>(emptyMap()) }
            LaunchedEffect(Unit) {
                val loaded = withContext(Dispatchers.IO) {
                    mapOf(
                        "回收站" to loadSticker(ctx.resources, R.drawable.sticker_trash).asImageBitmap(),
                        "色环" to loadSticker(ctx.resources, R.drawable.sticker_ring).asImageBitmap(),
                        "时钟" to loadSticker(ctx.resources, R.drawable.sticker_clock).asImageBitmap(),
                        "说明" to loadSticker(ctx.resources, R.drawable.sticker_chat).asImageBitmap(),
                        "明天" to loadSticker(ctx.resources, R.drawable.sticker_tomorrow).asImageBitmap(),
                    )
                }
                stickers = loaded

            }
            var draggingId by remember { mutableStateOf<String?>(null) }
            var dragPos by remember { mutableStateOf(Offset.Zero) }
            var hoverPocket by remember { mutableStateOf<String?>(null) }

            // 命中区：宽度给最小触摸尺寸（短任务块画得窄，但要好按）
            fun hitBlock(p: Offset): String? {
                val gx = p.x + scrollX     // 屏幕坐标 → 内容坐标（必须加滚动偏移）
                return layout.blocks.firstOrNull { b ->
                    val left = px(b.x); val right = px(b.x + b.w)
                    val cx = (left + right) / 2f
                    val half = ((right - left) / 2f).coerceAtLeast(36f)
                    gx >= cx - half && gx <= cx + half && p.y >= py(b.y) && p.y <= py(b.y + b.h)
                }?.taskId
            }
            // 口袋命中：手势坐标是内容坐标，先减去滚动量换成屏幕坐标
            fun hitPocket(p: Offset): String? {
                return pockets.firstOrNull { k ->
                    val halfW = spx(k.w) / 2f + 18f
                    val halfH = py(k.h.toInt()) / 2f + 18f
                    kotlin.math.abs(p.x - spx(k.cx)) <= halfW && kotlin.math.abs(p.y - py(k.cy.toInt())) <= halfH
                }?.name
            }

            // 预计算：块的位置/颜色/文字一次性算好，滚动时不再逐帧测量文字（消卡顿与闪烁）
            data class Visual(
                val id: String, val left: Float, val top: Float, val w: Float, val h: Float,
                val color: Color, val lane: Int,
                val texts: List<Pair<androidx.compose.ui.text.TextLayoutResult, Offset>>,
            )
            val visuals = remember(version, layout, sx, sy, textMeasurer) {
                layout.blocks.mapNotNull { b ->
                    val task = repo.task(b.taskId) ?: return@mapNotNull null
                    val w = b.w * sx
                    val h = b.h * sy
                    val innerW = (w - 22f).toInt().coerceAtLeast(22)
                    fun m(text: String, size: Float, color: Color) = textMeasurer.measure(
                        AnnotatedString(text),
                        style = androidx.compose.ui.text.TextStyle(
                            fontSize = androidx.compose.ui.unit.TextUnit(size, androidx.compose.ui.unit.TextUnitType.Sp),
                            color = color,
                        ),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = innerW),
                    )
                    val items = mutableListOf<Pair<androidx.compose.ui.text.TextLayoutResult, Offset>>()
                    val startLabel = b.timeLabel.substringBefore("-")
                    val dur = "${task.durationMinutes}m"
                    when {
                        w >= 250f -> {
                            // 宽块：时刻 + 标题/时长/吩咐人，行距按块高压紧，保证不出框
                            val lastTop = (h - 26f).coerceAtLeast(60f)
                            val gap = ((lastTop - 26f) / b.lines.size.coerceAtLeast(1)).coerceIn(22f, 30f)
                            items += m(b.timeLabel, 10f, Color(0xFF263238)) to Offset(8f, 3f)
                            b.lines.forEachIndexed { i, t ->
                                items += m(t, 10f, Color(0xFF222222)) to Offset(8f, 26f + i * gap)
                            }
                        }
                        w >= 170f -> {
                            items += m(b.timeLabel, 10f, Color(0xFF263238)) to Offset(8f, 8f)
                            b.lines.firstOrNull()?.let { items += m(it, 11f, Color(0xFF222222)) to Offset(8f, 40f) }
                        }
                        w >= 95f -> {
                            items += m(startLabel, 9f, Color(0xFF263238)) to Offset(8f, 6f)
                            items += m(dur, 11f, Color(0xFF37474F)) to Offset(8f, 34f)
                            b.lines.firstOrNull()?.let { items += m(it, 10f, Color(0xFF222222)) to Offset(8f, 62f) }
                        }
                        w >= 68f -> {
                            items += m(startLabel, 9f, Color(0xFF263238)) to Offset(8f, 6f)
                            items += m(dur, 10f, Color(0xFF37474F)) to Offset(8f, 32f)
                        }
                        else -> items += m(dur, 9f, Color(0xFF263238)) to Offset(8f, 6f)
                    }
                    Visual(b.taskId, b.x * sx, b.y * sy, w, h, urgencyColor(task.urgency), b.lane, items)
                }
            }

            Box(Modifier.fillMaxSize()) {
            // ── 时间线卷轴：色块随轴左右滑动 ──
            // 统一手势：按下即可拖（不必等长按）；try/finally 保证异常/取消时状态一定清干净
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(layout, sx, sy) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startPos = down.position
                            val pid = down.id
                            val hitId = hitBlock(startPos)

                            // 空白处：直接滚动卷轴（带惯性）
                            if (hitId == null) {
                                var lastX = startPos.x
                                var vx = 0f
                                var lastT = System.nanoTime(); var lastMoveAt = lastT
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == pid } ?: break
                                    if (ch.changedToUpIgnoreConsumed()) { ch.consume(); break }
                                    val nowT = System.nanoTime()
                                    val dt = ((nowT - lastT) / 1_000_000f).coerceIn(8f, 50f)
                                    val sd = lastX - ch.position.x
                                    vx = (0.7f * vx + 0.3f * (sd / dt)).coerceIn(-4f, 4f)
                                    scrollX = (scrollX + sd).coerceIn(0f, maxScroll)
                                    lastX = ch.position.x
                                    lastT = nowT; lastMoveAt = nowT
                                    ch.consume()
                                }
                                if ((System.nanoTime() - lastMoveAt) / 1_000_000f > 120f) vx = 0f
                                uiScope.launch { flingScroll(vx) { d ->
    val before = scrollX
    scrollX = (scrollX + d).coerceIn(0f, maxScroll)
    scrollX != before
} }
                                return@awaitEachGesture
                            }

                            // 落在色块上：先按住一小会儿（像 iOS 拖图标），期间移动则当作滚动
                            var lastPos = startPos
                            val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == pid } ?: return@withTimeoutOrNull 3
                                    if (ch.changedToUpIgnoreConsumed()) return@withTimeoutOrNull 1
                                    if ((ch.position - startPos).getDistance() > viewConfiguration.touchSlop) {
                                        lastPos = ch.position
                                        return@withTimeoutOrNull 2
                                    }
                                }
                                @Suppress("UNREACHABLE_CODE")
                                3
                            } ?: 3

                            when (outcome) {
                                1 -> hitId?.let { tid ->
                                    repo.task(tid)?.let { detailTask = it }
                                } ?: run { toast = "点空了：hit=${'$'}hitId scrollX=${'$'}{scrollX.toInt()}" }
                                2 -> {   // 提前移动 → 当作滚动，不拖块
                                    var lastX = lastPos.x
                                    var vx = 0f
                                    var lastT = System.nanoTime(); var lastMoveAt = lastT
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == pid } ?: break
                                        if (ch.changedToUpIgnoreConsumed()) { ch.consume(); break }
                                        val nowT = System.nanoTime()
                                        val dt = ((nowT - lastT) / 1_000_000f).coerceIn(8f, 50f)
                                        val sd = lastX - ch.position.x
                                        vx = (0.7f * vx + 0.3f * (sd / dt)).coerceIn(-4f, 4f)
                                        scrollX = (scrollX + sd).coerceIn(0f, maxScroll)
                                        lastX = ch.position.x
                                        lastT = nowT; lastMoveAt = nowT
                                        ch.consume()
                                    }
                                    if ((System.nanoTime() - lastMoveAt) / 1_000_000f > 120f) vx = 0f
                                uiScope.launch { flingScroll(vx) { d ->
    val before = scrollX
    scrollX = (scrollX + d).coerceIn(0f, maxScroll)
    scrollX != before
} }
                                }
                                else -> {   // 长按成立 → 拖拽色块
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    var pocketAtDrop: String? = null
                                    draggingId = hitId
                                    dragPos = startPos
                                    try {
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull { it.id == pid } ?: break
                                            if (ch.changedToUpIgnoreConsumed()) { ch.consume(); break }
                                            dragPos = ch.position
                                            hoverPocket = hitPocket(ch.position)
                                            pocketAtDrop = hoverPocket
                                            ch.consume()
                                        }
                                    } finally {
                                        draggingId = null
                                        hoverPocket = null
                                    }
                                    val task = hitId?.let { repo.task(it) }
                                    if (task != null) when (pocketAtDrop) {
                                        "回收站" -> applyCmd(EditCommand.Drop(task.id, reason = "拖进回收站", confidence = 0.95))
                                        "色环" -> colorTask = task
                                        "时钟" -> clockTask = task
                                        "明天" -> applyCmd(EditCommand.Defer(task.id, noDate = false, reason = "拖进明天口袋", confidence = 0.95))
                                        "说明" -> chatTask = task
                                        else -> toast = "拖到四角口袋或底部「说明」才有语义"
                                    }
                                }
                            }
                        }
                    }
            ) {
                translate(left = -scrollX) {
                val axisY = py(500)
                val wsX = px(layout.markers.first { it.kind == Marker.Kind.WORK_START }.x)
                val weX = px(layout.markers.first { it.kind == Marker.Kind.WORK_END }.x)
                val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 12f))
                // 全天轴：上班前虚线、上班时段实线、下班后虚线
                drawLine(Color(0xFF9E9E9E).copy(alpha = 0.7f), Offset(px(8), axisY), Offset(wsX, axisY), 3f, pathEffect = dash)
                drawLine(Color(0xFF616161), Offset(wsX, axisY), Offset(weX, axisY), 6f, cap = StrokeCap.Round)
                drawLine(Color(0xFF9E9E9E).copy(alpha = 0.7f), Offset(weX, axisY), Offset(px(layout.canvasW - 8), axisY), 3f, pathEffect = dash)
                // 刻度（坐标是内容坐标，不按屏幕宽度钳制，否则滚动后标签会全挤到一边）
                layout.ticks.forEach { t ->
                    val x = px(t.x)
                    if (x < scrollX - 120f || x > scrollX + bwPx + 120f) return@forEach
                    drawLine(Color(0xFF888888), Offset(x, axisY - 10), Offset(x, axisY + 10), 2f)
                    val laid = textMeasurer.measure(
                        AnnotatedString(t.label),
                        style = TextStyle(fontSize = 10.sp, color = Color(0xFFBDBDBD)),
                        maxLines = 1,
                        constraints = Constraints(),
                    )
                    val tx = x - laid.size.width / 2f
                    drawText(laid, topLeft = Offset(tx, axisY + 14))
                }
                // 块（块宽 = 时长比例；第一行永远是时间）；只画视口内的块
                val vLeft = scrollX - 120f
                val vRight = scrollX + bwPx + 120f
                visuals.forEach { v ->
                    if (v.left + v.w < vLeft || v.left > vRight) return@forEach   // 视口裁剪
                    if (v.id == draggingId) {
                        drawRoundRect(
                            Color(0xFF9E9E9E).copy(alpha = 0.5f), Offset(v.left, v.top), Size(v.w, v.h),
                            CornerRadius(12f, 12f),
                            style = Stroke(3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f))),
                        )
                        return@forEach
                    }
                    val alpha = when (v.lane) { 0, 1 -> 0.22f; else -> 0.12f }
                    drawRoundRect(v.color.copy(alpha = alpha), Offset(v.left, v.top), Size(v.w, v.h), CornerRadius(14f, 14f))
                    // 边框用"彩笔"材质：粗笔触 + 圆角圆头 + 偏亮叠笔（与「现在」红线同一种做法）
                    val strokeW = if (v.lane <= 1) 8f else 6f
                    drawRoundRect(
                        v.color, Offset(v.left, v.top), Size(v.w, v.h), CornerRadius(14f, 14f),
                        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                    )
                    drawRoundRect(
                        Color.White.copy(alpha = 0.35f), Offset(v.left + 2f, v.top + 2f), Size(v.w - 4f, v.h - 4f),
                        CornerRadius(12f, 12f),
                        style = Stroke(width = 2f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                    )
                    v.texts.forEach { (laid, off) ->
                        // 水平居中，宽度受限时自动省略号
                        val cx0 = v.left + (v.w - laid.size.width) / 2f
                        drawText(laid, topLeft = Offset(cx0, v.top + off.y))
                    }
                }
                // 标记：现在指针 / 下班线 / 明天口袋
                layout.markers.forEach { m ->
                    val x = px(m.x)
                    if (x < scrollX - 160f || x > scrollX + bwPx + 160f) return@forEach
                    when (m.kind) {
                        Marker.Kind.NOW -> {
                            if (settings.showNowLine) {
                                // 彩笔粗红线：一条粗底 + 一条偏亮的叠笔，像马克笔
                                drawLine(Color(0xFFD8342C), Offset(x - 1f, 40f), Offset(x, bhPx - 70f), 11f, cap = StrokeCap.Round)
                                drawLine(Color(0xFFFF5A4D).copy(alpha = 0.55f), Offset(x + 4f, 50f), Offset(x + 4f, bhPx - 80f), 4f, cap = StrokeCap.Round)
                                drawText(
                                    textMeasurer.measure(AnnotatedString(m.label), style = TextStyle(fontSize = 12.sp, color = Color(0xFFD8342C)), maxLines = 1, constraints = Constraints()),
                                    topLeft = Offset(x + 8, 40f),
                                )
                            }
                        }
                        Marker.Kind.WORK_END -> drawText(textMeasurer.measure(AnnotatedString(m.label), style = TextStyle(fontSize = 11.sp, color = Color(0xFF9E9E9E)), maxLines = 1, constraints = Constraints()), topLeft = Offset(x - 44, bhPx - 34f))
                        Marker.Kind.WORK_START -> drawText(textMeasurer.measure(AnnotatedString(m.label), style = TextStyle(fontSize = 11.sp, color = Color(0xFF9E9E9E)), maxLines = 1, constraints = Constraints()), topLeft = Offset(x - 44, bhPx - 34f))
                        Marker.Kind.POCKET -> drawText(textMeasurer.measure(AnnotatedString(m.label), style = TextStyle(fontSize = 12.sp), maxLines = 1, constraints = Constraints()), topLeft = Offset(x - 30, axisY - 44f))
                        else -> {}
                    }
                }
                }   // ── translate(-scrollX) 结束
            }

            // ── 固定层：五个口袋固定不动；拖拽光点也画在这里 ──
            Canvas(Modifier.fillMaxSize()) {
                pockets.forEach { p ->
                    val cw = spx(p.w)
                    val chh = py(p.h.toInt())
                    val tl = Offset(spx(p.cx) - cw / 2f, py(p.cy.toInt()) - chh / 2f)
                    val active = hoverPocket == p.name
                    // 纸片贴纸：与纸张同色填充（不出现色块）+ 一点投影 + 墨线粗描边
                    drawRoundRect(
                        Color(0x33000000), Offset(tl.x + 4f, tl.y + 6f), Size(cw, chh), CornerRadius(18f, 18f),
                    )
                    drawRoundRect(
                        if (active) Color(0xFFFFE1A6) else Color(0xFFF7F2E4),
                        tl, Size(cw, chh), CornerRadius(18f, 18f),
                    )
                    drawRoundRect(
                        Color(0xFF2B2B2B).copy(alpha = 0.9f), tl, Size(cw, chh), CornerRadius(18f, 18f),
                        style = Stroke(
                            width = if (active) 4f else 2.5f,
                            cap = StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        ),
                    )
                    // 左上角小手写标签：一句话说明这个口袋干什么（≤6 字）
                    val tip = when (p.name) {
                        "回收站" -> "不要了"
                        "色环" -> "分急缓"
                        "时钟" -> "改时间"
                        "说明" -> "说两句"
                        "明天" -> "放明天"
                        else -> ""
                    }
                    if (tip.isNotEmpty()) {
                        val tipLaid = textMeasurer.measure(
                            AnnotatedString(tip),
                            style = TextStyle(fontSize = 11.sp, color = Color(0xFF2B2B2B)),
                            maxLines = 1, constraints = Constraints(),
                        )
                        val tw = tipLaid.size.width + 16f
                        val th = tipLaid.size.height + 8f
                        val tx0 = tl.x + 6f
                        val ty0 = tl.y - th + 8f
                        drawRoundRect(Color(0xFFFFF6D8), Offset(tx0, ty0), Size(tw, th), CornerRadius(8f, 8f))
                        drawRoundRect(Color(0xFF2B2B2B).copy(alpha = 0.55f), Offset(tx0, ty0), Size(tw, th), CornerRadius(8f, 8f), style = Stroke(1.5f))
                        drawText(tipLaid, topLeft = Offset(tx0 + 8f, ty0 + 4f))
                    }

                    // 贴纸按等比缩放填进按钮内部（留一点边）；未加载完先显示文字
                    val img = stickers[p.name]
                    if (img == null) {
                        val label = textMeasurer.measure(
                            AnnotatedString(p.name),
                            style = TextStyle(fontSize = 15.sp, color = Color(0xFF2B2B2B)),
                            maxLines = 1, constraints = Constraints(),
                        )
                        drawText(label, topLeft = Offset(tl.x + (cw - label.size.width) / 2f, tl.y + (chh - label.size.height) / 2f))
                    }
                    if (img != null) {
                        val pad = 10f
                        val boxW = cw - pad * 2
                        val boxH = chh - pad * 2
                        val k = minOf(boxW / img.width, boxH / img.height)
                        val dw = img.width * k
                        val dh = img.height * k
                        drawImage(
                            img,
                            dstOffset = androidx.compose.ui.unit.IntOffset(
                                (tl.x + (cw - dw) / 2f).toInt(),
                                (tl.y + (chh - dh) / 2f).toInt(),
                            ),
                            dstSize = androidx.compose.ui.unit.IntSize(dw.toInt(), dh.toInt()),
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                        )
                    }
                }
                // 拖拽中：整块色块跟着手指走（半透明幽灵块），而不是一个点
                draggingId?.let { dragId ->
                    val b = layout.blocks.firstOrNull { it.taskId == dragId }
                    val task = repo.task(dragId)
                    if (b != null && task != null) {
                        val gw = b.w * sx
                        val gh = b.h * sy
                        val center = dragPos
                        val tl = Offset(center.x - gw / 2f, center.y - gh / 2f)
                        val gcol = urgencyColor(task.urgency)
                        drawRoundRect(gcol.copy(alpha = 0.55f), tl, Size(gw, gh), CornerRadius(14f, 14f))
                        drawRoundRect(gcol, tl, Size(gw, gh), CornerRadius(14f, 14f), style = Stroke(5f))
                        val innerW = (gw - 20f).toInt().coerceAtLeast(24)
                        val l1 = textMeasurer.measure(
                            AnnotatedString(b.timeLabel),
                            style = TextStyle(fontSize = 11.sp, color = Color(0xFF1A1917)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = innerW),
                        )
                        drawText(l1, topLeft = Offset(tl.x + 10, tl.y + 8))
                        if (gw > 120f) {
                            val l2 = textMeasurer.measure(
                                AnnotatedString(task.title),
                                style = TextStyle(fontSize = 12.sp, color = Color(0xFF1A1917)),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                constraints = Constraints(maxWidth = innerW),
                            )
                            drawText(l2, topLeft = Offset(tl.x + 10, tl.y + 44))
                        }
                    }
                }
            }
            }   // ── Box 结束
        }

        // 底部：唠叨按钮
        Box(
            Modifier.fillMaxWidth().height(118.dp)
                .clip(RoundedCornerShape(24.dp))
                .clickable(
                    indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                ) { showNag = true },
            contentAlignment = Alignment.Center,
        ) {
            val nagImg = nagSticker
            if (nagImg != null) {
                androidx.compose.foundation.Image(
                    bitmap = nagImg,
                    contentDescription = "唠叨两句",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
            } else {
                Text("＋ 唠叨两句", fontSize = 18.sp, color = Color(0xFF2B2B2B), fontWeight = FontWeight.Bold)
            }
        }
    }

    // ── 弹层 ──
    if (showNag) NagDialog(
        onParse = { raw ->
            val p = parser.parse(raw, now, settings.workStart, settings.workEnd) { repo.nextId() }
            pendingTasks = p.tasks
            p.tasks
        },
        onConfirm = {
            val firstNewId = pendingTasks.firstOrNull()?.id
            pendingTasks.forEach { repo.upsert(it) }
            pendingTasks = emptyList()
            refresh("已确认 ${repo.all().size} 个任务，排程完成")
            // 新任务可能排在可视区外，自动滚过去
            scrollToTask = firstNewId
            showNag = false
        },
        onDismiss = { showNag = false },
    )
    if (showSettings) SettingsDialog(settings, config,
        onSave = { s, c ->
            settings = s; config = c
            prefs.edit()
                .putString("workStart", s.workStart.toString().take(5))
                .putString("workEnd", s.workEnd.toString().take(5))
                .putBoolean("showNowLine", s.showNowLine)
                .putString("apiKey", c.apiKey)
                .putString("model", c.fastModel)
                .putString("thinking", c.fastThinking.name)
                .apply()
            refresh("设置已保存（模型：${c.fastModel}，思考：${c.fastThinking.label}）")
            showSettings = false
        },
        onDismiss = { showSettings = false })
    detailTask?.let { t ->
        val slot = executor.currentPlan.slotOf(t.id)
        TaskDetailDialog(
            task = t,
            slotText = slot?.let { "%s-%s".format(it.start.toLocalTime().toString().take(5), it.end.toLocalTime().toString().take(5)) },
            onDismiss = { detailTask = null },
        )
    }
    if (showDrafts) DraftBoxDialog(
        drafts = repo.drafts(executor.currentPlan.date),
        onDismiss = { showDrafts = false },
    )
    if (showTime) TimeDialog(now, onSet = { now = it; refresh("模拟时钟 → ${it.toLocalTime()}（AI 的时间锚）"); showTime = false },
        onDismiss = { showTime = false })
    colorTask?.let { task ->
        ColorRingDialog(task, onPick = { u ->
            applyCmd(EditCommand.Recolor(task.id, u, reason = "拖色环改${u.label}", confidence = 1.0))
            colorTask = null
        }, onDismiss = { colorTask = null })
    }
    clockTask?.let { task ->
        // 起手位置 = 这个任务当前的开始时间（不是"现在"）
        val initial = executor.currentPlan.slotOf(task.id)?.start ?: now
        ClockDialDialog(task, settings, initial,
            onMove = { st ->
                applyCmd(EditCommand.Move(task.id, st, reason = "拖到时钟改开始时间",
                    toOvertime = st.toLocalTime().isAfter(settings.workEnd)))
                clockTask = null
            },
            onDismiss = { clockTask = null })
    }
    chatTask?.let { task ->
        ChatDialog(task, translator, repo, now, settings, config,
            currentStart = executor.currentPlan.slotOf(task.id)?.start?.toLocalTime(),
            onResult = { tr ->
                if (tr.commands.isEmpty()) toast = tr.warn ?: "没听懂。试试：改成20分钟 / 调到下午3点 / 明天再说 / 加急 / 不做了"
                else {
                    val (outcomes, pending) = executor.execute(tr.commands, config.autoApply)
                    toast = outcomes.joinToString("；") { it.message }.ifBlank { "指令已暂存待确认" }
                }
                repaint()
            },
            onDismiss = { chatTask = null })
    }
}

@Composable
private fun NagDialog(
    onParse: (String) -> List<Task>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var parsed by remember { mutableStateOf<List<Task>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("唠叨两句") },
        text = {
            Column {
                TextField(text, { text = it },
                    placeholder = { Text("想到啥说啥：张总让我周五前出报告初稿，急…") },
                    modifier = Modifier.fillMaxWidth().height(110.dp))
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            // AI 调用必须离开主线程，否则必然 NetworkOnMainThread 失败
                            parsed = withContext(Dispatchers.IO) { onParse(text) }
                            busy = false
                        }
                    }) { Text(if (busy) "解析中…" else "解析") }

                }
                parsed.forEach { t ->
                    Text("· ${t.title} ${t.durationMinutes}min ${t.urgency.label}${if (t.owner.isNotBlank()) "·" + t.owner else ""}", fontSize = 13.sp)
                }
            }
        },
        confirmButton = { Button(onClick = onConfirm, enabled = parsed.isNotEmpty()) { Text("确认排程") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("算了") } },
    )
}


/** 涂鸦纸卡底：九宫格拉伸贴图，四角不变形 */
@Composable
private fun DoodleFrame(
    modifier: Modifier = Modifier,
    frameRes: Int = R.drawable.sticker_frame,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var img by remember(frameRes) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(frameRes) {
        img = withContext(Dispatchers.IO) {
            loadSticker(ctx.resources, frameRes).asImageBitmap()
        }
    }
    androidx.compose.foundation.layout.Box(modifier) {
        val bmp = img
        if (bmp != null) {
            // 整张纸卡拉满（笔触略有拉伸，但没有九宫格接缝）
            androidx.compose.foundation.Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
            )
        }
        content()
    }
}

/** 所有弹窗统一用这个：纸卡 + 标题 + 内容 + 按钮 */
@Composable
private fun DoodleDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit = {},
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    frameRes: Int = R.drawable.sticker_frame,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismissRequest) {
        DoodleFrame(Modifier.fillMaxWidth().wrapContentHeight(), frameRes = frameRes) {
            Column(Modifier.padding(start = 46.dp, end = 46.dp, top = 42.dp, bottom = 34.dp)) {
                if (title != null) {
                    title()
                    Spacer(Modifier.height(10.dp))
                }
                if (text != null) text()
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (dismissButton != null) dismissButton()
                    confirmButton()
                }
            }
        }
    }
}


/** 任务详情：边框颜色跟随紧急度（五色纸卡） */

/** 开机动画：涂鸦日程四个字从左到右"写"出来 */
@Composable
private fun SplashOverlay(title: androidx.compose.ui.graphics.ImageBitmap?) {
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(
            1f,
            androidx.compose.animation.core.tween(
                durationMillis = 1400,
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
        )
    }
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().background(Color(0xFFF7F2E4)),
        contentAlignment = Alignment.Center,
    ) {
        if (title != null) {
            Canvas(Modifier.fillMaxWidth().height(120.dp).padding(horizontal = 36.dp)) {
                val w = size.width * progress.value
                if (w > 0f) {
                    clipRect(left = 0f, top = 0f, right = w, bottom = size.height) {
                        drawImage(
                            title,
                            dstOffset = androidx.compose.ui.unit.IntOffset(0, 0),
                            dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskDetailDialog(task: Task, slotText: String?, onDismiss: () -> Unit) {
    val frameRes = when (task.urgency) {
        Urgency.RED -> R.drawable.sticker_frame_red
        Urgency.ORANGE -> R.drawable.sticker_frame_orange
        Urgency.YELLOW -> R.drawable.sticker_frame_yellow
        Urgency.GREEN -> R.drawable.sticker_frame_green
        Urgency.BLUE -> R.drawable.sticker_frame_blue
    }
    DoodleDialog(
        onDismissRequest = onDismiss,
        frameRes = frameRes,
        title = { Text(task.title, fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (slotText != null) Text("时段：$slotText", fontSize = 14.sp)
                Text("时长：${task.durationMinutes} 分钟", fontSize = 14.sp)
                Text("紧急度：${task.urgency.label}", fontSize = 14.sp)
                Text("类型：${when (task.type) { TaskType.FOCUS -> "专注"; TaskType.COMM -> "沟通"; TaskType.ERRAND -> "杂务" }}", fontSize = 14.sp)
                if (task.owner.isNotBlank()) Text("吩咐人：${task.owner}", fontSize = 14.sp)
                task.deadline?.let { Text("截止：$it", fontSize = 14.sp) }
                if (task.note.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(task.note, fontSize = 12.sp, color = Color(0xFF7A7A7A))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

@Composable
private fun DraftBoxDialog(drafts: List<Task>, onDismiss: () -> Unit) {
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("草稿箱", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                if (drafts.isEmpty()) {
                    Text("草稿箱空空的。把任务拖到明天，它明天就会出现在这里。", fontSize = 15.sp)
                } else {
                    drafts.forEach { t ->
                        val who = if (t.owner.isNotBlank()) "（${t.owner}）" else ""
                        Text("· ${t.title}$who  ${t.urgency.label}", fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

@Composable
private fun ColorRingDialog(task: Task, onPick: (Urgency) -> Unit, onDismiss: () -> Unit) {
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("紧急度：${task.title}") },
        text = {
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                Urgency.entries.forEach { u ->
                    Box(
                        Modifier.size(46.dp).clip(CircleShape).background(urgencyColor(u)).clickable { onPick(u) },
                        contentAlignment = Alignment.Center,
                    ) { Text(u.label, color = Color.White, fontSize = 15.sp) }
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun ClockDialDialog(task: Task, settings: UserSettings, initial: LocalDateTime,
                            onMove: (LocalDateTime) -> Unit, onDismiss: () -> Unit) {
    var minutes by remember { mutableIntStateOf(initial.hour * 60 + initial.minute) }
    val hh = String.format("%02d:%02d", minutes / 60, minutes % 60)
    val endMin = minutes + task.durationMinutes
    val overtime = minutes > settings.workEnd.hour * 60 + settings.workEnd.minute
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("拖到时钟：${task.title}") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                // 翻牌式大字：横向拖动时实时刷新落点时刻
                Text(hh, fontSize = 56.sp, fontWeight = FontWeight.Black)
                Text("开始时间 ｜ 结束 = 开始 + ${task.durationMinutes}min = ${String.format("%02d:%02d", endMin / 60 % 24, endMin % 60)}",
                    fontSize = 12.sp)
                if (overtime) Text("落点在下班线后（会排进加班时段）", fontSize = 12.sp, color = Color(0xFFB26A00))
                Slider(value = minutes.toFloat(), onValueChange = { minutes = it.toInt() / 5 * 5 }, valueRange = 5f..1439f)
                Text("5 分钟吸附 ｜ 一定是改开始时间", fontSize = 11.sp, color = Color(0xFF9E9E9E))
            }
        },
        confirmButton = {
            Button(onClick = {
                onMove(LocalDateTime.of(initial.toLocalDate(), LocalTime.of(minutes / 60, minutes % 60)))
            }) { Text("落位") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("算了") } },
    )
}

@Composable
private fun ChatDialog(
    task: Task, translator: CommandTranslator, repo: MemoryRepo, now: LocalDateTime,
    settings: UserSettings, config: AiConfig, currentStart: java.time.LocalTime?,
    onResult: (CommandTranslator.Translation) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<CommandTranslator.Translation?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("说明框：${task.title}") },
        text = {
            Column {
                TextField(text, { text = it }, placeholder = { Text("这个改成20分钟，张总说要加急") },
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        // 本地快路径 0ms；走 AI 时也必须离开主线程
                        val tr = withContext(Dispatchers.IO) {
                            translator.translate(text, task.id, repo, now, settings.workStart, settings.workEnd, currentStart)
                        }
                        result = tr
                        busy = false
                        onResult(tr)
                    }
                }) { Text(if (busy) "翻译中…" else "翻译成修改") }
                result?.let { tr ->
                    Text(if (tr.viaFastPath) "快路径（0ms，未走 AI）：" else "AI翻译（${tr.elapsedMs}ms）：", fontSize = 12.sp)
                    tr.commands.forEach { c ->
                        val desc = when (c) {
                            is EditCommand.Move -> "移动 → ${c.newStart.toLocalTime()}${if (c.toOvertime) "（加班）" else ""}"
                            is EditCommand.Resize -> "时长 → ${c.minutes}min"
                            is EditCommand.Recolor -> "颜色 → ${c.urgency.label}"
                            is EditCommand.Drop -> "删除（回收站可恢复）"
                            is EditCommand.Defer -> "顺延${if (c.noDate) "（以后·蓝色）" else "（明天·草稿池）"}"
                            is EditCommand.Annotate -> "附注：${c.text}"
                        }
                        Text("· $desc ｜ ${c.reason}", fontSize = 12.sp)
                    }
                    tr.warn?.let { Text("⚠ $it", fontSize = 12.sp, color = Color(0xFFE65100)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

@Composable
private fun TimeDialog(now: LocalDateTime, onSet: (LocalDateTime) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(String.format("%02d:%02d", now.hour, now.minute)) }
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("模拟当前时间") },
        text = {
            Column {
                TextField(text, { text = it }, placeholder = { Text("15:42") })
                Text("AI 每次调用都以这个时间为锚（时间感知铁律）", fontSize = 11.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    val p = text.split(":")
                    onSet(now.toLocalDate().atTime(p[0].trim().toInt(), p.getOrElse(1) { "0" }.trim().toInt()))
                }
            }) { Text("设定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("算了") } },
    )
}

@Composable
private fun SettingsDialog(
    settings: UserSettings, config: AiConfig,
    onSave: (UserSettings, AiConfig) -> Unit, onDismiss: () -> Unit,
) {
    var ws by remember { mutableStateOf(settings.workStart.toString().take(5)) }
    var we by remember { mutableStateOf(settings.workEnd.toString().take(5)) }
    var ot by remember { mutableStateOf(settings.overtimePref.name) }
    var key by remember { mutableStateOf(config.apiKey) }
    var model by remember { mutableStateOf(config.fastModel) }
    var thinking by remember { mutableStateOf(config.fastThinking.name) }
    var ping by remember { mutableStateOf("") }
    var showNow by remember { mutableStateOf(settings.showNowLine) }
    val scope = rememberCoroutineScope()
    DoodleDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("上下班：", modifier = Modifier.width(64.dp))
                    TextField(ws, { ws = it }, modifier = Modifier.width(84.dp))
                    TextField(we, { we = it }, modifier = Modifier.width(84.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("显示「现在」红线", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = showNow, onCheckedChange = { showNow = it })
                }
                HorizontalDivider()
                Text("大模型（DeepSeek 官方接口 ${AiConfig.DeepSeek.BASE_URL}）", fontSize = 12.sp)
                TextField(key, { key = it }, placeholder = { Text("API Key（platform.deepseek.com 申请）") },
                    modifier = Modifier.fillMaxWidth())
                TextField(model, { model = it }, modifier = Modifier.fillMaxWidth())
                Text("思考档位：", fontSize = 12.sp)
                Row {
                    AiConfig.ThinkingMode.entries.forEach { m ->
                        Column(Modifier.clickable { thinking = m.name }.width(88.dp)) {
                            RadioButton(selected = thinking == m.name, onClick = { thinking = m.name })
                            Text(m.label, fontSize = 10.sp)
                        }
                    }
                }
                Text("思考模式会把 2 秒变成 2 分钟，日常排程推荐关闭或 low", fontSize = 11.sp, color = Color(0xFF9E9E9E))
                Button(onClick = {
                    val c = config.copy(apiKey = key.trim(), fastModel = model.trim(),
                        fastThinking = AiConfig.ThinkingMode.entries.find { it.name == thinking } ?: AiConfig.ThinkingMode.OFF)
                    scope.launch { ping = withContext(Dispatchers.IO) { LlmClient.ping(c) } }
                }) { Text("测试连接") }
                if (ping.isNotBlank()) Text(ping, fontSize = 11.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                fun t(s: String) = s.split(":").let { LocalTime.of(it[0].trim().toInt().coerceIn(0, 23), it.getOrElse(1) { "0" }.trim().toInt()) }
                onSave(
                    settings.copy(
                        workStart = t(ws), workEnd = t(we), showNowLine = showNow,
                        overtimePref = UserSettings.OvertimePref.entries.find { it.name == ot } ?: UserSettings.OvertimePref.ASK,
                    ),
                    config.copy(apiKey = key.trim(), fastModel = model.trim(),
                        fastThinking = AiConfig.ThinkingMode.entries.find { it.name == thinking } ?: AiConfig.ThinkingMode.OFF),
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("算了") } },
    )
}
