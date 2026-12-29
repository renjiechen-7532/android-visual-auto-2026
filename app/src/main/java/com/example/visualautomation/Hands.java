package com.example.visualautomation;

import android.accessibilityservice.*;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;
import java.util.function.Consumer;

public final class Hands extends AccessibilityService {
    static volatile Hands current;
    volatile String foreground="",before="";
    @Override protected void onServiceConnected(){current=this;}
    @Override public void onAccessibilityEvent(AccessibilityEvent e){
        if(e.getEventType()==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName()!=null){
            String next=e.getPackageName().toString();
            if(!next.equals(foreground)){before=foreground;foreground=next;}
        }
    }
    @Override public void onInterrupt(){
        Session service=Session.active;
        if(service!=null) service.pause("系统中断手势");
    }
    @Override public void onDestroy(){
        if(current==this) current=null;
        super.onDestroy();
    }
    String guard(String expected,boolean requireFocus,Box bounds){
        if(expected.isEmpty()) return "没有指定应用";
        Focus focus=Focus.current;
        if(focus!=null) return focus.inspect(expected,bounds);
        if(requireFocus) return "窗口校验服务已断开";
        return expected.equals(foreground)?null:"最近窗口事件为 "+foreground+"，前一个为 "+before;
    }
    void send(Route.Kind kind,Box area,Consumer<String> result){
        if(kind==Route.Kind.HOME){
            result.accept(performGlobalAction(GLOBAL_ACTION_HOME)?null:"系统拒绝返回桌面");
            return;
        }
        int[] pos=area.point();
        Path path=new Path();
        int x=pos[0],y=kind==Route.Kind.UP?area.b-2:pos[1];
        path.moveTo(x,y);
        if(kind==Route.Kind.UP) path.lineTo(x,area.t+2);
        int duration=kind==Route.Kind.UP?630:kind==Route.Kind.HOLD?850:96;
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path,0,duration)).build();
        if(!dispatchGesture(gesture,new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g){result.accept(null);}
            @Override public void onCancelled(GestureDescription g){result.accept("系统取消手势");}
        },null)) result.accept("无障碍手势派发失败");
    }
}
