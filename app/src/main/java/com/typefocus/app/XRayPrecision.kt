package com.typefocus.app

/** App-independent priority and geometry. No package names or app-specific IDs. */
internal object XRayPrecision {
    const val ESSENTIAL_CAPACITY=18
    fun priority(clazz:String,editable:Boolean,named:Boolean,widthDp:Float,heightDp:Float):Int {
        if(editable) return 0
        if(clazz.endsWith("Button") || clazz.endsWith("Switch") || clazz.endsWith("CheckBox") ||
            clazz.endsWith("RadioButton") || clazz.endsWith("Tab")) return 0
        if(named && heightDp<=100f && widthDp<=160f) return 1
        if(named && heightDp<=130f) return 2
        if(heightDp<=100f && widthDp<=100f) return 3
        if(named) return 4
        return 5
    }
    fun near(a:XRayBox,b:XRayBox,gap:Float)=a.expand(gap).overlaps(b)
}
