package com.papergomoku.model

/** 棋盘坐标名称：列用 A、B…Z、AA、AB…，行号从下往上为 1…N。 */
object Coord {
    fun columnLabel(index: Int): String {
        require(index >= 0) { "列索引不能为负数" }
        var n = index
        val sb = StringBuilder()
        while (true) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = n / 26 - 1
            if (n < 0) break
        }
        return sb.reverse().toString()
    }

    fun name(x: Int, y: Int): String = columnLabel(x) + (y + 1)
}