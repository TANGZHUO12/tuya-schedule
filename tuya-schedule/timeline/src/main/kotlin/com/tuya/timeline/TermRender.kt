package com.tuya.timeline

/**
 * 终端渲染器：把 1:1 虚拟画布布局画成固定 100x46 字符画布。
 * 中文按 2 列宽计算；画布固定尺寸，不做终端自适应（适配留给 UI 阶段）。
 */
object TermRender {
    const val W = 100
    const val H = 46

    private val grid = Array(H) { CharArray(W) { ' ' } }

    fun render(l: TimelineLayout): String {
        for (i in 0 until H) grid[i].fill(' ')
        val sy = { y: Int -> (y.toDouble() / l.canvasSize * (H - 1)).toInt().coerceIn(0, H - 1) }
        val sx = { x: Int -> (x.toDouble() / l.canvasW * (W - 1)).toInt().coerceIn(0, W - 1) }

        // 中轴
        val axisRow = sy(l.axisY)
        val overtimeX = l.markers.first { it.kind == Marker.Kind.WORK_END }.x
        for (c in 2 until W - 12) {
            val px = c * l.canvasW / (W - 1)
            grid[axisRow][c] = when {
                px >= overtimeX -> ':'      // 加班区虚线
                else -> '='
            }
        }

        // 刻度
        for (t in l.ticks) {
            putText(sx(t.x) , axisRow + 1, t.label.take(5))
            grid[axisRow][sx(t.x)] = '+'
        }

        // 午休标记
        l.markers.firstOrNull { it.kind == Marker.Kind.LUNCH }?.let {
            putText(sx(it.x) - 2, axisRow - 1, "饭")
        }

        // 块（画框 + 引线）
        for (b in l.blocks) {
            val x0 = sx(b.x); val x1 = (sx(b.x + b.w)).coerceAtMost(W - 2)
            val y0 = sy(b.y); val y1 = sy(b.y + b.h)
            val top = minOf(y0, y1); val bottom = maxOf(y0, y1)
            // 纯框，不画引线
            // 框
            for (c in x0..x1) { grid[top][c] = '-'; grid[bottom][c] = '-' }
            for (r in top..bottom) { grid[r][x0] = '|'; grid[r][x1] = '|' }
            grid[top][x0] = '+'; grid[top][x1] = '+'; grid[bottom][x0] = '+'; grid[bottom][x1] = '+'
            // 文字
            (listOf("${b.timeLabel} L${b.lane}") + b.lines).forEachIndexed { i, line ->
                putText(x0 + 2, top + 1 + i, "[${b.colorLetter}] $line", inner = x1 - x0 - 3)
            }
        }

        // 现在指针
        l.markers.firstOrNull { it.kind == Marker.Kind.NOW }?.let {
            val c = sx(it.x)
            grid[axisRow][c.coerceIn(0, W - 1)] = 'V'
            putText((c - 4).coerceAtLeast(0), axisRow - 2, it.label, inner = 12)
        }

        // 下班线 + 明天口袋
        l.markers.firstOrNull { it.kind == Marker.Kind.WORK_END }?.let {
            val c = sx(it.x)
            for (r in 0 until H) if (r != axisRow && r % 2 == 0) grid[r][c] = '!'
            putText((c - 4).coerceAtLeast(0), 1, it.label)
        }
        l.markers.firstOrNull { it.kind == Marker.Kind.POCKET }?.let {
            putText(W - 11, axisRow - 1, "明天>")
        }

        // 顶部摘要 / 底部弹性带
        val head = buildString {
            append("中轴时间线(1:1 画布)")
            l.overtimeNote?.let { append("  ⚠ $it") } // fallback plain
        }
        putText(0, 0, head, inner = W - 1)
        if (l.flexBand.isNotEmpty()) {
            putText(0, H - 1, "蓝·弹性带: " + l.flexBand.joinToString(" | "), inner = W - 1)
        }

        return grid.joinToString("\n") { String(it) } + "\n"
    }

    /** 写文字：中文按 2 列，超宽截断；inner 限制内部宽度。 */
    private fun putText(col: Int, row: Int, text: String, inner: Int = W - col) {
        if (row !in 0 until H) return
        var c = col.coerceIn(0, W - 1)
        var budget = inner.coerceAtLeast(2)
        for (ch in text) {
            val w = if (isWide(ch)) 2 else 1
            if (w > budget || c >= W) break
            grid[row][c] = ch
            c += w; budget -= w
        }
    }

    private fun isWide(ch: Char) = when (ch.code) {
        in 0x2E80..0x9FFF, in 0xF900..0xFAFF, in 0xFF00..0xFF60, in 0x3000..0x303F -> true
        else -> false
    }
}
