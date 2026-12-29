package com.example.visualautomation;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.accessibility.*;
import java.util.List;

/** Only consult the application's package and the window geometry. */
public final class Focus extends AccessibilityService {
    static volatile Focus current;
    @Override protected void onServiceConnected(){current=this;}
    @Override public void onAccessibilityEvent(AccessibilityEvent event){}
    @Override public void onInterrupt(){}
    @Override public void onDestroy(){if(current==this) current=null;super.onDestroy();}

    String inspect(String target,Box region){
        try{
            List<AccessibilityWindowInfo> windows=getWindows();
            AccessibilityWindowInfo app=null;
            for(AccessibilityWindowInfo win:windows){
                if(win.isFocused() && win.getType()==AccessibilityWindowInfo.TYPE_APPLICATION){
                    if(app!=null) return "有多个焦点应用";
                    app=win;
                }
            }
            if(app==null) return "未确认应用焦点";
            AccessibilityNodeInfo root=app.getRoot();
            if(root==null) return "焦点窗口身份暂不可用";
            String actual=String.valueOf(root.getPackageName());
            root.recycle();
            if(!target.equals(actual)) return "焦点属于 "+actual;
            if(region==null) return null;
            Rect bounds=new Rect();
            app.getBoundsInScreen(bounds);
            Rect goal=new Rect(region.l,region.t,region.r,region.b);
            if(!bounds.contains(goal)) return "目标超出前台应用范围";
            for(AccessibilityWindowInfo win:windows) if(win.getLayer()>app.getLayer()){
                win.getBoundsInScreen(bounds);
                if(Rect.intersects(bounds,goal)) return "其他窗口遮挡了目标区域";
            }
            return null;
        }catch(RuntimeException e){return "实时窗口查询失败 "+e.getClass().getSimpleName();}
    }
}
