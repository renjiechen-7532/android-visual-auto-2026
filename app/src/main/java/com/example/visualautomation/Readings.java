package com.example.visualautomation;

import java.text.Normalizer;
import java.util.*;
import java.util.function.Predicate;

final class Readings {
    static String clean(String value){
        return Normalizer.normalize(value,Normalizer.Form.NFKC).replaceAll("[\\s\\u200B\\u00A0]+","");
    }
    static final class Word {
        final String value; final Box box;
        Word(String text,Box area){value=clean(text);box=area;}
    }
    final List<Word> words=new ArrayList<>();
    final StringBuilder text=new StringBuilder();
    int lines;
    Readings add(String value,Box box,boolean line){
        if(line){lines++;text.append(clean(value)).append('\n');}
        if(box!=null) words.add(new Word(value,box));
        return this;
    }
    boolean has(String... terms){
        for(String word:terms) if(text.indexOf(word)>=0) return true;
        return false;
    }
    List<Box> all(Predicate<String> name,Predicate<Box> region){
        List<Box> found=new ArrayList<>();
        for(Word word:words) if(name.test(word.value) && region.test(word.box)){
            boolean duplicate=false;
            for(Box b:found) if(b.near(word.box)){duplicate=true;break;}
            if(!duplicate) found.add(word.box);
        }
        return found;
    }
    Box one(String label,Predicate<Box> region){
        String expected=clean(label);
        return only(all(expected::equals,region));
    }
    Box one(String label){return one(label,b->true);}
    static Box only(List<Box> boxes){return boxes.size()==1?boxes.get(0):null;}
    static boolean active(String word){
        String status=word.replaceAll("^[()【】\\[\\]〔〕「」]+|[()【】\\[\\]〔〕「」]+$","");
        return status.equals("进行中") || status.equals("进行亞");
    }
    Box lastProject(Box header){
        List<Box> list=all(Readings::active,b->b.t>header.b);
        if(list.isEmpty()) return null;
        int lowest=0;
        for(Box b:list) lowest=Math.max(lowest,b.y());
        Box result=null;
        for(Box b:list) if(b.b>=lowest && (result==null || b.x()>result.x())) result=b;
        return result;
    }
    String summary(){
        List<String> labels=new ArrayList<>();
        for(String k:new String[]{"推荐项目","进行中","进行亞","锁定","已完成","温馨提示","我已知晓","我己知晓",
             "二维码","保存成功","扫一扫","所有图片","开始游戏","关卡选择","答题卡","登录","编号","粘贴","广告"})
            if(has(k)) labels.add(k);
        return "OCR 共 "+lines+" 行，命中 "+(labels.isEmpty()?"无相关标签":String.join("、",labels));
    }
}
