package com.example.visualautomation;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class PixelsTest {
    final Box title=new Box(157,45,278,73);
    Pixels make(int n,boolean clipped){
        int pitch=120,w=n*pitch,h=816;
        int[] rgb=new int[w*h];
        Arrays.fill(rgb,0xff333333);
        for(int y=100;y<h;y++) for(int x=0;x<w;x++){
            if((y-100+(clipped?50:0))%pitch<116 && x%pitch<116) rgb[y*w+x]=0xffabc8e8;
        }
        return new Pixels(w,h,rgb);
    }
    @Test public void gridWithoutCameraLabel(){
        for(int n=3;n<=5;n++){
            Pixels.Grid g=make(n,false).grid(title,true);
            assertEquals(n,g.columns);
            assertEquals(100,g.top);
            assertEquals(n*5-1,g.cells.size());
            assertTrue(g.cells.get(0).l>=116);
        }
    }
    @Test public void clippedRowAfterSwipe(){
        Pixels.Grid g=make(4,true).grid(title,false);
        assertTrue(g.cells.get(0).t>158);
        assertTrue(g.cells.get(0).l<5);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectFlatFrame(){
        new Pixels(480,816,new int[480*816]).grid(title,true);
    }
    @Test public void ambiguity(){
        Pixels.Search s=new Pixels.Search();
        s.consider(title,.96);assertTrue(s.unique());s.consider(title,.95);
        assertFalse(s.unique());assertTrue(s.unsure());
    }
    Pixels.Mark mark(int size,int seed){
        int[] rgb=new int[size*size];
        Random random=new Random(seed);
        Arrays.fill(rgb,0xffffffff);
        for(int y=0;y<22;y++)for(int x=0;x<22;x++){
            if(random.nextInt(3)!=0) continue;
            for(int j=(1+4*y)*size/90;j<(3+4*y)*size/90;j++)
                for(int i=(1+4*x)*size/90;i<(3+4*x)*size/90;i++) rgb[j*size+i]=0xff131313;
        }
        return new Pixels(size,size,rgb).extract(new Box(0,0,size,size),true);
    }
    @Test public void compareActualShape(){
        Pixels.Mark ref=mark(360,11);
        assertTrue(ref.compare(mark(180,11))>.9);
        assertTrue(ref.compare(mark(180,13))<.6);
    }
}
