package com.papergomoku.model

import kotlin.math.abs

/**
 * 与 Rapfi 内部坐标一致的棋局表示：
 * x 为列（0 起，从左到右），y 为行（0 起，从下到上）。
 * 界面上第 1 行在最下方，坐标名称为「列字母 + (y + 1)」，例如 H8。
 */
class GameState(
    var cols: Int = DEFAULT_SIZE,
    var rows: Int = DEFAULT_SIZE
) {
    private var cells: Array<IntArray> = Array(rows) { IntArray(cols) }
    val history: MutableList<Move> = ArrayList()

    var toMove: Int = BLACK
        set(value) {
            if (field != value) {
                field = value
                version++
            }
        }

    var entryColor: Int = BLACK

    var strength: Strength = Strength.STRONGEST

    /** 每次棋局内容或分析方变化时递增，用于丢弃过期的 AI 结果。 */
    var version: Long = 0L
        internal set

    init {
        require(validSize(cols) && validSize(rows)) { "棋盘尺寸必须在 $MIN_SIZE–$MAX_SIZE 之间" }
    }

    fun stoneAt(x: Int, y: Int): Int {
        if (!inBoard(x, y)) return EMPTY
        return cells[y][x]
    }

    fun inBoard(x: Int, y: Int): Boolean = x in 0 until cols && y in 0 until rows

    fun isFull(): Boolean = history.size >= cols * rows

    fun place(x: Int, y: Int, color: Int): Boolean {
        if (!inBoard(x, y) || cells[y][x] != EMPTY) return false
        require(color == BLACK || color == WHITE)
        cells[y][x] = color
        history.add(Move(x, y, color))
        version++
        return true
    }

    fun undo(): Move? {
        if (history.isEmpty()) return null
        val move = history.removeAt(history.lastIndex)
        cells[move.y][move.x] = EMPTY
        version++
        return move
    }

    /** 移除指定位置最近录入的一颗棋子（长按纠错），保持其它棋子的先后次序。 */
    fun removeAt(x: Int, y: Int): Boolean {
        if (!inBoard(x, y)) return false
        val index = history.indexOfLast { it.x == x && it.y == y }
        if (index < 0) return false
        history.removeAt(index)
        rebuildCells()
        version++
        return true
    }

    fun clear() {
        history.clear()
        rebuildCells()
        version++
    }

    fun changeSize(newCols: Int, newRows: Int) {
        require(validSize(newCols) && validSize(newRows)) { "棋盘尺寸必须在 $MIN_SIZE–$MAX_SIZE 之间" }
        cols = newCols
        rows = newRows
        history.clear()
        rebuildCells()
        version++
    }

    fun stones(): List<Move> = history.toList()

    fun countColor(color: Int): Int = history.count { it.color == color }
    fun lastMove(): Move? = history.lastOrNull()
    fun isGameOver(): Boolean = findWinLine() != null || isFull()
    fun winnerColor(): Int? = findWinLine()?.firstOrNull()?.color

    /** 复制当前棋局（不含分析任务状态），用于历史局面重建与后台分析。 */
    fun copyState(): GameState {
        val copy = GameState(cols, rows)
        copy.toMove = toMove
        copy.entryColor = entryColor
        copy.strength = strength
        for (m in history) copy.place(m.x, m.y, m.color)
        copy.version = 0L
        return copy
    }

    /** 返回所有组成五连（含长连）的棋子坐标；没有五连时返回 null。 */
    fun findWinLine(): List<Move>? {
        val directions = arrayOf(
            intArrayOf(1, 0),
            intArrayOf(0, 1),
            intArrayOf(1, 1),
            intArrayOf(1, -1)
        )
        for (move in history) {
            val color = move.color
            if (cells[move.y][move.x] != color) continue
            for (dir in directions) {
                val prevX = move.x - dir[0]
                val prevY = move.y - dir[1]
                if (stoneAt(prevX, prevY) == color) continue // 只从连线起点开始统计

                val line = ArrayList<Move>()
                var x = move.x
                var y = move.y
                while (inBoard(x, y) && cells[y][x] == color) {
                    line.add(Move(x, y, color))
                    x += dir[0]
                    y += dir[1]
                }
                if (line.size >= 5) return line
            }
        }
        return null
    }

    fun describe(): String {
        val win = findWinLine()
        val turnName = colorName(toMove)
        val entryName = colorName(entryColor)
        return buildString {
            append("第 ${history.size} 手 · 轮到").append(turnName)
            append(" · 录入").append(entryName)
            if (win != null) append(" · ").append(colorName(win.first().color)).append("五连")
        }
    }

    fun serialize(): String {
        val moves = history.joinToString(";") { "${it.x},${it.y},${it.color}" }
        return "$cols,$rows,$toMove,$entryColor,${strength.name}|$moves"
    }

    private fun rebuildCells() {
        cells = Array(rows) { IntArray(cols) }
        for (m in history) {
            if (inBoard(m.x, m.y)) cells[m.y][m.x] = m.color
        }
    }

    companion object {
        const val BLACK = 1
        const val WHITE = 2
        const val EMPTY = 0
        const val DEFAULT_SIZE = 15
        const val MIN_SIZE = 5
        const val MAX_SIZE = 40

        fun validSize(value: Int): Boolean = value in MIN_SIZE..MAX_SIZE

        fun colorName(color: Int): String = when (color) {
            BLACK -> "黑棋"
            WHITE -> "白棋"
            else -> "空位"
        }

        fun opponent(color: Int): Int = if (color == BLACK) WHITE else BLACK

        fun deserialize(raw: String?): GameState? {
            if (raw.isNullOrBlank()) return null
            return try {
                val parts = raw.split("|", limit = 2)
                val header = parts[0].split(",")
                if (header.size < 5) return null
                val cols = header[0].toInt()
                val rows = header[1].toInt()
                if (!validSize(cols) || !validSize(rows)) return null
                val toMove = header[2].toInt().takeIf { it == BLACK || it == WHITE } ?: BLACK
                val entryColor = header[3].toInt().takeIf { it == BLACK || it == WHITE } ?: BLACK
                val strength = runCatching { Strength.valueOf(header[4]) }.getOrDefault(Strength.STRONGEST)

                val state = GameState(cols, rows)
                state.toMove = toMove
                state.entryColor = entryColor
                state.strength = strength
                if (parts.size > 1 && parts[1].isNotBlank()) {
                    for (token in parts[1].split(";")) {
                        val p = token.split(",")
                        if (p.size != 3) return null
                        val x = p[0].toInt()
                        val y = p[1].toInt()
                        val c = p[2].toInt()
                        if (!state.place(x, y, c)) return null
                    }
                }
                state.version = 0L
                state
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class Move(val x: Int, val y: Int, val color: Int)