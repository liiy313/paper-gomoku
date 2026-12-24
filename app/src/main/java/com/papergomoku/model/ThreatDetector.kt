package com.papergomoku.model

import kotlin.math.abs
import kotlin.math.max

enum class ThreatKind(val label: String, val priority: Int) {
    FIVE("五连/成五点", 0),
    OPEN_FOUR("活四", 1),
    DOUBLE_FOUR("双四", 2),
    FOUR_THREE("四三", 3),
    DOUBLE_THREE("双三", 4),
    FOUR("冲四", 5),
    OPEN_THREE("活三", 6),
    SLEEP_THREE("眠三", 7)
}

data class Threat(
    val color: Int,
    val kind: ThreatKind,
    val x: Int,
    val y: Int,
    val description: String
)

data class PlacementInfo(
    val x: Int,
    val y: Int,
    val color: Int,
    val kind: ThreatKind?,
    val winning: Boolean
)

data class SideThreats(
    val color: Int,
    val threats: List<Threat>,
    val immediateWinPoints: List<Pair<Int, Int>>,
    val openFourCreationPoints: List<Pair<Int, Int>>,
    val openThreeCreationPoints: List<Pair<Int, Int>>,
    val doubleThreats: List<Threat>
) {
    val hasForcedWinNow: Boolean get() = immediateWinPoints.isNotEmpty()
}

data class TacticalAnalysis(
    val black: SideThreats,
    val white: SideThreats,
    val mustBlock: List<Pair<Int, Int>>,
    val opponentOpenFourDanger: List<Pair<Int, Int>>,
    val candidateMoves: List<PlacementInfo>,
    val boardFull: Boolean,
    val hasFiveLine: Boolean
) {
    fun side(color: Int): SideThreats = if (color == GameState.BLACK) black else white

    fun describeFor(color: Int): String {
        val side = side(color)
        val own = side.threats.filter { it.kind != ThreatKind.SLEEP_THREE }.take(6)
        val text = if (own.isEmpty()) {
            "${GameState.colorName(color)}：暂未扫描到成五/活四/活三/双威胁"
        } else {
            "${GameState.colorName(color)}：" + own.joinToString("；") { it.description }
        }
        return text
    }
}

/**
 * 纯 Kotlin 的五子棋棋型/战术扫描器（Freestyle 无禁手）。
 *
 * 它只做确定性的棋局几何与连子计算，不冒充专业搜索引擎的棋力；
 * 用途：
 *  1. 展示真实棋盘上的五连、冲四、活四、活三、眠三、双三、双四；
 *  2. 计算「必须防守」的成五点，供 UI 危险提示；
 *  3. 为引擎候选点提供战术解释，并在引擎全部不可用时作为保底（会明确标注来源）。
 *
 * 棋型识别为启发式线扫描，存在边界情形，不会伪造引擎评分或胜率。
 */
object ThreatDetector {

    private val directions = arrayOf(
        intArrayOf(1, 0),
        intArrayOf(0, 1),
        intArrayOf(1, 1),
        intArrayOf(1, -1)
    )

    fun analyze(
        cols: Int,
        rows: Int,
        stones: List<Move>,
        sideToMove: Int
    ): TacticalAnalysis {
        val board = Array(rows) { IntArray(cols) }
        for (m in stones) {
            if (m.x in 0 until cols && m.y in 0 until rows) board[m.y][m.x] = m.color
        }
        val hasFive = hasFiveLine(board, cols, rows)
        val black = scanSide(board, cols, rows, stones, GameState.BLACK)
        val white = scanSide(board, cols, rows, stones, GameState.WHITE)
        val opponent = GameState.opponent(sideToMove)
        val oppSide = if (opponent == GameState.BLACK) black else white
        val mustBlock = if (hasFive) emptyList() else oppSide.immediateWinPoints.take(8)
        val danger = if (hasFive) emptyList() else oppSide.openFourCreationPoints.take(8)
        val full = stones.size >= cols * rows
        val candidates = if (hasFive || full) emptyList() else findTacticalCandidates(board, cols, rows, stones, sideToMove)
        return TacticalAnalysis(black, white, mustBlock, danger, candidates, full, hasFive)
    }

    fun findWinningMoves(cols: Int, rows: Int, stones: List<Move>, color: Int): List<Pair<Int, Int>> {
        val board = Array(rows) { IntArray(cols) }
        for (m in stones) if (m.x in 0 until cols && m.y in 0 until rows) board[m.y][m.x] = m.color
        val result = ArrayList<Pair<Int, Int>>()
        for (y in 0 until rows) for (x in 0 until cols) {
            if (board[y][x] != GameState.EMPTY) continue
            if (wouldWin(board, cols, rows, x, y, color)) result.add(x to y)
        }
        return result
    }

    fun isWinningMove(cols: Int, rows: Int, stones: List<Move>, x: Int, y: Int, color: Int): Boolean {
        if (x !in 0 until cols || y !in 0 until rows) return false
        val board = Array(rows) { IntArray(cols) }
        for (m in stones) if (m.x in 0 until cols && m.y in 0 until rows) board[m.y][m.x] = m.color
        if (board[y][x] != GameState.EMPTY) return false
        return wouldWin(board, cols, rows, x, y, color)
    }

    fun classifyPlacement(cols: Int, rows: Int, stones: List<Move>, x: Int, y: Int, color: Int): PlacementInfo {
        val board = Array(rows) { IntArray(cols) }
        for (m in stones) if (m.x in 0 until cols && m.y in 0 until rows) board[m.y][m.x] = m.color
        return classifyAt(board, cols, rows, x, y, color)
    }

    private fun scanSide(
        board: Array<IntArray>,
        cols: Int,
        rows: Int,
        stones: List<Move>,
        color: Int
    ): SideThreats {
        val threats = ArrayList<Threat>()
        val seen = HashSet<String>()
        fun add(t: Threat) {
            val key = "${t.color}|${t.kind}|${t.x}|${t.y}|${t.description}"
            if (seen.add(key)) threats.add(t)
        }

        for (line in allLines(cols, rows)) {
            if (line.size < 5) continue
            val chars = StringBuilder(line.size + 2).append('2')
            for (p in line) {
                val c = board[p.second][p.first]
                chars.append(if (c == color) '1' else if (c == GameState.EMPTY) '0' else '2')
            }
            chars.append('2')
            val s = chars.toString()
            val lineLevel = ArrayList<Threat>()
            val lineSeenKinds = HashSet<ThreatKind>()

            // 五连（含长连）
            var idx = s.indexOf("11111")
            if (idx >= 0) {
                val pts = (max(0, idx - 1) until minOf(line.size, idx + 4)).map { line[it] }
                lineLevel.add(Threat(color, ThreatKind.FIVE, pts.first().first, pts.first().second, "已有五连"))
                lineSeenKinds.add(ThreatKind.FIVE)
            }

            // 活四：011110
            if (ThreatKind.FIVE !in lineSeenKinds) {
                var start = 0
                while (true) {
                    val i = s.indexOf("011110", start)
                    if (i < 0) break
                    val pts = (i until minOf(line.size, i + 4)).map { line[it] }
                    lineLevel.add(Threat(color, ThreatKind.OPEN_FOUR, pts[0].first, pts[0].second,
                        "活四 ${pts.joinToString("-") { Coord.name(it.first, it.second) }}"))
                    lineSeenKinds.add(ThreatKind.OPEN_FOUR)
                    start = i + 1
                }
            }

            // 冲四：5 格窗口里 4 子 + 1 空，且不属于活四
            if (ThreatKind.FIVE !in lineSeenKinds && ThreatKind.OPEN_FOUR !in lineSeenKinds) {
                var foundFour = false
                for (i in 0..(s.length - 5)) {
                    val w = s.substring(i, i + 5)
                    if (w.count { it == '1' } == 4 && w.count { it == '0' } == 1) {
                        val pts = (i until i + 5).mapNotNull { k ->
                            val li = k - 1
                            if (li in line.indices && s[k] == '1') line[li] else null
                        }
                        if (pts.isNotEmpty()) {
                            lineLevel.add(Threat(color, ThreatKind.FOUR, pts.first().first, pts.first().second,
                                "冲四 ${pts.joinToString("-") { Coord.name(it.first, it.second) }}"))
                            foundFour = true
                        }
                    }
                }
                if (foundFour) lineSeenKinds.add(ThreatKind.FOUR)
            }

            // 活三：标准可成活四的三连/跳三（含两端空间）
            if (lineSeenKinds.none { it.priority <= ThreatKind.FOUR.priority }) {
                val openThreeRegex = Regex("(?=(001110|011100|010110|011010))")
                for (m in openThreeRegex.findAll(s)) {
                    val start = m.range.first
                    val sub = m.groupValues[1]
                    // 收集这三颗/四颗中的己方棋子（不含两端空位与边界）
                    val ownPts = ArrayList<Pair<Int, Int>>()
                    for (k in sub.indices) {
                        val si = start + k
                        if (s.getOrNull(si) == '1') {
                            val li = si - 1
                            if (li in line.indices) ownPts.add(line[li])
                        }
                    }
                    if (ownPts.size >= 3) {
                        lineLevel.add(Threat(color, ThreatKind.OPEN_THREE, ownPts.first().first, ownPts.first().second,
                            "活三 ${ownPts.joinToString("-") { Coord.name(it.first, it.second) }}"))
                        lineSeenKinds.add(ThreatKind.OPEN_THREE)
                    }
                }
            }

            // 眠三：被堵住一端、仍可能冲四的三子型（启发式）
            if (lineSeenKinds.none { it.priority <= ThreatKind.OPEN_THREE.priority }) {
                val sleepRegex = Regex("(?=(211100|001112|211010|010112|210110|011012|10011|11001|10101))")
                for (m in sleepRegex.findAll(s)) {
                    val start = m.range.first
                    val sub = m.groupValues[1]
                    val ownPts = ArrayList<Pair<Int, Int>>()
                    for (k in sub.indices) {
                        val si = start + k
                        if (s.getOrNull(si) == '1') {
                            val li = si - 1
                            if (li in line.indices) ownPts.add(line[li])
                        }
                    }
                    if (ownPts.size >= 3) {
                        lineLevel.add(Threat(color, ThreatKind.SLEEP_THREE, ownPts.first().first, ownPts.first().second,
                            "眠三 ${ownPts.joinToString("-") { Coord.name(it.first, it.second) }}"))
                        lineSeenKinds.add(ThreatKind.SLEEP_THREE)
                    }
                    if (lineLevel.size > 12) break
                }
            }
            for (t in lineLevel) add(t)
        }

        // 空点落子战术扫描（只扫描已有棋子附近 2 格内）
        val candidates = findPlacementInfos(board, cols, rows, stones, color)
        val immediateWins = candidates.filter { it.kind == ThreatKind.FIVE || it.winning }.map { it.x to it.y }.distinct()
        val openFourPts = candidates.filter {
            it.kind == ThreatKind.OPEN_FOUR || it.kind == ThreatKind.DOUBLE_FOUR
        }.map { it.x to it.y }.distinct()
        val openThreePts = candidates.filter {
            it.kind == ThreatKind.OPEN_THREE
        }.map { it.x to it.y }.distinct()
        val doubles = candidates.filter {
            it.kind == ThreatKind.DOUBLE_FOUR || it.kind == ThreatKind.DOUBLE_THREE || it.kind == ThreatKind.FOUR_THREE
        }.map { info ->
            val kind = info.kind!!
            Threat(
                color, kind, info.x, info.y,
                "${Coord.name(info.x, info.y)} 可形成${kind.label}"
            )
        }.distinctBy { "${it.kind}-${it.x}-${it.y}" }
        for (t in doubles) add(t)
        // 双威胁点去重（相同锚点同类型）
        val dedupThreats = threats.distinctBy { "${it.kind}|${it.x}|${it.y}" }
            .sortedWith(compareBy<Threat> { it.kind.priority }.thenBy { it.y }.thenBy { it.x })

        return SideThreats(
            color = color,
            threats = dedupThreats,
            immediateWinPoints = immediateWins,
            openFourCreationPoints = openFourPts,
            openThreeCreationPoints = openThreePts,
            doubleThreats = doubles
        )
    }

    private fun findTacticalCandidates(
        board: Array<IntArray>,
        cols: Int,
        rows: Int,
        stones: List<Move>,
        color: Int
    ): List<PlacementInfo> {
        if (stones.isEmpty()) {
            val cx = (cols - 1) / 2
            val cy = (rows - 1) / 2
            return listOf(PlacementInfo(cx, cy, color, null, false))
        }
        return findPlacementInfos(board, cols, rows, stones, color)
            .filter { it.kind != null && it.kind != ThreatKind.SLEEP_THREE }
            .sortedWith(compareBy<PlacementInfo> { it.kind!!.priority }.thenBy { distanceToCenter(it.x, it.y, cols, rows) })
            .distinctBy { it.x to it.y }
            .take(12)
    }

    private fun findPlacementInfos(
        board: Array<IntArray>,
        cols: Int,
        rows: Int,
        stones: List<Move>,
        color: Int
    ): List<PlacementInfo> {
        if (stones.isEmpty()) return emptyList()
        // 只扫描与任意已有棋子的切比雪夫距离 ≤ 2 的空点（五子棋新落子只有在附近才有棋型意义）
        val near = Array(rows) { BooleanArray(cols) }
        for (m in stones) {
            for (dy in -2..2) for (dx in -2..2) {
                val nx = m.x + dx
                val ny = m.y + dy
                if (nx in 0 until cols && ny in 0 until rows) near[ny][nx] = true
            }
        }
        val result = ArrayList<PlacementInfo>()
        for (y in 0 until rows) for (x in 0 until cols) {
            if (!near[y][x] || board[y][x] != GameState.EMPTY) continue
            val info = classifyAt(board, cols, rows, x, y, color)
            if (info.kind != null) result.add(info)
        }
        return result.sortedWith(
            compareBy<PlacementInfo> { it.kind!!.priority }
                .thenBy { distanceToCenter(it.x, it.y, cols, rows) }
        )
    }

    private fun distanceToCenter(x: Int, y: Int, cols: Int, rows: Int): Int =
        abs(x - (cols - 1) / 2) + abs(y - (rows - 1) / 2)

    private fun classifyAt(
        board: Array<IntArray>,
        cols: Int,
        rows: Int,
        x: Int,
        y: Int,
        color: Int
    ): PlacementInfo {
        if (x !in 0 until cols || y !in 0 until rows || board[y][x] != GameState.EMPTY) {
            return PlacementInfo(x, y, color, null, false)
        }
        var fourDirs = 0
        var openFourDirs = 0
        var openThreeDirs = 0
        var sleepThreeDirs = 0
        for (dir in directions) {
            val shape = analyzeDirection(board, cols, rows, x, y, color, dir[0], dir[1])
            when (shape) {
                DirShape.FIVE -> return PlacementInfo(x, y, color, ThreatKind.FIVE, true)
                DirShape.OPEN_FOUR -> { fourDirs++; openFourDirs++ }
                DirShape.FOUR -> fourDirs++
                DirShape.OPEN_THREE -> openThreeDirs++
                DirShape.SLEEP_THREE -> sleepThreeDirs++
                DirShape.NONE -> Unit
            }
        }
        val kind = when {
            fourDirs >= 2 -> ThreatKind.DOUBLE_FOUR
            fourDirs >= 1 && openThreeDirs >= 1 -> ThreatKind.FOUR_THREE
            openFourDirs >= 1 -> ThreatKind.OPEN_FOUR
            openThreeDirs >= 2 -> ThreatKind.DOUBLE_THREE
            fourDirs >= 1 -> ThreatKind.FOUR
            openThreeDirs >= 1 -> ThreatKind.OPEN_THREE
            sleepThreeDirs >= 1 -> ThreatKind.SLEEP_THREE
            else -> null
        }
        return PlacementInfo(x, y, color, kind, false)
    }

    private enum class DirShape { FIVE, OPEN_FOUR, FOUR, OPEN_THREE, SLEEP_THREE, NONE }

    /** 以 (x,y) 为假设落子点，沿一个方向构造 9 格字符串并分类。 */
    private fun analyzeDirection(
        board: Array<IntArray>,
        cols: Int,
        rows: Int,
        x: Int,
        y: Int,
        color: Int,
        dx: Int,
        dy: Int
    ): DirShape {
        val chars = CharArray(9)
        val inBounds = BooleanArray(9)
        var ownCount = 1
        for (i in 0 until 9) {
            val k = i - 4
            if (k == 0) {
                chars[i] = '1'
                inBounds[i] = true
                continue
            }
            val px = x + dx * k
            val py = y + dy * k
            if (px !in 0 until cols || py !in 0 until rows) {
                chars[i] = '2'
                inBounds[i] = false
            } else {
                val c = board[py][px]
                inBounds[i] = true
                if (c == color) {
                    chars[i] = '1'
                    ownCount++
                } else if (c == GameState.EMPTY) {
                    chars[i] = '0'
                } else {
                    chars[i] = '2'
                }
            }
        }
        val s = String(chars)
        if (hasFive(s)) return DirShape.FIVE

        fun winningFollowUps(line: String): Int {
            var count = 0
            for (i in line.indices) {
                if (line[i] != '0') continue
                val c = line.toCharArray()
                c[i] = '1'
                if (hasFive(String(c))) count++
            }
            return count
        }

        val wins = winningFollowUps(s)
        if (wins >= 2) return DirShape.OPEN_FOUR
        if (wins == 1) return DirShape.FOUR

        // 是否能再下一手形成活四（2 个成五点）
        var canMakeOpenFour = false
        var canMakeFour = false
        for (i in s.indices) {
            if (s[i] != '0' || !inBounds[i]) continue
            val c = s.toCharArray()
            c[i] = '1'
            val next = String(c)
            if (hasFive(next)) {
                canMakeFour = true
                continue
            }
            val nextWins = winningFollowUps(next)
            if (nextWins >= 2) canMakeOpenFour = true
            if (nextWins >= 1) canMakeFour = true
        }
        if (canMakeOpenFour) return DirShape.OPEN_THREE
        if (ownCount >= 3 && canMakeFour) return DirShape.SLEEP_THREE
        return DirShape.NONE
    }

    private fun hasFive(s: String): Boolean = s.contains("11111")

    private fun wouldWin(board: Array<IntArray>, cols: Int, rows: Int, x: Int, y: Int, color: Int): Boolean {
        for (d in directions) {
            var count = 1
            var px = x + d[0]
            var py = y + d[1]
            while (px in 0 until cols && py in 0 until rows && board[py][px] == color) {
                count++; px += d[0]; py += d[1]
            }
            px = x - d[0]; py = y - d[1]
            while (px in 0 until cols && py in 0 until rows && board[py][px] == color) {
                count++; px -= d[0]; py -= d[1]
            }
            if (count >= 5) return true
        }
        return false
    }

    fun hasFiveLine(board: Array<IntArray>, cols: Int, rows: Int): Boolean {
        for (y in 0 until rows) for (x in 0 until cols) {
            val c = board[y][x]
            if (c == GameState.EMPTY) continue
            for (d in directions) {
                val px = x - d[0]
                val py = y - d[1]
                if (px in 0 until cols && py in 0 until rows && board[py][px] == c) continue
                var count = 0
                var cx = x
                var cy = y
                while (cx in 0 until cols && cy in 0 until rows && board[cy][cx] == c) {
                    count++; cx += d[0]; cy += d[1]
                }
                if (count >= 5) return true
            }
        }
        return false
    }

    /** 返回棋盘上所有长度 ≥5 的直线坐标（行、列、两条对角线）。 */
    private fun allLines(cols: Int, rows: Int): List<List<Pair<Int, Int>>> {
        val lines = ArrayList<List<Pair<Int, Int>>>()
        for (y in 0 until rows) lines.add((0 until cols).map { it to y })
        for (x in 0 until cols) lines.add((0 until rows).map { x to it })
        // ↘ 方向：从上一行或最左列开始
        for (x in 0 until cols) {
            val line = ArrayList<Pair<Int, Int>>()
            var cx = x; var cy = 0
            while (cx in 0 until cols && cy in 0 until rows) { line.add(cx to cy); cx++; cy++ }
            if (line.size >= 5) lines.add(line)
        }
        for (y in 1 until rows) {
            val line = ArrayList<Pair<Int, Int>>()
            var cx = 0; var cy = y
            while (cx in 0 until cols && cy in 0 until rows) { line.add(cx to cy); cx++; cy++ }
            if (line.size >= 5) lines.add(line)
        }
        // ↗ 方向：从最后一行或最左列开始
        for (x in 0 until cols) {
            val line = ArrayList<Pair<Int, Int>>()
            var cx = x; var cy = rows - 1
            while (cx in 0 until cols && cy >= 0) { line.add(cx to cy); cx++; cy-- }
            if (line.size >= 5) lines.add(line)
        }
        for (y in 0 until rows - 1) {
            val line = ArrayList<Pair<Int, Int>>()
            var cx = 0; var cy = y
            while (cx in 0 until cols && cy >= 0) { line.add(cx to cy); cx++; cy-- }
            if (line.size >= 5) lines.add(line)
        }
        return lines
    }

    /** 找出当前棋盘已有的五连（返回所有组成线的棋子，供赢棋展示）。 */
    fun findWinLine(cols: Int, rows: Int, history: List<Move>): List<Move>? {
        val board = Array(rows) { IntArray(cols) }
        for (m in history) if (m.x in 0 until cols && m.y in 0 until rows) board[m.y][m.x] = m.color
        for (y in 0 until rows) for (x in 0 until cols) {
            val c = board[y][x]
            if (c == GameState.EMPTY) continue
            for (d in directions) {
                val px = x - d[0]; val py = y - d[1]
                if (px in 0 until cols && py in 0 until rows && board[py][px] == c) continue
                val line = ArrayList<Move>()
                var cx = x; var cy = y
                while (cx in 0 until cols && cy in 0 until rows && board[cy][cx] == c) {
                    line.add(Move(cx, cy, c)); cx += d[0]; cy += d[1]
                }
                if (line.size >= 5) return line
            }
        }
        return null
    }
}