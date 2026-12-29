package com.example.visualautomation

import kotlin.math.abs

/** Locate a compact icon immediately above a unique OCR label. No vendor or absolute screen coordinates. */
internal object LauncherIcon {
    fun find(f:VisualFrame, label:VisualBox):VisualBox? {
        val h=label.height
        val x=label.cx
        if(h<5 || label.width<=0 || label.top<2*h || label.bottom>f.height || x !in 0 until f.width) return null
        val margin=maxOf(1,h/8)
        fun contrast(a:Int,b:Int):Int = maxOf(abs((a and 255)-(b and 255)),
            abs((a shr 8 and 255)-(b shr 8 and 255)),abs((a shr 16 and 255)-(b shr 16 and 255)))
        var best=0
        var result:VisualBox?=null
        val limit=minOf(7*h,minOf(f.width,f.height)/4)
        for(size in 2*h..limit step margin) {
            val r=size/2
            if(x-r-margin<0 || x+r+margin>=f.width) continue
            for(gap in margin..h*3/2 step margin) {
                val bottom=label.top-gap
                val top=bottom-2*r
                if(top<margin) continue
                val y=top+r
                var total=0
                var good=0
                for(edge in 0..3) {
                    var hits=0
                    for(i in -4..4) {
                        val d=i*r/8
                        val a=if(edge<2) x+(if(edge==0) -r else r) else x+d
                        val b=if(edge<2) y+d else if(edge==2) top else bottom
                        val dx=if(edge<2) margin else 0
                        val dy=if(edge>=2) margin else 0
                        if(contrast(f.pixel(a-dx,b-dy),f.pixel(a+dx,b+dy))>=32) hits++
                    }
                    if(hits>=4) good++
                    total+=hits
                }
                if(good==4 && total>=23 && total>best) {
                    best=total
                    result=VisualBox(x-r,top,x+r,bottom)
                }
            }
        }
        return result
    }
}
