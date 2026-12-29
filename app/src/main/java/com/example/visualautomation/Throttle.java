package com.example.visualautomation;

/** Monotonic budgets belong to a step, not to the capture service. */
final class Throttle {
    private long started,unfocused=-1;
    private boolean startup;
    int misses;
    void begin(long now){started=now;unfocused=-1;misses=0;startup=false;}
    boolean limit(long now){return now-started>45000;}
    boolean focusLost(long now,boolean lost){
        if(!lost){unfocused=-1;return false;}
        if(unfocused<0) unfocused=now;
        return now-unfocused>=14000;
    }
    boolean failed(long now,boolean loading,boolean monitoring){
        if(loading) startup=true;
        if(!monitoring && now-started<(startup?35000:10000)) return false;
        return ++misses>=3;
    }
}
