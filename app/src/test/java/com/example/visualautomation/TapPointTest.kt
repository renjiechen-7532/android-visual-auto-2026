package com.example.visualautomation
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
class TapPointTest {
    @Test fun neverCenterOrOutside() {
        val r=Random(42)
        for ((w,h) in listOf(10 to 4,4 to 10,27 to 31,200 to 460,70 to 17)) {
            val points=mutableSetOf<TapPoint>()
            repeat(1000) {
                val p=TapPoint.inside(30,50,30+w,50+h,r)!!
                assertTrue(p.x>30 && p.x<30+w && p.y>50 && p.y<50+h)
                val dx=kotlin.math.abs(p.x-(30+w/2))
                val dy=kotlin.math.abs(p.y-(50+h/2))
                assertTrue(dx+dy>0 && dx<=minOf(10,w/10) && dy<=minOf(10,h/10))
                points.add(p)
            }
            assertTrue(points.size>1)
        }
        assertNull(TapPoint.inside(0,0,6,6))
    }
}
