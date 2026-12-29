package com.example.visualautomation.fixture;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public final class FixtureActivity extends Activity {
    static final String BETA="com.example.visualautomation.fixture.beta";
    LinearLayout layout;
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);layout.setBackgroundColor(0xfff2f6fa);
        setContentView(layout);
        if(BETA.equals(getPackageName())){
            screen("长按登记").setOnLongClickListener(v->{swipe();return true;});
        }else{
            screen("进入测试乙").setOnClickListener(v->{
                if(getPackageManager().checkSignatures(getPackageName(),BETA)!=PackageManager.SIGNATURE_MATCH){
                    screen("测试乙签名不匹配");return;
                }
                startActivityForResult(new Intent().setClassName(BETA,FixtureActivity.class.getName()),1);
            });
        }
    }
    TextView screen(String text){
        layout.removeAllViews();
        TextView title=new TextView(this);title.setText(getTitle());title.setTextSize(22);title.setPadding(0,0,0,80);
        layout.addView(title);
        TextView control=new TextView(this);control.setText(text);control.setTextSize(27);
        control.setGravity(Gravity.CENTER);control.setPadding(18,60,18,60);control.setTextColor(0xff132b47);
        control.setBackgroundColor(0xffd0eeef);
        layout.addView(control,new LinearLayout.LayoutParams(-1,-2));return control;
    }
    void swipe(){
        screen("上滑继续").setOnTouchListener(new View.OnTouchListener(){
            float start;
            public boolean onTouch(View view,MotionEvent e){
                if(e.getAction()==MotionEvent.ACTION_DOWN) start=e.getRawY();
                if(e.getAction()==MotionEvent.ACTION_UP && start-e.getRawY()>60){
                    screen("计时中");
                    layout.postDelayed(()->screen("返回测试甲").setOnClickListener(v->{setResult(RESULT_OK);finish();}),2400);
                }
                return true;
            }
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==1 && result==RESULT_OK)
            screen("保存测试记录").setOnClickListener(v->{
                getSharedPreferences("demo",0).edit().putLong("last",System.currentTimeMillis()).apply();
                screen("记录已保存");
            });
    }
}
