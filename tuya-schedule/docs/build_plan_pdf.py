# -*- coding: utf-8 -*-
"""生成《涂鸦日程 · 整体逻辑方案》PDF"""
import os
from reportlab.lib.pagesizes import A4
from reportlab.lib.units import cm, mm
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.enums import TA_LEFT, TA_CENTER
from reportlab.lib import colors
from reportlab.platypus import (
    SimpleDocTemplate, Paragraph, Spacer, Table, TableStyle,
    PageBreak, KeepTogether, HRFlowable,
)
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfbase.pdfmetrics import registerFontFamily

# ── 字体（macOS 系统字体） ──
pdfmetrics.registerFont(TTFont("HeiLight", "/System/Library/Fonts/STHeiti Light.ttc", subfontIndex=0))
pdfmetrics.registerFont(TTFont("HeiMedium", "/System/Library/Fonts/STHeiti Medium.ttc", subfontIndex=0))
registerFontFamily("HeiLight", normal="HeiLight", bold="HeiMedium")
registerFontFamily("HeiMedium", normal="HeiMedium", bold="HeiMedium")

# ── 配色（palette.cascade 输出） ──
ACCENT      = colors.HexColor("#5030b0")
HEADER_FILL = colors.HexColor("#665d42")
TEXT_MAIN   = colors.HexColor("#1a1917")
TEXT_MUTED  = colors.HexColor("#908e87")
BG_PAGE     = colors.HexColor("#f3f3f2")
BORDER      = colors.HexColor("#c2bba7")
STRIPE      = colors.HexColor("#eeedea")

PAGE_W, PAGE_H = A4
MARGIN = 2.0 * cm
CONTENT_W = PAGE_W - 2 * MARGIN

# ── 样式 ──
def st(name, size, leading, font="HeiLight", color=TEXT_MAIN, before=0, after=0,
       align=TA_LEFT, indent=0, first=0):
    return ParagraphStyle(
        name, fontName=font, fontSize=size, leading=leading, textColor=color,
        spaceBefore=before, spaceAfter=after, alignment=align,
        leftIndent=indent, firstLineIndent=first, wordWrap="CJK",
    )

S_COVER_TITLE = st("coverTitle", 32, 44, "HeiMedium", before=0, after=0)
S_COVER_SUB   = st("coverSub", 13, 22, "HeiLight", TEXT_MUTED, before=8, after=0)
S_COVER_LEAD  = st("coverLead", 11.5, 21, "HeiLight", TEXT_MAIN, before=0, after=0)
S_H1   = st("h1", 18, 27, "HeiMedium", before=0, after=10)
S_H2   = st("h2", 13, 21, "HeiMedium", before=14, after=6)
S_BODY = st("body", 10.5, 18.5, "HeiLight", before=0, after=8)
S_LEAD = st("lead", 11, 19.5, "HeiLight", TEXT_MAIN, before=0, after=10)
S_NOTE = st("note", 9, 15, "HeiLight", TEXT_MUTED, before=2, after=8)
S_TCELL = st("cell", 9.5, 15, "HeiLight", before=0, after=0)
S_THEAD = st("thead", 9.5, 15, "HeiMedium", colors.white, before=0, after=0)

def H1(t):
    return [Paragraph(t, S_H1), HRFlowable(width="100%", thickness=1.1, color=ACCENT,
            spaceBefore=0, spaceAfter=12)]

def P(t):
    return Paragraph(t, S_BODY)

def H2(t):
    return Paragraph(t, S_H2)

def table(rows, widths, header=True):
    data = []
    for i, row in enumerate(rows):
        style = S_THEAD if (header and i == 0) else S_TCELL
        data.append([Paragraph(c, style) for c in row])
    t = Table(data, colWidths=[w * CONTENT_W for w in widths], hAlign="CENTER")
    cmds = [
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
        ("LEFTPADDING", (0, 0), (-1, -1), 7),
        ("RIGHTPADDING", (0, 0), (-1, -1), 7),
        ("TOPPADDING", (0, 0), (-1, -1), 6),
        ("BOTTOMPADDING", (0, 0), (-1, -1), 6),
        ("LINEBELOW", (0, 0), (-1, -1), 0.3, BORDER),
    ]
    if header:
        cmds += [("BACKGROUND", (0, 0), (-1, 0), ACCENT)]
        for i in range(1, len(data)):
            if i % 2 == 0:
                cmds.append(("BACKGROUND", (0, i), (-1, i), STRIPE))
    t.setStyle(TableStyle(cmds))
    return t

def on_page(canvas, doc):
    canvas.saveState()
    canvas.setFont("HeiLight", 7.5)
    canvas.setFillColor(TEXT_MUTED)
    canvas.drawString(MARGIN, 1.25 * cm, "涂鸦日程 · 整体逻辑方案")
    canvas.drawRightString(PAGE_W - MARGIN, 1.25 * cm, "%d" % doc.page)
    canvas.restoreState()

story = []

# ───────────────────────── 封面 ─────────────────────────
story += [
    Spacer(1, 4.2 * cm),
    Paragraph("涂鸦日程", S_COVER_TITLE),
    Paragraph("整体逻辑方案", S_COVER_SUB),
    Spacer(1, 1.6 * cm),
    HRFlowable(width="32%", thickness=1.4, color=ACCENT, spaceBefore=0, spaceAfter=20),
    Paragraph(
        "早上嘴上唠叨一堆杂事，AI 排进一条清晰的时间线；<br/>"
        "不顺眼就拖——拖垃圾桶删除、拖色环改急缓、拖时钟改时间、拖到明天进草稿池。",
        S_COVER_LEAD),
    Spacer(1, 3.2 * cm),
    Paragraph("安卓应用 · 开源免费<br/>版本 v0.2 方案稿　2026 年 11 月", S_COVER_SUB),
    PageBreak(),
]

# ───────────────────────── 一 ─────────────────────────
story += H1("一、产品定位与三条设计原则")
story.append(Paragraph(
    "一句话：<b>打工人的早晨工作台</b>。信息入口是口语碎片，不是表单；"
    "时间线的每一次改动，都由用户的手指决定，而不是由 AI 自作主张。", S_LEAD))
story.append(Spacer(1, 4))

story.append(H2("原则一：拖拽即命令，AI 不参与关键路径"))
story.append(P(
    "拖到垃圾桶是删除、拖到色环是改紧急度、拖到时钟是改时间——这些操作全部由本地逻辑直接执行，"
    "不经过大模型，零延迟、结果确定、可复现。所谓“改得准”，靠的不是让 AI 更聪明，"
    "而是让需要准的动作根本不经过 AI。"))

story.append(H2("原则二：语言只发生在“说明框”里"))
story.append(P(
    "整个应用只有一处允许说人话：把任务拖进说明框，打一句“这个改成 20 分钟，张总说要加急”。"
    "AI 把它翻译成一份修改清单（时长 45→20、颜色 黄→红），用户看一眼点应用才生效。"
    "翻译错了，用户只是点一下“算了”，不会损失任何东西。"))

story.append(H2("原则三：AI 可以写说明，绝不能改内容"))
story.append(P(
    "改完紧急度，AI 只负责附一句话解释影响（“升红会让报告段挪到上午十点，午休不变”），"
    "不许碰任务的标题、时长、吩咐人。所有落盘动作统一由本地执行器完成。"))

story.append(Spacer(1, 6))
story.append(Paragraph("三条原则的共同指向：让用户敢乱拖。因为拖拽很快，所以撤销必须一样快——"
                       "每次改动后浮出撤销条，删除进回收站保留七天。", S_NOTE))

# ───────────────────────── 二 ─────────────────────────
story.append(Spacer(1, 10))
story += H1("二、一天的完整逻辑流程")
story.append(Paragraph(
    "一天的逻辑可以拆成五段：早晨输入、排程落位、白天微调、加班协商、晚间复盘。"
    "每一段里 AI 出现在哪个位置、有多大权限，都是事先定死的，不存在“AI 心情好多改一点”的情况。", S_LEAD))
story.append(Spacer(1, 4))

story.append(table([
    ["时点", "用户动作", "系统响应"],
    ["早晨", "点底部“唠叨两句”，把今天的事随口说一遍：谁吩咐的、要做到什么程度、急不急",
     "AI 解析成任务草稿（标题、吩咐人、时长、紧急度、类型），列成待确认清单，可逐项点改；确认后才进排程"],
    ["排程", "点“确认排程”",
     "本地排程引擎按上下班时间、午休、缓冲、优先级装箱落位；排不下的生成加班请示卡"],
    ["白天", "长按任务块拖到五个落点之一；点一下看详情；划掉表示完成",
     "确定性拖拽直接执行并连锁重排；说明框里的自然语言先翻译成指令清单再执行；AI 全程不得改动任务内容"],
    ["遇到排不下", "看加班请示卡：同意 / 不同意",
     "同意则落进下班线后的虚线区；不同意则由 AI 给出替代方案（降级完成度、顺延明天、压缩缓冲）供选择"],
    ["晚上", "看一眼今日小报（可选）",
     "AI 写一段复盘：完成几件、顺延几件、哪类任务估时偏差最大；只陈述，不布置新任务"],
], [0.11, 0.40, 0.49]))

story.append(Spacer(1, 10))
story.append(Paragraph(
    "贯穿全流程的一条铁律：<b>AI 的任何输出都是“提案”，落盘永远由本地执行器完成</b>。"
    "这意味着即使模型抽风、断网、超时，应用也不会把日程改乱。", S_NOTE))

# ───────────────────────── 三 ─────────────────────────
story += H1("三、中轴时间线：时间就是宽度")

story.append(H2("3.1 一条横轴，上下各两条泳道"))
story.append(P(
    "屏幕中央是一条横贯的时间轴，从上班时刻画到加班区末尾。轴的上方两条泳道、下方两条泳道，"
    "共四条——对应“一个人最多同时干四件事”的现实约束。任务块按时间顺序贪心落进第一条空闲泳道，"
    "先内圈上下交替，再外圈，因此视觉上自然错落、便于穿插。"))

story.append(H2("3.2 块宽严格等于预估时长"))
story.append(P(
    "任务块不是等宽卡片，宽度严格按“时长 ÷ 轴总长 × 轴宽”计算。20 分钟的任务就是 20 分钟的宽度，"
    "90 分钟的活儿自然占一大段。极短任务给一个可见下限（约合 40 分钟以下的宽度也画得出来），"
    "触摸热区再额外放大，保证画得窄但按得中。"))

story.append(H2("3.3 每个任务都带着强烈的时间标记"))
story.append(P(
    "块内第一行永远是“开始-结束”时刻（如 09:45-10:30），下面是标题、时长与紧急度、吩咐人。"
    "宽度不够时自动降级：宽块显示全部信息，中等宽度只显示时刻加标题，窄块显示开始时刻加时长，"
    "极窄只留时长——信息可以让步，时间和时长绝不让步。"))

story.append(H2("3.4 五色紧急度"))
story.append(table([
    ["颜色", "等级", "语义", "排程行为"],
    ["红", "P1 加急", "今天必须、越早越好", "抢占上午高能时段，其他块让路"],
    ["橙", "P2", "今天必须完成", "正常落位，截止前完成"],
    ["黄", "P3", "今天尽量", "排不下时进入加班请示，不硬塞"],
    ["绿", "P4", "填缝的活儿", "只允许排进碎片缝与缓冲带"],
    ["蓝", "弹性", "不急，想什么时候做就什么时候做", "不占时刻，常驻底部弹性带"],
], [0.10, 0.16, 0.36, 0.38]))
story.append(Paragraph("块边框的颜色即紧急度，扫一眼就能看出今天有几件红的。", S_NOTE))

story.append(H2("3.5 轴的边界"))
story.append(P(
    "轴从上班时刻起、到下班后预留的一小段加班区止；加班区用虚线画到屏幕右边缘，"
    "既是视觉提示也是拖放空间。当前固定为 09:00 至 19:00，后期会开放为用户可设置项。"))

# ───────────────────────── 四 ─────────────────────────
story += H1("四、拖拽语义系统")

story.append(P("五个落点，一处语言入口。每个落点的执行者和 AI 的参与程度都是明确规定好的："))
story.append(Spacer(1, 4))

story.append(table([
    ["拖到哪", "用户含义", "执行者", "AI 参与"],
    ["回收站（左上）", "不做了", "本地软删除，回收站保留七天可恢复", "无"],
    ["色环（右上）", "改紧急程度", "本地弹出五色环，点一色即改，连锁重排", "改完附一句影响说明，不改内容"],
    ["时钟（左下）", "改开始时间", "本地弹出横向时间条与翻牌大字，五分钟吸附", "无"],
    ["明天口袋（右下）", "明天或以后再说", "本地移出今天，进草稿池，不带时间", "无"],
    ["说明框（底部）", "这事得说两句", "AI 翻译成指令清单，用户确认后本地执行", "翻译，不执行"],
], [0.17, 0.20, 0.41, 0.22]))

story.append(Spacer(1, 12))
story.append(H2("4.1 时钟：只说开始时间"))
story.append(P(
    "拖到时钟后，屏幕上升起一条横向时间条和一个翻牌式大字时刻。手指横向拖动，数字实时跟随，"
    "五分钟吸附。用户改的永远是<b>开始时间</b>，结束时间由开始时间加时长自动得出。"
    "如果落点越过了下班线，界面会明确提示“将生成加班请示”，并且必须经过请示卡确认才会真正排进加班区。"))

story.append(H2("4.2 说明框：唯一的说话入口"))
story.append(P(
    "拖进说明框会弹出一张信纸样式的输入框，可打字，也可用输入法的语音转文字。"
    "高频短句（改成多少分钟、调到几点、明天再说、加急、不做了）由本地规则直接解析，"
    "零网络、零等待；只有规则匹配不到的长句才交给大模型翻译。"))

# ───────────────────────── 五 ─────────────────────────
story += H1("五、AI 的岗位与权限边界")

story.append(H2("5.1 三个岗位，没有第四个"))
story.append(table([
    ["岗位", "触发时机", "产出", "权限"],
    ["解析官", "早晨唠叨之后", "任务草稿清单", "只能产出草稿，用户确认才落地"],
    ["翻译官", "拖进说明框时", "修改指令清单（字段级）", "只能产出指令，不执行"],
    ["说明员", "改色、晚间复盘", "一句解释、一段复盘", "纯文字，无落盘权限"],
], [0.13, 0.22, 0.32, 0.33]))
story.append(Paragraph(
    "没有自由聊天，没有“还需要我帮您做什么”。AI 的每次输出要么是结构化指令，要么是纯文字说明，不存在第三种形态。", S_NOTE))

story.append(H2("5.2 硬性护栏写在代码里，不写在提示词里"))
story.append(table([
    ["护栏", "落地方式"],
    ["不得越过下班线", "下班线是排程引擎的硬边界，任何落位先过引擎校验，非法提案不展示"],
    ["不得改动已完成的任务", "已完成、已锁定的块在引擎里只读"],
    ["时长必须合理", "AI 给的时长被钳制在 5 分钟至 4 小时之间"],
    ["不得发明任务", "指令只能引用已存在的任务；引用不存在则直接拒绝"],
    ["加班必须请示", "只有显式携带“需加班请示”标记的提案才会生成请示卡，且必须用户确认"],
    ["上下文最小化", "每次只带当天任务、设置摘要与近七天调整记录，不传全部历史"],
], [0.30, 0.70]))

story.append(H2("5.3 准确度的双保险"))
story.append(P(
    "一是用足够聪明的模型（解析与翻译走同一档主力模型即可，成本极低）；"
    "二是结构化约束：输出必须是固定字段的 JSON，枚举值锁死，本地校验加钳制，"
    "失败重试两次后自动降级为手动编辑，绝不让应用卡死。"))

# ───────────────────────── 六 ─────────────────────────
story += H1("六、时间感知铁律")

story.append(P(
    "AI 每一次被调用，上下文的第一行永远是精确到分钟的当前时间与时区。"
    "任何相对时间词都必须换算成绝对时刻，并在理由里注明换算依据："))
story.append(table([
    ["用户原话", "禁止的输出", "要求的输出"],
    ["一会儿拿个快递", "“一会儿去拿”", "“约 15:50 取（现在是 15:42）”"],
    ["下午再说", "“下午处理”", "“排在 14:30（下午区间为 14:00 至 18:00）”"],
    ["周五前出初稿", "“周五前”", "“排到本周五 12 月 4 日 17:00 前完成”"],
], [0.24, 0.28, 0.48]))
story.append(Spacer(1, 10))
story.append(Paragraph(
    "这条规则同样约束本地快路径：所有解析出的时间都必须是绝对时刻，界面上显示的时刻也必须与之一致。", S_NOTE))

story.append(H2("六点一、速度：三层策略"))
story.append(table([
    ["层", "做法", "预期耗时"],
    ["第一层：本地快路径", "高频短指令用规则解析，可枚举（改成N分钟、调到X点、明天再说、加急、不做了）", "0 秒，不联网"],
    ["第二层：模型分槽", "极速槽用 flash 级模型（默认 DeepSeek-V4.1-flash）；精准槽只用于早晨解析；可选本地槽", "1 至 3 秒"],
    ["第三层：交互补偿", "翻译期间显示打字动画，指令逐条出现；低风险指令直接应用并可撤销，高风险仍弹确认", "感知不到等待"],
], [0.18, 0.58, 0.24]))
story.append(Spacer(1, 8))
story.append(Paragraph(
    "关键认知：慢的不是翻译本身（一条指令只有几百个字），而是“思考模式”。因此思考档位默认关闭，"
    "设置页明确提示“思考模式会把两秒变成两分钟，日常排程用不上”。", S_NOTE))

# ───────────────────────── 七 ─────────────────────────
story += H1("七、排程引擎的逻辑")

story.append(H2("7.1 四步装箱"))
story.append(table([
    ["步骤", "做什么", "规则"],
    ["一、分型", "把任务分成专注块、杂务、沟通块", "由解析时标注，用户可改"],
    ["二、排序", "决定谁先落位", "截止日早优先，其次紧急度，其次难事放上午，最后时长长的优先"],
    ["三、落位", "找时间缝", "专注块优先占高能时段并整块连续；杂务挂碎片缝；块间留十分钟缓冲；午休不排"],
    ["四、溢出", "排不下的部分", "生成加班请示卡，用户同意才落进虚线区"],
], [0.13, 0.30, 0.57]))

story.append(H2("7.2 长任务自动切段"))
story.append(P(
    "超过四十五分钟的专注任务会被切成多段挂在轴的不同位置，中间穿插杂务。"
    "这样既避免“一坐一上午”，也让时间线看起来有呼吸感。"))

story.append(H2("7.3 连锁重排与只读保护"))
story.append(P(
    "任何一次改动只重排受影响的部分，已完成和已锁定的块永远不动。"
    "重排是确定性的：同样的输入必然得到同样的输出，用户问“为什么排在这”时有确定的答案可讲。"))

story.append(H2("7.4 加班请示"))
story.append(P(
    "下班线之后的落位一律需要用户点头。请示卡写明“今晚需要加班约多少分钟、为的是哪件事”。"
    "不同意时不是简单拒绝，而是由 AI 给出替代方案：降低完成度、顺延到明天、或压缩缓冲硬塞，"
    "仍然是让用户点一下选择。请示卡当天十八点未处理，自动按拒绝处理并告知替代方案，不堆积成待办负担。"))

# ───────────────────────── 八 ─────────────────────────
story += H1("八、草稿池与弹性带")

story.append(P(
    "拖到明天口袋的任务离开今天的时间线，进入草稿池，不带时间。草稿池不在日常界面里晃，"
    "只在“排程时刻”出场：第二天说完新的唠叨、点确认之前，草稿池的任务会先排成一排让用户扫一眼，"
    "可以一起排进去，也可以再拖回色环或时钟调整。"))
story.append(P(
    "拖到“以后”的任务转为蓝色弹性任务，不占任何时刻，在屏幕底部的弹性带里列成一排，"
    "想什么时候做就什么时候做，做完划掉。它回答的是“这事不着急，但别忘了”。"))

story.append(H2("8.1 未来：无宽度的提示卡"))
story.append(P(
    "当前版本坚持“每个任务都必须有宽度”，因为宽度就是时间，这是排程可信的基础。"
    "后续会补一种无宽度提示卡：纯提醒、不占时长、只挂一张便签在当天，"
    "用于“记得给张总带咖啡”这类没有明确耗时的事。"))

# ───────────────────────── 九 ─────────────────────────
story += H1("九、当前实现状态")

story.append(P(
    "核心逻辑已完成并可跑：排程引擎、指令执行器、撤销栈、本地快路径、AI 解析与翻译、"
    "时间线布局器（含四泳道与时间比例宽度），并在安卓真机上完成首轮验证。"
    "当前界面是功能性测试壳（深色、无涂鸦装饰），用于验证交互手感；涂鸦视觉在后续版本统一替换。"))
story.append(table([
    ["模块", "职责", "状态"],
    ["排程引擎", "分型、排序、装箱、加班请示、连锁重排", "已实现并通过命令行验证"],
    ["指令执行器", "AI 权限的代码层落地、分级自动应用、撤销", "已实现"],
    ["AI 层", "解析官、翻译官、本地快路径、模型分槽与思考档位", "已实现，DeepSeek 接口预置"],
    ["时间线布局", "四泳道、时间比例宽度、自适应文字", "已实现并在真机验证"],
    ["测试台", "桌面命令行版本，用于快速验证逻辑", "已跑通"],
    ["涂鸦视觉", "便签、贴纸、手绘线条、动效", "未开始（下一阶段）"],
], [0.18, 0.52, 0.30]))

story.append(H2("9.1 后续路线"))
story.append(table([
    ["版本", "内容"],
    ["v0.3", "涂鸦视觉全面替换：手绘便签、五色贴纸、纸团删除动效、涂鸦指针"],
    ["v0.4", "偏好学习（默认关闭）、数据导出、时间轴范围可设置"],
    ["v0.5", "无宽度提示卡、晚间复盘小报、桌面小组件"],
    ["v1.0", "开源发布：仓库、许可证、F-Droid 上架"],
], [0.12, 0.88]))

story.append(Spacer(1, 14))
story.append(HRFlowable(width="100%", thickness=0.6, color=BORDER, spaceBefore=0, spaceAfter=12))
story.append(Paragraph(
    "本文只描述逻辑与规则，不含代码实现细节。规则一旦确定，界面可以反复更换，逻辑不需要重写。", S_NOTE))

# ── 构建 ──
OUT = "/Users/tangzhuo/Desktop/AI日程小程序/04-涂鸦日程-整体逻辑方案.pdf"
doc = SimpleDocTemplate(
    OUT, pagesize=A4,
    leftMargin=MARGIN, rightMargin=MARGIN,
    topMargin=2.0 * cm, bottomMargin=2.0 * cm,
    title="涂鸦日程 · 整体逻辑方案",
    author="涂鸦日程",
    subject="AI 排日程应用的整体逻辑与交互规则",
    creator="涂鸦日程",
)
doc.build(story, onFirstPage=on_page, onLaterPages=on_page)
print("OK:", OUT)
