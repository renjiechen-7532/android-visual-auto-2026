package com.example.visualautomation;

import java.util.*;
import static com.example.visualautomation.Readings.only;

/** One invocation owns its route, image reference and all retries. No Android calls. */
final class Route {
    enum Stage {
        DESK_A("桌面上的软件 A"), DESK_B("桌面上的软件 B"), OPEN_A("确认软件 A 已打开"), OPEN_B("确认软件 B 已打开"),
        PROJECT("推荐项目下最后一个进行中标签"), NOTICE("我已知晓或二维码详情"), DETAIL("本次二维码"),
        SAVE("保存图片确认或保存成功"), SAVED("保存成功"), CAMERA("微信扫一扫右下角的相册按钮"),
        GALLERY("相册中本次保存的二维码"), ENTRY("开始游戏、答题或登录入口"), LOGIN("登录按钮或编号表单"),
        FORM("编号输入框"), PASTE("系统粘贴菜单"), VERIFY("核验编号与确认按钮"), POST("核验表单退出"),
        PRACTICE("本地演练"), ALPHA("测试甲入口"), BETA("测试乙长按"), SLIDE("测试乙滑动"),
        RETURN("测试乙计时结束"), RECORD("测试甲保存记录"), FINISH("核验测试记录"), HOME("确认系统桌面"),
        SAMPLE("单次截图识别"), WATCH("文字监控");
        final String title;
        Stage(String label){title=label;}
    }
    enum Kind { WAIT, STOP, DONE, TAP, HOLD, UP, HOME, READ }
    static final class Action {
        final Kind kind;
        final Box area;
        final Stage next;
        final String note;
        Action(Kind kind,Box area,Stage next,String note){
            this.kind=kind;this.area=area;this.next=next;this.note=note;
        }
    }
    static Action waitFor(String msg){return new Action(Kind.WAIT,null,null,msg);}
    static Action stop(String msg){return new Action(Kind.STOP,null,null,msg);}
    static Action done(String msg){return new Action(Kind.DONE,null,null,msg);}
    static Action act(Kind k,Box b,Stage next){return new Action(k,b,next,"");}
    static Action tap(Box b,Stage next){return act(Kind.TAP,b,next);}
    static final String WX="com.tencent.mm", SELF="com.example.visualautomation",
        A_TEST=SELF+".fixture.alpha",B_TEST=SELF+".fixture.beta";
    final String home,nameA,nameB,pkgA,pkgB,number;
    final boolean navigate;
    Stage stage;
    int scrolls,practiceCount,practiceIndex,position;
    Pixels.Mark key;
    private Box pending;
    String wanted="";
    Route(Stage initial,String launcher,String a,String b,String app,String scanner,String id,boolean project){
        stage=initial;home=launcher;nameA=a;nameB=b;pkgA=app;pkgB=scanner;number=id;navigate=project;
    }
    String target(){
        return switch(stage){
            case DESK_A,DESK_B,HOME -> home;
            case OPEN_A,PROJECT,NOTICE,DETAIL,SAVE,SAVED -> pkgA;
            case SAMPLE,WATCH -> "";
            case PRACTICE -> SELF;
            case ALPHA,RECORD,FINISH -> A_TEST;
            case BETA,SLIDE,RETURN -> B_TEST;
            default -> pkgB;
        };
    }
    boolean transientScreen(Readings r){
        return r.has("跳过","进入体验","加载中","正在加载","稍候","启动中","跳转中");
    }
    Action decide(Readings r,Pixels p){
        int w=p.w,h=p.h;
        if(stage==Stage.SAMPLE) return done("截图识别完成，共 "+r.lines+" 行");
        if(stage==Stage.WATCH) return r.has(wanted)?act(Kind.READ,null,stage):waitFor("没有识别到监控文字");
        if(stage==Stage.HOME) return done("跨应用测试完成，已经回到桌面");
        if(!stage.equals(Stage.GALLERY) && r.has("确认支付","付款码","交易密码","短信验证码","允许访问","确认转账",
            "观看激励视频","确认观看广告","秒后可获得奖励","秒获得奖励","继续观看","立即购买"))
            return stop("出现敏感操作或激励视频，请人工确认");
        if(stage==Stage.OPEN_A || stage==Stage.OPEN_B) return done("已核验目标应用前台");
        if(stage==Stage.DESK_A || stage==Stage.DESK_B){
            boolean a=stage==Stage.DESK_A;
            String name=a?nameA:nameB;
            Box label=r.one(name,b->b.t>h*.06 && b.b<h*.96);
            if(label==null) return waitFor("桌面名称缺失或重复，请检查当前桌面页的「"+name+"」");
            Box icon=p.launcherIcon(label);
            if(icon==null) return waitFor("已识别名称，但上方没有定位到清晰图标");
            return tap(icon,a?(navigate?Stage.PROJECT:Stage.OPEN_A):
                (navigate && nameB.equals("扫一扫") && pkgB.equals(WX)?Stage.CAMERA:Stage.OPEN_B));
        }
        if(stage!=Stage.GALLERY && transientScreen(r)) return waitFor("等待启动画面自行退出");
        switch(stage){
            case PROJECT:{
                Box header=r.one("推荐项目");
                if(header==null) return waitFor("推荐项目标题缺失或重复");
                Box current=r.lastProject(header);
                if(current==null) return waitFor("标题下没有识别到进行中标签，可能尚未解锁或已完成");
                return tap(current,Stage.NOTICE);
            }
            case NOTICE: case DETAIL:{
                Box notice=r.one("温馨提示");
                Box ok=only(r.all(s->s.equals("我已知晓")||s.equals("我己知晓"),b->b.y()>h*.4));
                if(notice!=null || ok!=null || r.has("免责声明")){
                    if(stage==Stage.DETAIL) return waitFor("已点击知晓，等待弹窗消失");
                    if(ok==null || notice==null || notice.b>=ok.t || !r.has("免责声明","第三方","财产安全"))
                        return waitFor("提示标题、知晓按钮或免责声明线索不完整");
                    return tap(ok,Stage.DETAIL);
                }
                Box hint=only(r.all(s->s.contains("二维码") && s.contains("保存"),b->b.y()>h*.4));
                Box code=r.one("二维码",b->b.x()<w*.40 && hint!=null && hint.t-b.b>w*.27);
                if(code==null || hint==null) return waitFor("二维码标题或下方保存提示未定位");
                int margin=Math.max(3,w/90);
                key=p.extract(new Box(w*16/100,code.b+margin,w*84/100,hint.t-margin),false);
                if(key==null) return waitFor("图片尚未加载或未找到方形码图案");
                return tap(key.bounds,Stage.SAVE);
            }
            case SAVE: case SAVED:{
                if(r.has("保存成功","已保存到相册","成功保存到相册")) return act(Kind.HOME,null,Stage.DESK_B);
                if(stage==Stage.SAVE && r.has("是否保存图片","是否保存该图片","保存图片到相册")){
                    Box yes=only(r.all(s->s.equals("确认") || s.equals("确定"),b->b.x()>w*.5 && b.y()>h*.35 && b.y()<h*.8));
                    if(yes!=null) return tap(yes,Stage.SAVED);
                }
                return waitFor("尚未确认保存成功，请检查软件 A 保存权限或提示文字");
            }
            case CAMERA:{
                Box anchor=r.one("我的二维码",b->b.x()<w*.6 && b.y()>h*.64);
                if(anchor==null || !(r.has("扫一扫")||r.has("轻触照亮"))) return waitFor("扫码页缺少左下角二维码标记或扫码模式");
                Box icon=p.albumButton(anchor);
                return icon==null?waitFor("未定位到右下角图片图案"):tap(icon,Stage.GALLERY);
            }
            case GALLERY:{
                if(key==null) return stop("本次没有码图特征");
                try {
                    Pixels.Grid grid=p.grid(r.one("所有图片",b->b.t<h/5),scrolls==0);
                    Pixels.Search match=p.find(key,grid);
                    if(match.unique()){
                        emptyFrame=false;
                        if(match.hit.near(pending)) return tap(match.hit,Stage.ENTRY);
                        pending=match.hit;
                        return waitFor("找到一个匹配，等待下一帧复核");
                    }
                    pending=null;
                    if(match.unsure()){emptyFrame=false;return waitFor("图片分数接近或存在多张相似码图");}
                    if(scrolls>=4) return waitFor("首屏和四次滑动后仍未匹配本次二维码");
                    // Observe a second frame before scrolling to allow thumbnails to load.
                    if(!emptyFrame){emptyFrame=true;return waitFor("等待缩略图加载，完整图片 "+grid.cells.size()+" 张");}
                    emptyFrame=false;
                    return act(Kind.UP,new Box(w*4/10,Math.max(h/4,h*81/100-grid.step*2),w*6/10,h*81/100),Stage.GALLERY);
                }catch(IllegalArgumentException e){ pending=null;emptyFrame=false;return waitFor(e.getMessage()); }
            }
            case ENTRY: case LOGIN: case FORM:{
                Box id=r.one("您的编号");
                if(id==null) id=r.one("你的编号");
                if(id!=null){
                    Box submit=submit(r,id);
                    if(submit==null) return waitFor("编号下方的保存或确定按钮未唯一定位");
                    if(number.isEmpty()) return done("已打开登录表单，编号未填写，停在此处");
                    int fieldTop=id.b;
                    Box existing=r.one(number,b->b.t>fieldTop && b.b<submit.t);
                    if(existing!=null) return tap(submit,Stage.POST);
                    for(Readings.Word word:r.words)
                        if(word.box.t>id.b && word.box.b<submit.t && word.value.matches("[0-9]+"))
                            return stop("编号栏已有其他数字，请人工确认");
                    int y=(id.b+submit.t)/2;
                    if(submit.t-id.b<w*.06 || submit.t-id.b>w*.28) return waitFor("编号输入区域尺寸异常");
                    return act(Kind.HOLD,new Box(w*4/10,y-w/42,w*6/10,y+w/42),Stage.PASTE);
                }
                if(stage==Stage.FORM) return waitFor("点击登录后尚未出现编号表单");
                Box start=r.one("开始游戏",b->b.y()>h*.33);
                if(stage==Stage.ENTRY && start!=null) return tap(start,Stage.LOGIN);
                Box login=only(r.all(s->s.equals("登录")||s.equals("登陆"),b->b.y()>h*.5 && b.y()<h*.90 &&
                        (r.has("答题卡")?b.x()>w*.60:b.x()<w*.48)));
                if(login!=null && r.has("答题卡","关卡选择","初级成语","每日签到","中级成语"))
                    return tap(login,Stage.FORM);
                Box tab=r.one("答题",b->b.x()>w*.65 && b.y()>h*.88);
                if(stage==Stage.ENTRY && tab!=null && r.has("参与答题","答题卡","快乐答题","获得积分")){
                    return tap(tab,Stage.LOGIN);
                }
                return waitFor("未找到开始游戏、答题页入口或登录按钮");
            }
            case PASTE:{
                Box paste=r.one("粘贴",b->b.y()>.2*h && b.y()<.74*h);
                if(paste==null) return waitFor("没有唯一粘贴菜单，请检查剪贴板");
                return tap(paste,Stage.VERIFY);
            }
            case VERIFY:{
                Box label=r.one("您的编号");
                if(label==null) label=r.one("你的编号");
                if(label==null) return waitFor("未重新定位编号输入框");
                Box yes=submit(r,label);
                final int y=label.b;
                if(yes==null || r.one(number,b->b.t>y && b.b<yes.t)==null)
                    return waitFor("输入框数字未能精确核对，未保存");
                return tap(yes,Stage.POST);
            }
            case POST:
                if(r.has("失败","编号错误","无效","不存在")) return stop("小程序提示编号异常或登录失败");
                if(!r.has("您的编号","你的编号") && r.has("答题卡","关卡选择","初级成语","登录成功","保存成功"))
                    return done("登录表单已关闭，请核对登录结果");
                return waitFor("尚未确认表单退出");
            default:return tests(r,p);
        }
    }
    private boolean emptyFrame;
    private Box submit(Readings r,Box id){
        return only(r.all(s->s.equals("保存") || s.equals("确定"),b->b.t>id.b));
    }

    static final String[][] LESSONS={{"打开卡片","长按登记","上滑继续","完成登记"},{"进入练习","上滑继续","长按登记","确认记录"}};
    Action tests(Readings r,Pixels p){
        if(stage==Stage.PRACTICE){
            if(!r.has("离线演练")) return waitFor("演练标志缺失");
            if(practiceIndex>=practiceCount) return r.has("演练完成")?done("已完成 "+practiceCount+" 项离线演练"):waitFor("等待演练结果");
            String label=LESSONS[practiceIndex%2][position];
            return testAction(r,p,label,Stage.PRACTICE);
        }
        if(stage==Stage.FINISH) return r.has("记录已保存")?act(Kind.HOME,null,Stage.HOME):waitFor("测试记录未保存");
        return switch(stage){
            case ALPHA -> testAction(r,p,"进入测试乙",Stage.BETA);
            case BETA -> testAction(r,p,"长按登记",Stage.SLIDE);
            case SLIDE -> testAction(r,p,"上滑继续",Stage.RETURN);
            case RETURN -> testAction(r,p,"返回测试甲",Stage.RECORD);
            case RECORD -> testAction(r,p,"保存测试记录",Stage.FINISH);
            default -> stop("未知演练步骤");
        };
    }
    private Action testAction(Readings r,Pixels p,String label,Stage next){
        Box b=r.one(label);
        if(b==null) return waitFor("等待「"+label+"」");
        if(label.startsWith("上滑")) return act(Kind.UP,new Box(b.l,Math.max(1,b.y()-p.h/5),b.r,b.y()),next);
        return act(label.startsWith("长按")?Kind.HOLD:Kind.TAP,b,next);
    }
    void advance(Action action){
        if(stage==Stage.GALLERY && action.kind==Kind.UP) scrolls++;
        if(stage==Stage.PRACTICE && ++position==4){position=0;practiceIndex++;}
        if(stage==Stage.GALLERY && action.next!=stage) key=null;
        stage=action.next;
    }
}
