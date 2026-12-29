package com.example.visualautomation;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;

import static com.example.visualautomation.Route.*;

public final class Console extends Activity {
    private static final int INK=0xff17314a,TEAL=0xff04695f,SOFT=0xffe3f2ef,WHITE=Color.WHITE;
    private LinearLayout panel,root;
    private TextView state,channels,self;
    private EditText appA,appB,identifier,watch;
    private SharedPreferences prefs;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private boolean guide;
    private final Runnable refresh=new Runnable(){
        @Override public void run(){
            Session s=Session.active;
            String text=Session.status;
            if(!state.getText().toString().equals(text)) state.setText(text);
            state.setTextColor(s!=null && s.blocked()?0xffa13a27:INK);
            channels.setText("截图 "+(s==null?"未开":"已开")+"     手势 "+(Hands.current==null?"未开":"已开")+
                "     窗口 "+(Focus.current==null?"未开":"已开")+"     通知 "+(notified()?"已开":"未开"));
            ui.postDelayed(this,700);
        }
    };
    int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    GradientDrawable background(int color,int round){
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(round));return shape;
    }
    LinearLayout vertical(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    TextView text(LinearLayout group,String label,int sp,int color,boolean bold){
        TextView v=new TextView(this);v.setText(label);v.setTextColor(color);v.setTextSize(sp);
        if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(3),1);v.setPadding(0,dp(4),0,dp(5));group.addView(v);return v;
    }
    void card(String title){
        panel=vertical();panel.setBackground(background(WHITE,18));panel.setPadding(dp(16),dp(12),dp(16),dp(16));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(12);root.addView(panel,p);
        text(panel,title,19,INK,true);
    }
    void note(String s){text(panel,s,14,0xff51687d,false);}
    Button button(String label,boolean primary,Runnable action){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(15);
        b.setPadding(dp(10),dp(7),dp(10),dp(7));b.setMinHeight(dp(46));b.setElevation(0);
        b.setTextColor(primary?WHITE:TEAL);b.setBackground(background(primary?TEAL:SOFT,12));
        b.setOnClickListener(v->{try{action.run();}catch(RuntimeException e){say("操作未完成 "+e.getMessage());}});
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(7);panel.addView(b,p);return b;
    }
    EditText field(String hint,String value){
        EditText e=new EditText(this);e.setText(value);e.setHint(hint);e.setSingleLine();e.setTextSize(16);
        e.setTextColor(INK);e.setHintTextColor(0xff65778b);e.setPadding(dp(12),dp(10),dp(12),dp(10));
        e.setBackground(background(0xfff1f5f9,10));e.setMinHeight(dp(48));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(5);panel.addView(e,p);return e;
    }
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        prefs=getSharedPreferences("state",0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(0xfff0f5f7);
        scroll.setFitsSystemWindows(true);
        root=vertical();root.setPadding(dp(16),dp(18),dp(16),dp(32));scroll.addView(root);setContentView(scroll);
        text(root,"视觉自动化",28,INK,true);
        text(root,"1.0.0    /    本机识别",14,TEAL,true);
        card("运行状态");
        state=text(panel,Session.status,17,INK,true);
        channels=text(panel,"",13,TEAL,false);
        button("检查并申请权限",true,this::permissions);
        button("暂停当前任务",false,()->{if(Session.active!=null)Session.active.pause("已暂停");});
        button("恢复待机",false,()->{if(Session.active!=null)Session.active.reset();else say("请先授权全屏截图");});
        button("查看或复制报警报告",false,this::report);
        card("项目导航");
        note("填写当前桌面图标下的名称。两个图标应在同一桌面页，微信扫一扫使用桌面快捷方式。");
        appA=field("软件 A",prefs.getString("a","畅游时代"));
        appB=field("软件 B",prefs.getString("b","扫一扫"));
        identifier=field("可选编号 · 留空停在登录页","");
        identifier.setInputType(InputType.TYPE_CLASS_NUMBER);identifier.setSaveEnabled(false);
        identifier.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        button("开始单次项目导航",true,()->launch(true,true));
        button("回桌面并打开 A",false,()->launch(true,false));
        button("回桌面并打开 B",false,()->launch(false,false));
        note("导航只处理已知页面，遇到广告等待自行结束。相册与编号只在本次运行中识别。");
        card("权限与采集");
        button("授权全屏截图",false,this::projection);
        button("手势与可选窗口校验",false,()->dialog("无障碍设置","请开启视觉自动化手势服务。可选窗口校验只核对包名和遮挡范围，系统会授予读取窗口内容的能力。",
            "打开设置",()->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        button("通知设置",false,()->startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName())));
        button("系统显示与休眠",false,()->startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
        button("本应用系统详情",false,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
        button("停止采集并结束任务",false,()->stopService(new Intent(this,Session.class)));
        note("任务运行期间请求保持亮屏。关闭屏幕、锁屏或系统撤销共享会中断任务。");
        card("截图与监控");
        button("5 秒后截图并识别",true,()->simple(Stage.SAMPLE));
        button("查看最近截图和文字",false,this::preview);
        watch=field("预期持续出现的文字或数字","");
        button("5 秒后开始监控",false,()->simple(Stage.WATCH));
        note("监控只识别文字。连续未命中会暂停并响一次，通知栏可随时停止。");
        card("运行检查");
        button("离线演练 · 两类流程",false,()->practice(2));
        button("离线演练 · 六项连续",false,()->practice(6));
        button("启动跨应用测试甲和乙",false,this::fixture);
        button("测试一次报警",false,()->{if(Session.active!=null)Session.active.checkAlarm();else say("请先授权截图");});
        button("测试点击",false,()->handTest(false));
        button("测试上滑",false,()->handTest(true));
        self=text(panel,"触控检测区",18,WHITE,true);self.setBackground(background(0xff305782,12));
        self.setGravity(Gravity.CENTER);self.setHeight(dp(152));
        self.setOnTouchListener(new View.OnTouchListener(){
            float start;
            @Override public boolean onTouch(View v,MotionEvent e){
                if(e.getAction()==0)start=e.getY();
                if(e.getAction()==1) self.setText(start-e.getY()>dp(25)?"已收到上滑":"已收到点击  "+(int)e.getX()+"，"+(int)e.getY());
                return true;
            }
        });
    }
    @Override protected void onResume(){super.onResume();ui.removeCallbacks(refresh);refresh.run();}
    @Override protected void onPause(){ui.removeCallbacks(refresh);save();super.onPause();}
    void save(){prefs.edit().putString("a",value(appA)).putString("b",value(appB)).apply();}
    String value(EditText e){return e.getText().toString().trim();}
    void say(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    boolean notified(){return getSystemService(NotificationManager.class).areNotificationsEnabled();}
    void dialog(String title,String msg,String positive,Runnable action){
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton(positive,(d,n)->action.run())
            .setNegativeButton("取消",null).show();
    }
    void permissions(){
        guide=true;
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},7);return;
        }
        nextPermission();
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] values){
        super.onRequestPermissionsResult(code,names,values);if(code==7)nextPermission();
    }
    void nextPermission(){
        if(Hands.current==null){
            dialog("开启手势服务","在无障碍设置中开启视觉自动化手势服务，再返回此处。若桌面搜索或系统浮层干扰，可同时启用窗口校验。",
              "去开启",()->startActivityForResult(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),8));return;
        }
        guide=false;
        if(Session.active==null) projection();else say("采集和手势均已连接");
    }
    void projection(){
        if(Session.active!=null){say("采集已经连接");return;}
        MediaProjectionManager manager=getSystemService(MediaProjectionManager.class);
        Intent intent=Build.VERSION.SDK_INT>=34?manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):manager.createScreenCaptureIntent();
        startActivityForResult(intent,9);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==8 && guide){
            guide=false;ui.postDelayed(()->{if(!isFinishing() && Hands.current!=null && Session.active==null)projection();},650);
        }
        if(code==9){
            if(result==RESULT_OK && data!=null)startForegroundService(new Intent(this,Session.class).putExtra("grant",data));
            else say("没有获得全屏共享授权");
        }
    }
    boolean ready(boolean gestures){
        Session session=Session.active;
        if(session==null){say("请先授权全屏截图");return false;}
        if(session.blocked()){say("请核对报警报告并恢复待机");return false;}
        if(session.busy()){say("已有运行中的任务，请先暂停");return false;}
        if(gestures && Hands.current==null){say("请先启用无障碍手势服务");return false;}
        return true;
    }
    String launcher(){
        ResolveInfo r=getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),PackageManager.MATCH_DEFAULT_ONLY);
        if(r==null || r.activityInfo==null || "android".equals(r.activityInfo.packageName))return "";
        return r.activityInfo.packageName;
    }
    String resolve(String label,boolean secondary){
        PackageManager pm=getPackageManager();
        if(secondary && label.equals("扫一扫")) return pm.getLaunchIntentForPackage(WX)!=null?WX:"";
        Set<String> hits=new HashSet<>();
        for(ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)){
            if(Readings.clean(info.loadLabel(pm).toString()).equals(Readings.clean(label)) &&
                !getPackageName().equals(info.activityInfo.packageName))hits.add(info.activityInfo.packageName);
        }
        return hits.size()==1?hits.iterator().next():"";
    }
    void launch(boolean first,boolean full){
        if(!ready(true))return;
        save();
        String a=value(appA),b=value(appB),id=full && b.equals("扫一扫")?value(identifier):"";
        String home=launcher(),pa=first?resolve(a,false):"",pb=(!first || full)?resolve(b,true):"";
        if(home.isEmpty()){say("请先设置默认桌面");return;}
        if((first && pa.isEmpty()) || ((!first || full) && pb.isEmpty())){
            say("未唯一匹配安装应用，请检查"+(first && pa.isEmpty()?"软件 A":"软件 B")+"的名称。扫一扫需安装微信");return;
        }
        if(!id.matches("[0-9]{0,24}")){say("编号只能填数字，最多 24 位");return;}
        Route route=new Route(first?Stage.DESK_A:Stage.DESK_B,home,a,b,pa,pb,id,full);
        if(!full){Session.active.start(route);return;}
        String text="从 "+a+" 打开当前项目，确认已知的第三方服务提示并保存二维码。"+
            (b.equals("扫一扫")?"通过微信扫一扫匹配该图片，进入登录页。":"打开 "+b+" 后停止。")+
            (id.isEmpty()?"":"将用本次编号替换系统剪贴板，核验编号后自动点击保存或确定。")+
            "不会自动操作广告、签到或提交推广任务。";
        dialog("确认本次导航",text,"开始",()->{
            if(!ready(true))return;
            if(!id.isEmpty()){
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("编号",id));
                identifier.setText("");
            }
            Session.active.start(route);
        });
    }
    Route task(Stage stage){return new Route(stage,launcher(),"","","","","",false);}
    void simple(Stage stage){
        if(!ready(false)) return;
        Route r=task(stage);r.wanted=Readings.clean(value(watch));
        if(stage==Stage.WATCH && r.wanted.isEmpty()){say("请填写监控文字");return;}
        Session.active.start(r);
    }
    void practice(int count){
        if(!ready(true))return;
        Route route=task(Stage.PRACTICE);route.practiceCount=count;
        startActivity(new Intent(this,Practice.class).putExtra("count",count));
        Session.active.start(route);
    }
    void fixture(){
        if(!ready(true))return;
        Route route=task(Stage.ALPHA);
        if(route.home.isEmpty()){say("请先选择默认桌面");return;}
        PackageManager pm=getPackageManager();
        for(String pkg:new String[]{A_TEST,B_TEST}) if(pm.checkSignatures(pkg,getPackageName())!=PackageManager.SIGNATURE_MATCH){
            say("请安装同一批构建的测试甲和测试乙");return;
        }
        Intent open=pm.getLaunchIntentForPackage(A_TEST);
        if(open==null){say("测试甲没有启动入口");return;}
        startActivity(open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK|Intent.FLAG_ACTIVITY_NEW_TASK));Session.active.start(route);
    }
    void preview(){
        Session session=Session.active;
        if(session==null || session.photo==null){say("还没有单次截图");return;}
        ScrollView scroll=new ScrollView(this);LinearLayout body=vertical();scroll.addView(body);
        ImageView image=new ImageView(this);image.setAdjustViewBounds(true);image.setImageBitmap(session.photo);body.addView(image);
        text(body,session.preview,16,INK,false).setTextIsSelectable(true);
        new AlertDialog.Builder(this).setTitle("本次手动识别").setView(scroll).setPositiveButton("关闭",null)
            .setNegativeButton("清除",(d,n)->{session.preview="";session.photo=null;}).show();
    }
    void report(){
        String info=prefs.getString("report","尚无报警");
        dialog("最近报警",info,"复制报告",()->getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("报告",info)));
    }
    void handTest(boolean up){
        Hands hand=Hands.current;
        if(hand==null || Session.active!=null && (Session.active.busy()||Session.active.blocked())){say("请开启手势并恢复待机");return;}
        Rect visible=new Rect();int[] xy=new int[2];self.getLocationOnScreen(xy);
        if(!hasWindowFocus() || !self.getLocalVisibleRect(visible) || visible.height()<self.getHeight()-2){say("请将触控检测区完整滚入屏幕");return;}
        Box box=new Box(xy[0]+10,xy[1]+10,xy[0]+self.getWidth()-10,xy[1]+self.getHeight()-10);
        hand.send(up?Kind.UP:Kind.TAP,box,result->{if(result!=null)say(result);});
    }
}
