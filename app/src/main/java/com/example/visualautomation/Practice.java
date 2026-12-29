package com.example.visualautomation;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public final class Practice extends Activity {
    int index,step,total;
    LinearLayout page;
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        total=getIntent().getIntExtra("count",2);
        page=new LinearLayout(this);page.setGravity(Gravity.CENTER);
        page.setOrientation(LinearLayout.VERTICAL);page.setBackgroundColor(Color.WHITE);
        setContentView(page);showStep();
    }
    TextView label(String s,int sp){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(sp);v.setTextColor(0xff153647);
        v.setGravity(Gravity.CENTER);v.setPadding(0,45,0,45);
        page.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;
    }
    void showStep(){
        page.removeAllViews();
        label("离线演练",28);
        if(index==total) label("演练完成",27);
        else{
            label("第 "+(index+1)+" 项   /   共 "+total+" 项",16);
            String s=Route.LESSONS[index%2][step];
            TextView action=label(s,24);action.setBackgroundColor(0xffd0efe8);
            if(s.startsWith("长按")) action.setOnLongClickListener(v->{advance();return true;});
            else if(s.startsWith("上滑")) action.setOnTouchListener(new View.OnTouchListener(){
                float y;
                public boolean onTouch(View v,MotionEvent e){
                    if(e.getAction()==0) y=e.getRawY();
                    if(e.getAction()==1 && y-e.getRawY()>60) advance();
                    return true;
                }
            });
            else action.setOnClickListener(v->advance());
        }
        label("退出演练",17).setOnClickListener(v->finish());
    }
    void advance(){
        if(++step==4){index++;step=0;page.removeAllViews();label("离线演练",27);label("计时中",20);page.postDelayed(this::showStep,1800);}
        else showStep();
    }
    @Override protected void onStop(){
        super.onStop();
        if(Session.active!=null && index<total) Session.active.pause("已离开演练");
    }
}
