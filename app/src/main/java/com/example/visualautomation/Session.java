package com.example.visualautomation;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

import static com.example.visualautomation.Route.*;

/** A projection may outlive many jobs. Ending a job never tears down its projection. */
public final class Session extends Service {
    static volatile Session active;
    static volatile String status="请先授权全屏截图";
    volatile String preview="";
    volatile Bitmap photo;
    private static final String CHANNEL="capture.v1";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final HandlerThread camera=new HandlerThread("screen-source");
    private final TextRecognizer ocr=TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
    private MediaProjection projection;
    private PowerManager.WakeLock light;
    private volatile Frames frames;
    private volatile Job running;
    private boolean alarm,closing;
    private int width,height;
    private final MediaProjection.Callback callback=new MediaProjection.Callback(){
        @Override public void onStop(){
            if(closing) return;
            if(running!=null) fail(running,"系统终止了屏幕共享，请重新授权全屏截图");
            else status="系统已结束屏幕共享";
            stopSelf();
        }
        @Override public void onCapturedContentResize(int w,int h){
            if(!closing && (width!=w || height!=h)){
                if(running!=null) fail(running,"共享区域与屏幕尺寸不一致，请保持竖屏并选择整个屏幕");
                else status="请重新授权整个屏幕，保持竖屏";
                stopSelf();
            }
        }
    };
    private final BroadcastReceiver off=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(running!=null) fail(running,"屏幕已关闭，停止本次手势");
        }
    };
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){
        super.onCreate();
        NotificationChannel channel=new NotificationChannel(CHANNEL,"运行与暂停",NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null,null);channel.enableVibration(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        registerReceiver(off,new IntentFilter(Intent.ACTION_SCREEN_OFF));
        camera.start();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        if("pause".equals(intent.getAction())){pause("已从通知暂停");if(frames==null)stopSelf();return START_NOT_STICKY;}
        if("end".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        if(frames!=null) return START_NOT_STICKY;
        try{
            status="正在建立全屏采集";
            if(Build.VERSION.SDK_INT>=29) startForeground(31,notice(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(31,notice());
            Intent grant=intent.getParcelableExtra("grant");
            if(grant==null) throw new IllegalStateException("没有收到授权");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
            if(projection==null) throw new IllegalStateException("系统未返回屏幕共享会话");
            projection.registerCallback(callback,main);
            DisplayMetrics size=new DisplayMetrics();
            getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(size);
            width=size.widthPixels;height=size.heightPixels;
            if(Build.VERSION.SDK_INT>=30){
                Rect bounds=getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
                width=bounds.width();height=bounds.height();
            }
            frames=new Frames(projection,width,height,size.densityDpi,new Handler(camera.getLooper()));
            light=getSystemService(PowerManager.class).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK,"visual:run");
            light.setReferenceCounted(false);
            active=this;
            update("已就绪 · "+width+" × "+height);
        }catch(Exception e){status="启动失败 · "+message(e);stopSelf();}
        return START_NOT_STICKY;
    }
    private static String message(Throwable e){
        return e.getClass().getSimpleName()+" "+(e.getMessage()==null?"":e.getMessage());
    }
    private PendingIntent command(String action,int code){
        return PendingIntent.getService(this,code,new Intent(this,Session.class).setAction(action),PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification notice(){
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,Console.class),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(alarm?"视觉自动化 · 已暂停":"视觉自动化").setContentText(status)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(new Notification.Action.Builder(null,"暂停",command("pause",2)).build())
            .addAction(new Notification.Action.Builder(null,"停止采集",command("end",3)).build()).build();
    }
    private void update(String text){
        status=text;
        try{getSystemService(NotificationManager.class).notify(31,notice());}catch(SecurityException ignored){}
    }
    boolean busy(){return running!=null;}
    boolean blocked(){return alarm;}
    void reset(){if(!busy()){alarm=false;update("已恢复待机");}}
    void pause(String reason){
        if(running!=null){clear();update(reason+"，采集仍连接");}
    }
    private void clear(){
        Job job=running;running=null;
        if(job!=null && job.future!=null) job.future.cancel(true);
        if(light!=null && light.isHeld()) light.release();
    }
    void checkAlarm(){if(!busy() && !alarm) fail(null,"用户触发声音自检");}
    private void fail(Job job,String reason){
        if(alarm || job!=running) return;
        String when=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.CHINA).format(new Date());
        Hands hand=Hands.current;
        String report="报警时间 "+when+"\n"+(job==null?"声音自检":
            "当前步骤 "+job.route.stage.title+"\n期望窗口 "+job.route.target()+
            "\n最近动作 "+job.last+"\n本步已过 "+((now()-job.began)/1000)+" 秒"+
            "\n复核失败 "+job.timer.misses+" 次\n最近识别 "+job.observation)+
            "\n原因 "+reason+"\n屏幕采集 "+(frames!=null?"已连接":"未连接")+
            "\n手势服务 "+(hand==null?"未连接":"已连接，最近窗口 "+hand.foreground+"，上一窗口 "+hand.before)+
            "\n实时窗口校验 "+(Focus.current==null?"未连接":"已连接")+
            "\n请核对上面的页面与原因，恢复待机后重新启动。";
        alarm=true;clear();
        getSharedPreferences("state",0).edit().putString("report",report).apply();
        update("已暂停 · "+reason);
        try{
            ToneGenerator tone=new ToneGenerator(AudioManager.STREAM_ALARM,82);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2,650);
            main.postDelayed(tone::release,1000);
        }catch(RuntimeException ignored){}
    }
    boolean start(Route route){
        if(busy() || alarm || closing || frames==null) return false;
        Job job=new Job(route);running=job;
        try{
            light.acquire();
            update("准备 · "+route.stage.title);
            job.future=worker.submit(job);
            return true;
        }catch(Exception e){fail(job,message(e));return false;}
    }
    @Override public void onDestroy(){
        closing=true;clear();
        if(active==this) active=null;
        if(frames!=null) frames.close();
        if(projection!=null){projection.unregisterCallback(callback);projection.stop();}
        unregisterReceiver(off);
        camera.quitSafely();worker.shutdownNow();ocr.close();
        if(!alarm && frames!=null && !status.contains("系统已结束") && !status.contains("重新授权")) status="采集已停止";
        super.onDestroy();
    }
    static long now(){return SystemClock.elapsedRealtime();}
    private boolean unlocked(){
        return getSystemService(PowerManager.class).isInteractive() && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    private static Box box(Rect r){return r==null?null:new Box(r.left,r.top,r.right,r.bottom);}
    private Readings recognize(Bitmap image)throws Exception{
        Text page=Tasks.await(ocr.process(InputImage.fromBitmap(image,0)),9,TimeUnit.SECONDS);
        Readings readings=new Readings();
        for(Text.TextBlock block:page.getTextBlocks()) for(Text.Line line:block.getLines()){
            readings.add(line.getText(),box(line.getBoundingBox()),true);
            for(Text.Element element:line.getElements()) readings.add(element.getText(),box(element.getBoundingBox()),false);
        }
        return readings;
    }
    private final class Job implements Runnable {
        final Route route;
        final Frames source=frames;
        final boolean requireFocus=Focus.current!=null;
        final Throttle timer=new Throttle();
        volatile long began=now();
        volatile String last="尚未派发",observation="还未获取文字";
        Future<?> future;
        long seen;
        int gestures;
        Job(Route route){this.route=route;}
        boolean live(){return this==running && !closing;}
        void inform(String s){main.post(()->{if(live() && !status.equals(s)) update(s);});}
        void error(String why){main.post(()->{if(live())fail(this,why);});}
        void finish(String info){main.post(()->{if(live()){clear();update(info+" · "+gestures+" 次手势");}});}
        void begin(){
            began=now();timer.begin(began);observation="等待新的屏幕画面";
            inform(route.stage.title);
        }
        String guard(Box area){
            if(!unlocked()) return "手机已锁屏";
            if(route.target().isEmpty()) return null;
            Hands h=Hands.current;
            return h==null?"无障碍手势服务未连接":h.guard(route.target(),requireFocus,area);
        }
        // Check the job token and foreground again on the dispatching thread.
        void dispatch(Action a,boolean initial)throws Exception{
            if(a.area!=null && !a.area.inside(width,height)) throw new IllegalStateException("目标越过屏幕边界");
            CompletableFuture<String> result=new CompletableFuture<>();
            main.post(()->{
                if(!live()){result.complete("任务已取消");return;}
                try{
                    String why=initial?(unlocked()?null:"屏幕未解锁"):guard(a.area);
                    if(why!=null){result.complete(why);return;}
                    Hands hand=Hands.current;
                    if(hand==null){result.complete("手势服务未连接");return;}
                    hand.send(a.kind,a.area,result::complete);
                }catch(RuntimeException ex){result.complete(message(ex));}
            });
            String failure=result.get(4,TimeUnit.SECONDS);
            if(failure!=null) throw new IllegalStateException(failure);
            gestures++;
            last=(initial?"开始":route.stage.title)+" · "+switch(a.kind){
                case TAP -> "点击"; case HOLD -> "长按"; case UP -> "向上滑动"; default -> "返回桌面";
            }+(a.area==null?"":" "+a.area);
        }
        @Override public void run(){
            try{
                begin();
                if(route.stage==Stage.DESK_A || route.stage==Stage.DESK_B){
                    Thread.sleep(450);
                    seen=source.count();
                    dispatch(act(Kind.HOME,null,route.stage),true);
                    Thread.sleep(1550);
                }else if(route.stage==Stage.SAMPLE || route.stage==Stage.WATCH){
                    inform("5 秒后开始识别，请切换页面");Thread.sleep(5000);
                }else Thread.sleep(1150);
                begin();
                while(live()){
                    if(!unlocked()){error("屏幕已关闭或锁定");return;}
                    if(timer.limit(now())){error("本步等待超时，"+observation);return;}
                    String failure=guard(null);
                    if(timer.focusLost(now(),failure!=null)){
                        error("等待目标窗口超时，"+failure+"。请确认应用或启用实时窗口校验");return;
                    }
                    if(failure!=null){inform("等待前台 · "+failure);Thread.sleep(850);continue;}
                    Frames.Sample shot=source.read(seen,2400);
                    if(shot==null){
                        if(timer.failed(now(),false,false)){
                            error("没有新的屏幕帧，请检查全屏共享。此前状态为 "+observation);return;
                        }
                        continue;
                    }
                    seen=shot.sequence;
                    Action answer;
                    boolean loading;
                    try{
                        Readings r;
                        try{r=recognize(shot.image);}
                        catch(ExecutionException | TimeoutException ex){
                            if(timer.failed(now(),false,false)){error("文字识别超时或失败，"+ex.getClass().getSimpleName());return;}
                            Thread.sleep(1100);continue;
                        }
                        if(!live()) return;
                        observation=r.summary()+"，帧 "+seen+"，帧龄 "+(now()-shot.stamp)+" 毫秒";
                        if(route.stage==Stage.SAMPLE){
                            preview=r.text.toString();photo=shot.image.copy(Bitmap.Config.ARGB_8888,false);
                            finish("截图识别完成，共 "+r.lines+" 行");return;
                        }
                        int[] rgb=new int[width*height];
                        shot.image.getPixels(rgb,0,width,0,0,width,height);
                        answer=route.decide(r,new Pixels(width,height,rgb));
                        loading=route.transientScreen(r);
                    }finally{shot.image.recycle();}
                    if(!live()) return;
                    switch(answer.kind){
                        case WAIT:
                            observation+="，"+answer.note;
                            inform(route.stage.title+" · "+answer.note);
                            if(timer.failed(now(),loading,route.stage==Stage.WATCH)){
                                error(answer.note+"，静默复核后仍未通过");return;
                            }
                            Thread.sleep(loading?2550:quick()?420:1450);
                            break;
                        case READ:
                            timer.begin(now());inform("监控中 · 已识别预期文字");Thread.sleep(1700);break;
                        case STOP: error(answer.note);return;
                        case DONE: finish(answer.note);return;
                        default:
                            if(now()-shot.stamp>3700){
                                observation+="，识别帧过旧，未点击";
                                inform("识别帧过旧，重新采集");continue;
                            }
                            if(gestures>=55){error("本次操作次数达到上限");return;}
                            seen=source.count();
                            dispatch(answer,false);
                            route.advance(answer);begin();
                            Thread.sleep(quick()?290:route.stage==Stage.PASTE?650:route.stage==Stage.DESK_B?1850:1950);
                    }
                }
            }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            catch(Exception ex){error(message(ex));}
        }
        boolean quick(){return route.stage==Stage.SAVE || route.stage==Stage.SAVED;}
    }
}
