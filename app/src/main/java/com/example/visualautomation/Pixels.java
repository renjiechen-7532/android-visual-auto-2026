package com.example.visualautomation;

import java.util.*;

/** Uses only a single memory frame. No filesystem or platform dependencies. */
final class Pixels {
    final int w,h;
    private final int[] data;
    Pixels(int width,int height,int[] pixels){
        w=width; h=height; data=pixels;
        if(w<1 || h<1 || data.length!=w*h) throw new IllegalArgumentException("截图尺寸异常");
    }
    int color(int x,int y){return data[y*w+x];}
    static int hi(int c){return Math.max(Math.max((c>>16)&255,(c>>8)&255),c&255);}
    static int lo(int c){return Math.min(Math.min((c>>16)&255,(c>>8)&255),c&255);}
    private boolean separator(int x,int y){
        int c=color(x,y),a=hi(c),b=lo(c);
        return a-b<=39 && b>=15 && a<=94;
    }

    private double coverage(boolean vertical,int i,int start,int stop){
        int n=0, good=0;
        for(int j=start;j<stop;j+=Math.max(1,(stop-start)/240)){
            if(vertical?separator(i,j):separator(j,i)) good++;
            n++;
        }
        return good/(double)Math.max(1,n);
    }

    // Search near predicted column boundaries, accepting a seam only with observed pixels.
    private int seam(int center,int radius,int from){
        double quality=0.72;
        int result=-1;
        for(int x=Math.max(1,center-radius);x<=Math.min(w-2,center+radius);x++){
            double q=coverage(true,x,from,(int)(h*.93))-.06*Math.abs(x-center)/radius;
            if(q>quality){result=x;quality=q;}
        }
        return result;
    }
    static final class Grid {
        final List<Box> cells=new ArrayList<>();
        int columns,step,top;
    }
    Grid grid(Box title,boolean initial){
        if(w<300 || h<=w || title==null || title.b>h/5 || Math.abs(title.x()-w/2)>w/4)
            throw new IllegalArgumentException("相册标题位置或屏幕方向异常");
        Grid g=new Grid();
        int end=h-h/35;
        int[] edges=null;
        for(int n=3;n<=5;n++){
            int[] test=new int[n+1]; test[n]=w;
            boolean ok=true;
            for(int k=1;k<n;k++){
                test[k]=seam(w*k/n,w/48,title.b+w/10);
                if(test[k]<0){ok=false;break;}
            }
            if(!ok) continue;
            int step=Math.round((test[n-1]-test[1])/(float)(n-2));
            for(int k=1;k<=n;k++) if(Math.abs(test[k]-test[k-1]-step)>step/15) ok=false;
            if(!ok) continue;
            if(edges!=null) throw new IllegalArgumentException("检测到多组列分隔线");
            edges=test; g.step=step; g.columns=n;
        }
        if(edges==null) throw new IllegalArgumentException("没有稳定的 3 至 5 列竖分隔线");
        List<Integer> rows=new ArrayList<>();
        int first=-1;
        for(int y=title.b;y<=end;y++){
            boolean bar=y<end && coverage(false,y,1,w-1)>.77;
            if(bar && first<0) first=y;
            if(!bar && first>=0){
                if(first<=title.b+w/14 && y-title.b<w/6 && y-first>=2) g.top=y;
                else if(y-first<=g.step/12) rows.add((first+y-1)/2);
                first=-1;
            }
        }
        if(initial){
            if(g.top==0) throw new IllegalArgumentException("没有定位到相册标题栏底边");
            rows.add(0,g.top);
        }
        boolean firstReady=false;
        for(int i=0;i<rows.size();i++){
            int y=rows.get(i),next=0;
            for(int j=i+1;j<rows.size();j++){
                if(Math.abs(rows.get(j)-y-g.step)<g.step*.055){ next=rows.get(j);break; }
            }
            if(next==0 || y<g.top) continue;
            if(initial && i==0) firstReady=true;
            int pad=Math.max(3,g.step/60);
            for(int k=0;k<g.columns;k++){
                if(initial && k==0 && y<g.top+g.step/2) continue;
                g.cells.add(new Box(edges[k]+pad,y+pad,edges[k+1]-pad,next-pad));
            }
        }
        if(initial && !firstReady) throw new IllegalArgumentException("首行高度与列宽不符");
        if(g.cells.isEmpty()) throw new IllegalArgumentException("找不到完整的缩略图行");
        return g;
    }

    // The saved mini-program code fills a square. Full-page screenshots have a much
    // smaller code and unrelated text, and must not count as copies of the saved image.
    static final class Mark {
        final Box bounds;
        final float[] values;
        Mark(Box area,float[] vector){bounds=area;values=vector;}
        double compare(Mark other){
            double sum=0;
            for(int i=0;i<values.length;i++) sum+=values[i]*other.values[i];
            return sum;
        }
    }
    Mark extract(Box crop,boolean thumbnail){
        if(!crop.inside(w,h) || crop.w()<60 || crop.h()<60) return null;
        int[] xs=new int[crop.w()],ys=new int[crop.h()];
        int ink=0,white=0;
        for(int y=crop.t;y<crop.b;y++) for(int x=crop.l;x<crop.r;x++){
            int c=color(x,y);
            if(hi(c)<150){xs[x-crop.l]++;ys[y-crop.t]++;ink++;}
            if(lo(c)>195) white++;
        }
        double area=crop.w()*(double)crop.h();
        if(white/area<.48 || ink/area<.018 || ink/area>.34) return null;
        int cut=Math.max(1,ink/500);
        Box b=new Box(crop.l+trim(xs,cut,false),crop.t+trim(ys,cut,false),
                      crop.r-trim(xs,cut,true),crop.b-trim(ys,cut,true));
        if(b.w()<crop.w()*(thumbnail?.68:.43) || b.h()<crop.h()*.60 ||
            Math.abs(b.w()-b.h())>b.w()*.14 || !b.inside(w,h)) return null;
        // Weighted resampling avoids bin jumps on small scaled thumbnails.
        final int n=40;
        float[] signal=new float[n*n];
        for(int y=b.t;y<b.b;y++) for(int x=b.l;x<b.r;x++){
            int c=color(x,y);
            float v=Math.max(0,212-((c>>16&255)*.30f+(c>>8&255)*.59f+(c&255)*.11f));
            if(v==0) continue;
            float a=(x-b.l+.5f)*(n-1)/b.w(),d=(y-b.t+.5f)*(n-1)/b.h();
            int i=(int)d*n+(int)a; a-=(int)a;d-=(int)d;
            signal[i]+=v*(1-a)*(1-d);signal[i+1]+=v*a*(1-d);
            signal[i+n]+=v*(1-a)*d;signal[i+n+1]+=v*a*d;
        }
        float mean=0;
        for(float value:signal) mean+=value/signal.length;
        double norm=0;
        for(int i=0;i<signal.length;i++){signal[i]-=mean;norm+=signal[i]*signal[i];}
        if(norm<1) return null;
        for(int i=0;i<signal.length;i++) signal[i]/=(float)Math.sqrt(norm);
        return new Mark(b,signal);
    }
    private static int trim(int[] counts,int limit,boolean reverse){
        int i=0;
        while(i<counts.length-1 && (limit-=counts[reverse?counts.length-1-i:i])>=0) i++;
        return i;
    }
    static final class Search {
        double best=-1,runner=-1;
        Box hit;
        void consider(Box box,double score){
            if(score>best){runner=best;best=score;hit=box;}
            else runner=Math.max(runner,score);
        }
        boolean unique(){return best>=.79 && best-runner>.085;}
        boolean unsure(){return best>=.64 && !unique();}
    }
    Search find(Mark key,Grid grid){
        Search result=new Search();
        for(Box cell:grid.cells){
            Mark m=extract(cell,true);
            if(m!=null) result.consider(cell,key.compare(m));
        }
        return result;
    }

    // Locate the white landscape glyph by its frame, dark opening and filled base.
    Box albumButton(Box anchor){
        int from=Math.max(h*7/10,anchor.y()-w/9),to=Math.min(h-h/16,anchor.y()+w/8);
        Box best=null;
        double peak=.78;
        int stride=Math.max(1,w/440);
        for(int width=w/26;width<=w/15;width+=stride){
            int height=width*4/5;
            for(int y=from;y+height<to;y+=stride) for(int x=w*77/100;x+width<w-w/40;x+=stride){
                if(lo(color(x+width/2,y))<180) continue;
                int pass=0;
                for(int k=1;k<=8;k++){
                    int xx=x+width*k/9,yy=y+height*k/9;
                    if(lo(color(xx,y+height/20))>180) pass++;
                    if(lo(color(x+width/20,yy))>180) pass++;
                    if(lo(color(x+width-width/20,yy))>180) pass++;
                    if(lo(color(xx,y+height*9/10))>180) pass++;
                    if(lo(color(xx,y+height*3/4))>180) pass++;
                    if(hi(color(xx,y+height/3))<196) pass++;
                }
                if(hi(color(x+width/2,y+height/3))>180) continue;
                double score=pass/48.0;
                if(score>peak){peak=score;best=new Box(x,y,x+width,y+height);}
            }
        }
        return best;
    }

    Box launcherIcon(Box caption){
        // Find the strongest icon contrast above the label. Never shift into another column.
        int size=Math.min(w/6,caption.h()*5);
        int low=Math.max(size/2,caption.t-size*4/5),high=caption.t-size/3;
        int radius=size/3,center=caption.x(),score=0,cy=0;
        if(center<radius || center+radius+2>=w) return null;
        for(int y=low;y<=high && y+radius+2<h;y+=2){
            int count=0;
            for(int b=y-radius;b<y+radius;b+=3) for(int a=center-radius;a<center+radius;a+=3){
                int u=color(a,b),v=color(a+2,b+2);
                if(Math.abs(lo(u)-lo(v))+Math.abs(hi(u)-hi(v))>45) count++;
            }
            if(count>score){score=count;cy=y;}
        }
        if(score<6 || cy<=0) return null;
        int inner=Math.max(4,size/5);
        return new Box(center-inner,cy-inner,center+inner,cy+inner);
    }
}
