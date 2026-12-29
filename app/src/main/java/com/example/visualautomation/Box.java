package com.example.visualautomation;

import java.util.concurrent.ThreadLocalRandom;

final class Box {
    final int l,t,r,b;
    Box(int left,int top,int right,int bottom) { l=left;t=top;r=right;b=bottom; }
    int w(){return r-l;}
    int h(){return b-t;}
    int x(){return (l+r)/2;}
    int y(){return (t+b)/2;}
    boolean inside(int width,int height){
        return l>=0 && t>=0 && r<=width && b<=height && w()>=4 && h()>=4;
    }
    boolean near(Box other){
        return other!=null && Math.abs(x()-other.x())<=Math.max(3,w()/9)
            && Math.abs(y()-other.y())<=Math.max(3,h()/7);
    }
    int[] point(){
        int dx=Math.max(1,Math.min(12,w()/7)),dy=Math.max(1,Math.min(9,h()/7));
        ThreadLocalRandom rng=ThreadLocalRandom.current();
        int a=rng.nextInt(-dx,dx+1), c=rng.nextInt(-dy,dy+1);
        if(a==0 && c==0) a=1;
        return new int[]{x()+a,y()+c};
    }
    public String toString(){return "("+l+","+t+")–("+r+","+b+")";}
}
