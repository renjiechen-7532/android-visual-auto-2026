package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AlbumVisionTest {
    private val white = 0xffffffff.toInt()
    private val dark = 0xff202020.toInt()
    private val gray = 0xff333333.toInt()
    private fun pattern(seed: Int): VisualFrame {
        val w=128
        val pixels=IntArray(w*w){white}
        val rand=Random(seed)
        for(y in 8 until 120 step 7) for(x in 8 until 120 step 7) {
            if(rand.nextInt(3)==0)for(j in y until y+4)for(i in x until x+4)pixels[j*w+i]=dark
        }
        return VisualFrame(w,w,pixels)
    }
    private fun sig(seed:Int)=AlbumVision.signature(pattern(seed),VisualBox(0,0,128,128))!!
    @Test fun uniquePhotoAfterDifferentNumbersOfNewImages() {
        val s=sig(4); val other=sig(11)
        for(i in listOf(1,2,3,5,9,15)){
            val b=VisualBox(i%4*128,i/4*128,i%4*128+128,i/4*128+128)
            val others=(0 until i).map{j->VisualBox(j%4*128,j/4*128,j%4*128+128,j/4*128+128) to other}
            assertEquals(b,AlbumVision.choose(s,others+listOf(b to s)))
        }
    }
    @Test fun rejectAmbiguityAndMissingCode(){
        val s=sig(4);val a=VisualBox(0,0,128,128);val b=VisualBox(128,0,256,128)
        assertNull(AlbumVision.choose(s,listOf(a to s,b to s)))
        assertNull(AlbumVision.choose(s,listOf(b to sig(11))))
    }
    @Test fun gridExcludesCameraAndMatchesLaterCell() {
        val w=512;val h=870;val stride=129;val top=120;val p=IntArray(w*h){gray}
        for(row in 0 until 5)for(col in 0 until 4){
            val source=pattern(if(row==3&&col==1)4 else 11)
            for(y in 0 until 124)for(x in 0 until 124){
                p[(top+row*stride+y)*w+col*stride+x]=source.pixel(x+2,y+2)
            }
        }
        val f=VisualFrame(w,h,p)
        val grid=AlbumVision.grid(f,VisualBox(190,50,325,85),VisualBox(15,205,110,233),null)!!
        val title=VisualBox(190,50,325,85)
        val noText=AlbumVision.grid(f,title,null,null)
        assertEquals(grid,noText)
        assertEquals(1,noText!!.cells.count { it.cy<249 && it.cx in 129..258 })
        assertNull(AlbumVision.grid(VisualFrame(w,h,IntArray(w*h){gray}),title,null,null))
        assertFalse(grid.cells.any{it.cx<129 && it.cy<249})
        val match=AlbumVision.choose(sig(4),grid.cells.mapNotNull{c->AlbumVision.signature(f,c)?.let{c to it}})
        assertNotNull(match)
        assertTrue(match!!.cx in 129..258 && match.cy in (top+stride*3)..(top+stride*4))
    }
}
