package com.example.visualautomation

import kotlin.random.Random

internal data class TapPoint(val x:Float, val y:Float) {
    companion object {
        fun inside(left:Int, top:Int, right:Int, bottom:Int, random:Random=Random.Default): TapPoint? {
            val w=right-left
            val h=bottom-top
            if(w<4 || h<4) return null
            val rx=minOf(10,w/10)
            val ry=minOf(10,h/10)
            if(rx==0 && ry==0) return null
            val count=(2*rx+1)*(2*ry+1)
            val n=random.nextInt(count-1)
            val i=if(n>=count/2) n+1 else n
            val dx=i%(2*rx+1)-rx
            val dy=i/(2*rx+1)-ry
            return TapPoint((left+w/2+dx).toFloat(),(top+h/2+dy).toFloat())
        }
    }
}
