package com.example.visualautomation;

import android.graphics.*;
import android.hardware.display.*;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.*;
import java.nio.ByteBuffer;

/** Drain the producer continuously but only copy pixels when a session requests OCR. */
final class Frames implements AutoCloseable {
    static final class Sample {
        final long sequence,stamp;
        final Bitmap image;
        Sample(long n,long at,Bitmap data){sequence=n;stamp=at;image=data;}
    }
    private final int w,h;
    private final ImageReader reader;
    private final VirtualDisplay display;
    private Image latest;
    private long number,at;
    private boolean closed;

    Frames(MediaProjection projection,int width,int height,int dpi,Handler handler){
        w=width;h=height;
        reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,4);
        reader.setOnImageAvailableListener(this::accept,handler);
        display=projection.createVirtualDisplay("VisualAutomation",w,h,dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,handler);
        if(display==null){reader.close();throw new IllegalStateException("不能建立全屏采集");}
    }
    private synchronized void accept(ImageReader producer){
        if(closed) return;
        Image frame;
        try{frame=producer.acquireLatestImage();}catch(IllegalStateException ex){return;}
        if(frame==null) return;
        if(latest!=null) latest.close();
        latest=frame;
        at=SystemClock.elapsedRealtime();number++;
        notifyAll();
    }
    synchronized long count(){return number;}
    synchronized Sample read(long after,long timeout)throws InterruptedException{
        long until=SystemClock.elapsedRealtime()+timeout;
        while(!closed && (latest==null || number<=after)){
            long left=until-SystemClock.elapsedRealtime();
            if(left<=0) return null;
            wait(left);
        }
        if(closed) throw new InterruptedException();
        Image.Plane plane=latest.getPlanes()[0];
        if(plane.getPixelStride()!=4) throw new IllegalStateException("不支持的屏幕像素格式");
        ByteBuffer source=plane.getBuffer().duplicate();
        Bitmap bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        if(plane.getRowStride()==4*w) bmp.copyPixelsFromBuffer(source);
        else{
            ByteBuffer tight=ByteBuffer.allocateDirect(w*h*4);
            for(int i=0;i<h;i++){
                int offset=i*plane.getRowStride();
                source.limit(source.capacity()).position(offset).limit(offset+w*4);
                tight.put(source);
            }
            tight.flip();bmp.copyPixelsFromBuffer(tight);
        }
        return new Sample(number,at,bmp);
    }
    @Override public synchronized void close(){
        if(closed) return;
        closed=true;
        reader.setOnImageAvailableListener(null,null);
        display.release();
        if(latest!=null) latest.close();
        reader.close();notifyAll();
    }
}
