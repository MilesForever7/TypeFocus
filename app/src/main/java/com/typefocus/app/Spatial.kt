package com.typefocus.app
internal object Spatial {
    val bands=listOf("QWERTYUIOP","ASDFGHJKL","ZXCVBNM")
    const val picker="QWERTY"
    const val headers="ABCDFGHIJKLMNOPSUVXZ"
    fun positions(headings:Int)=bands.joinToString("").filterNot { it in headers.take(headings) }
    fun vertical(headings:Int,reserved:Set<Char> = emptySet())=bands.joinToString("").filter { it-'A'>=headings && it !in reserved }
    fun grid(row:Int,col:Int)=bands.getOrNull(row)?.getOrNull(col)
    fun ready(elapsed:Long,delay:Long)=elapsed>=delay.coerceIn(1000,3000)
}
