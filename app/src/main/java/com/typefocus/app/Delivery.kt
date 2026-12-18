package com.typefocus.app

/** Observed view state never proves the user saw or chose a label. */
internal object Delivery {
    fun timerApplies(active:Boolean, token:Long, epoch:Long)=active && token==epoch
    fun outcome(reason:String, drawn:Boolean, sampled:Boolean, current:Boolean, healthy:Boolean, gaps:Int):String =
        when {
            !drawn -> "NO_DRAW"
            reason=="flow selection" -> "SELECTION_REQUEST"
            reason=="dismissed" -> "DISMISSED"
            reason=="flow timeout" || reason=="idle timeout" ->
                if(sampled && current && healthy && gaps==0) "TIMEOUT_OBSERVED" else "TIMEOUT_UNVERIFIED"
            else -> "ENDED"
        }
}
