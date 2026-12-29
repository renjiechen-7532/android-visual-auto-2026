package com.example.visualautomation;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;
import static com.example.visualautomation.Route.*;

public class RouteTest {
    final Pixels screen=new Pixels(400,840,new int[400*840]);
    Route route(Stage stage){return new Route(stage,"desktop","畅游时代","扫一扫","app",WX,"",true);}
    Readings lines(String... values){
        Readings r=new Readings();
        int y=10;
        for(String value:values){r.add(value,new Box(70,y,210,y+25),true);y+=60;}
        return r;
    }
    @Test public void activateSixInOrder(){
        for(int active=0;active<=6;active++){
            Readings r=lines("推荐项目");
            for(int i=5;i>=0;i--){
                int x=130+i%2*200,y=140+105*(i/2);
                r.add(i<active?"已完成":i==active?"(进行亞":"锁定",new Box(x,y,x+35,y+20),true);
            }
            Action a=route(Stage.PROJECT).decide(r,screen);
            if(active==6) assertEquals(Kind.WAIT,a.kind);
            else{
                assertEquals(Stage.NOTICE,a.next);
                assertEquals(130+active%2*200,a.area.l);
                assertEquals(140+active/2*105,a.area.t);
            }
        }
    }
    @Test public void geometryBeatsOcrOrder(){
        Readings page=lines("推荐项目");
        Box last=new Box(275,408,334,430);
        page.add("（进行中）",last,true).add("进行中",new Box(90,412,150,432),true);
        page.add("进行中",new Box(280,290,333,312),true);
        assertSame(last,route(Stage.PROJECT).decide(page,screen).area);
        for(String invalid:new String[]{"进行","已完成","不在进行中","进行中的项目","锁定"})
            assertFalse(Readings.active(invalid));
    }
    @Test public void noticeNeedsSpecificContext(){
        Route flow=route(Stage.NOTICE);
        Readings page=lines("推荐项目","温馨提示","免责声明").add("我己知晓",new Box(170,520,230,555),true);
        assertEquals(Stage.DETAIL,flow.decide(page,screen).next);
        assertEquals(Kind.STOP,flow.decide(page.add("确认支付",null,true),screen).kind);
        assertEquals(Kind.WAIT,flow.decide(lines("温馨提示","我已知晓"),screen).kind);
    }
    @Test public void onlyKnownConfirmation(){
        Route flow=route(Stage.SAVE);
        Readings page=lines("是否保存图片").add("确认",new Box(242,400,305,435),true);
        assertEquals(Stage.SAVED,flow.decide(page,screen).next);
        assertEquals(Kind.WAIT,flow.decide(lines("确认"),screen).kind);
        assertEquals(Kind.HOME,flow.decide(lines("保存成功"),screen).kind);
    }
    @Test public void bothMiniProgramsAndRewards(){
        Route flow=route(Stage.ENTRY);
        Action a=flow.decide(lines("成语专家").add("开始游戏",new Box(140,485,250,532),true),screen);
        assertEquals(Stage.LOGIN,a.next);
        Readings quiz=lines("答题卡").add("答题",new Box(303,795,373,830),true);
        assertEquals(Stage.LOGIN,flow.decide(quiz,screen).next);
        flow.advance(a);
        assertEquals(Stage.FORM,flow.decide(lines("关卡选择").add("登录",new Box(66,565,143,589),true),screen).next);
        assertEquals(Kind.STOP,flow.decide(lines("确认观看激励视频","确定"),screen).kind);
    }
    @Test public void pasteMustMatchInsideCorrectField(){
        Readings f=lines("您的昵称").add("您的编号",new Box(165,380,235,404),true)
            .add("保存",new Box(120,487,187,510),true);
        assertEquals(Kind.DONE,route(Stage.FORM).decide(f,screen).kind);
        Route flow=new Route(Stage.FORM,"","","","","","012345",true);
        Action a=flow.decide(f,screen);
        assertEquals(Kind.HOLD,a.kind);flow.advance(a);
        flow.advance(flow.decide(lines("粘贴").add("粘贴",new Box(135,322,175,350),true),screen));
        assertEquals(Stage.VERIFY,flow.stage);
        assertEquals(Kind.WAIT,flow.decide(f.add("012345",new Box(81,162,171,181),true),screen).kind);
        assertEquals(Stage.POST,flow.decide(f.add("012345",new Box(150,433,238,457),true),screen).next);
        assertFalse(f.summary().contains("012345"));
    }
    @Test public void noPressOutsideButton(){
        for(int n=4;n<500;n++){
            Box box=new Box(10,11,10+n,11+n);
            int[] point=box.point();
            assertTrue(point[0]>box.l && point[0]<box.r && point[1]>box.t && point[1]<box.b);
            assertTrue(point[0]!=box.x() || point[1]!=box.y());
        }
    }
    @Test public void stopOnlyAfterQuietWindowAndTwoRetries(){
        Throttle t=new Throttle();t.begin(0);
        assertFalse(t.failed(9500,false,false));
        assertFalse(t.failed(12000,false,false));assertFalse(t.failed(15000,false,false));
        assertTrue(t.failed(17000,false,false));
        t.begin(0);assertFalse(t.failed(14000,true,false));assertEquals(0,t.misses);
        assertFalse(t.focusLost(400,true));assertFalse(t.focusLost(10400,false));
        assertFalse(t.focusLost(11000,true));assertTrue(t.focusLost(25100,true));
    }
    @Test public void monitorAndPractice(){
        Route r=route(Stage.WATCH);r.wanted="正在运行";
        assertEquals(Kind.READ,r.decide(lines("正在运行"),screen).kind);
        assertEquals(Kind.WAIT,r.decide(lines("空白"),screen).kind);
        r=route(Stage.PRACTICE);r.practiceCount=6;
        for(int i=0;i<6;i++){
            for(String label:LESSONS[i%2]){
                Action a=r.decide(lines("离线演练","模拟",label),screen);
                assertNotNull(a.next);r.advance(a);
            }
        }
        assertEquals(Kind.DONE,r.decide(lines("离线演练","演练完成"),screen).kind);
    }
    @Test public void fixturePackages(){
        Route r=route(Stage.ALPHA);
        for(String s:new String[]{"进入测试乙","长按登记","上滑继续","返回测试甲","保存测试记录","记录已保存"}){
            Action a=r.decide(lines("跨应用测试","演练",s),screen);assertNotNull(a.next);r.advance(a);
        }
        assertEquals("desktop",r.target());
    }
}
