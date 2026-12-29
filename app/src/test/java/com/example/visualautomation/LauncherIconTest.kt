package com.example.visualautomation
import org.junit.Assert.*
import org.junit.Test
class LauncherIconTest {
    @Test fun iconAboveLabelAtDifferentScales() {
        for(h in listOf(12,22,36,48)) {
            val w=30*h
            val p=IntArray(w*w){0xff885522.toInt()}
            val label=VisualBox(8*h,12*h,12*h,13*h)
            val f=VisualFrame(w,w,p)
            assertNull(LauncherIcon.find(f,label))
            for(y in 7*h until 11*h) for(x in 8*h until 12*h) p[y*w+x]=-1
            val icon=LauncherIcon.find(f,label)!!
            assertEquals(10*h,icon.cx)
            assertTrue(icon.cy in 8*h..10*h)
        }
    }
    @Test fun edgeAndAdjacentIconAreRejected(){
        val p=IntArray(600*600)
        for(y in 140..220) for(x in 350..430) p[y*600+x]=-1
        val f=VisualFrame(600,600,p)
        assertNull(LauncherIcon.find(f,VisualBox(160,240,240,260)))
        assertNull(LauncherIcon.find(f,VisualBox(0,0,80,20)))
    }
}
