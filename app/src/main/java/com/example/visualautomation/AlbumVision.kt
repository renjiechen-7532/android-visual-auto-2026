package com.example.visualautomation

import kotlin.math.abs
import kotlin.math.sqrt

/** Pixel-only analysis; no gallery permissions or file reads. */
internal data class VisualBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right-left
    val height get() = bottom-top
    val cx get() = (left+right)/2
    val cy get() = (top+bottom)/2
}
internal class VisualFrame(val width: Int, val height: Int, val pixels: IntArray) {
    fun pixel(x: Int, y: Int) = pixels[y*width+x]
    fun dark(x: Int, y: Int): Boolean {
        val p = pixel(x,y)
        return (p shr 16 and 255)<125 && (p shr 8 and 255)<125 && (p and 255)<125
    }
    fun white(x: Int, y: Int): Boolean {
        val p = pixel(x,y)
        val r=p shr 16 and 255; val g=p shr 8 and 255; val b=p and 255
        return minOf(r,g,b)>200 && maxOf(r,g,b)-minOf(r,g,b)<35
    }
    fun neutral(x: Int, y: Int): Boolean {
        val p=pixel(x,y); val r=p shr 16 and 255; val g=p shr 8 and 255; val b=p and 255
        return minOf(r,g,b) in 28..85 && maxOf(r,g,b)-minOf(r,g,b)<20
    }
}
internal object AlbumVision {
    private const val N = 32
    /** Discard margins, preserve the actual dark-mark pattern in a fixed grid. */
    fun signature(f: VisualFrame, b: VisualBox): DoubleArray? {
        if (b.left<0 || b.top<0 || b.right>f.width || b.bottom>f.height ||
            b.width<48 || b.height<48) return null
        var l=b.right; var r=b.left; var t=b.bottom; var bot=b.top
        var count=0; var bright=0
        for(y in b.top until b.bottom) for(x in b.left until b.right) {
            if(f.dark(x,y)){l=minOf(l,x);r=maxOf(r,x+1);t=minOf(t,y);bot=maxOf(bot,y+1);count++}
            if(f.white(x,y)) bright++
        }
        val area=b.width.toDouble()*b.height
        if (count/area !in 0.035..0.48 || bright/area<0.43 || r-l<b.width*0.57 ||
            bot-t<b.height*0.57 || (r-l).toDouble()/(bot-t).coerceAtLeast(1) !in 0.84..1.19) return null
        val values=DoubleArray(N*N)
        for(j in 0 until N) for(i in 0 until N){
            val xl=l+(r-l)*i/N; val xr=l+(r-l)*(i+1)/N
            val yt=t+(bot-t)*j/N; val yb=t+(bot-t)*(j+1)/N
            var n=0; var k=0
            for(y in yt until yb) for(x in xl until xr){n++;if(f.dark(x,y))k++}
            if(n==0)return null
            values[j*N+i]=k.toDouble()/n
        }
        return values
    }
    fun correlation(a: DoubleArray,b: DoubleArray): Double {
        if(a.size!=N*N || b.size!=a.size)return -1.0
        val ma=a.average();val mb=b.average();var xx=0.0;var yy=0.0;var xy=0.0
        for(i in a.indices){val x=a[i]-ma;val y=b[i]-mb;xx+=x*x;yy+=y*y;xy+=x*y}
        return if(xx*yy<1e-8) -1.0 else xy/sqrt(xx*yy)
    }
    fun distance(a:DoubleArray,b:DoubleArray):Double =
        if(a.size!=b.size || a.isEmpty()) 1.0 else a.indices.sumOf { abs(a[it]-b[it]) }/a.size

    /** A weak or competing thumbnail must not be clicked. */
    fun choose(reference: DoubleArray, candidates: List<Pair<VisualBox,DoubleArray>>): VisualBox? {
        val scores=candidates.map { Triple(it.first,correlation(reference,it.second),distance(reference,it.second)) }
            .sortedByDescending { it.second }
        val best=scores.firstOrNull()?:return null
        if(best.second<0.88 || best.third>0.065 || scores.drop(1).any{it.second>=0.76 && best.second-it.second<0.15})return null
        return best.first
    }

    /** Picture glyph: white rectangular outline, in the same row as the scanner's '我的二维码' label. */
    fun scannerIcon(f:VisualFrame, anchor:VisualBox):VisualBox? {
        val x0=(f.width*0.79).toInt();val x1=(f.width*0.97).toInt()
        val y0=(anchor.cy-f.width*0.13).toInt().coerceAtLeast(0)
        val y1=(anchor.cy+f.width*0.13).toInt().coerceAtMost(f.height)
        val rw=x1-x0;val rh=y1-y0
        if(rw<=0||rh<=0)return null
        val seen=BooleanArray(rw*rh);val queue=IntArray(rw*rh);val found=ArrayList<VisualBox>()
        for(i in seen.indices){
            if(seen[i])continue
            seen[i]=true
            if(!f.white(x0+i%rw,y0+i/rw))continue
            var read=0;var size=1;queue[0]=i;var l=rw;var r=0;var t=rh;var b=0
            while(read<size){
                val k=queue[read++];val x=k%rw;val y=k/rw
                l=minOf(l,x);r=maxOf(r,x+1);t=minOf(t,y);b=maxOf(b,y+1)
                for(ny in maxOf(0,y-1)..minOf(rh-1,y+1))for(nx in maxOf(0,x-1)..minOf(rw-1,x+1)){
                    val j=ny*rw+nx
                    if(!seen[j]){seen[j]=true;if(f.white(x0+nx,y0+ny)){queue[size++]=j}}
                }
            }
            val w=r-l;val h=b-t
            if(w<f.width*0.034||w>f.width*0.075||h<f.width*0.023||h>f.width*0.061||
                w.toDouble()/h.coerceAtLeast(1) !in 1.05..1.9||size.toDouble()/(w*h) !in 0.18..0.78)continue
            fun edge(y:Int)= (l until r).count{ x -> (maxOf(t,y-2)..minOf(b-1,y+2)).any{f.white(x+x0,it+y0)} }.toDouble()/w
            if(edge(t)>0.70 && edge(b-1)>0.70)found.add(VisualBox(l+x0,t+y0,r+x0,b+y0))
        }
        return found.singleOrNull()
    }

    private fun runs(from:Int,to:Int,condition:(Int)->Boolean):List<IntRange>{
        val result=ArrayList<IntRange>();var start=-1
        for(i in from until to){
            if(condition(i)){if(start<0)start=i}
            else if(start>=0){result.add(start until i);start=-1}
        }
        if(start>=0)result.add(start until to)
        return result
    }
    private fun mid(r:IntRange)=(r.first+r.last)/2
    data class Grid(val top:Int,val pitch:Double,val cells:List<VisualBox>)
    /** Determine grid from visible separator lines, not from screenshot count or fixed photo index. */
    fun grid(f:VisualFrame, title:VisualBox, camera:VisualBox?, previousTop:Int?, failure:(String)->Unit={}):Grid? {
        fun fail(reason:String):Grid? { failure(reason); return null }
        val w=f.width;val h=f.height;val end=(h*0.965).toInt()
        if(w<320||title.top>h*0.20 || title.cx !in (w*0.25).toInt()..(w*0.75).toInt())return null
        fun rowNeutral(y:Int):Boolean {
            var yes=0;var total=0
            for(x in 2 until w-2 step maxOf(2,w/180)){total++;if(f.neutral(x,y))yes++}
            return yes>=total*0.89
        }
        val allRows=runs(title.bottom.coerceAtLeast(0),end,::rowNeutral)
        val top=previousTop?:run {
            // The toolbar ends at the first thumbnail row. Camera OCR is optional.
            val band = allRows.firstOrNull {
                it.first <= title.bottom + w/15 && it.count() >= maxOf(2,w/160) &&
                    it.last + 1 <= title.bottom + w/6
            }
            val anchored = camera?.let { cam ->
                val low=maxOf(title.bottom,cam.cy-(w*0.27).toInt())
                val high=minOf(cam.top,cam.cy-(w*0.12).toInt())
                allRows.filter{it.last in low..high}.maxOfOrNull{it.last+1}
            }
            anchored ?: band?.let { it.last+1 } ?: return fail("未找到标题栏与首行缩略图的分界")
        }
        if(top<title.bottom||top>=end)return null
        fun colNeutral(x:Int):Boolean{
            var yes=0;var total=0
            for(y in top+4 until end step maxOf(3,w/150)){total++;if(f.neutral(x,y))yes++}
            return total>0 && yes>=total*0.82
        }
        // Detect the current number of columns via consistently neutral vertical separators.
        val colRuns=runs(1,w-1,::colNeutral)
        val grids=(3..5).mapNotNull{n->
            val nominal=w.toDouble()/n
            val seams=(1 until n).map{i->
                colRuns.filter { abs(mid(it)-i*nominal)<w*0.025 && it.count()<w*0.035 }
                    .minByOrNull { abs(mid(it)-i*nominal) }?:return@mapNotNull null
            }
            if(seams.distinct().size!=n-1)return@mapNotNull null
            val pitch=(seams.last().let(::mid)-seams.first().let(::mid)).toDouble()/(n-2)
            if(abs(pitch-nominal)>nominal*0.05)return@mapNotNull null
            Triple(n,pitch,seams)
        }
        if(grids.size!=1)return fail("列分隔线未唯一确定列数，候选数 ${grids.size}")
        val (n,pitch,seams)=grids.single()
        if(camera!=null && previousTop==null && (camera.cx>pitch || camera.cy<top || camera.cy>top+pitch))return null
        val borders=allRows.filter{it.first>=top-2&&it.count()<pitch*0.10}.map(::mid).toMutableList()
        if(previousTop==null) {
            if (camera == null && borders.none { abs(it - (top-2) - pitch) < pitch*0.055 })
                return fail("首行下边界与列宽不匹配")
            borders.add(top-2)
        }
        else if(borders.none{abs(it-top)<pitch*0.035}) {
            // top of a scrolled list may clip the previous row; do not invent a full row.
        }
        val cells=ArrayList<VisualBox>()
        val ordered=borders.distinct().sorted()
        for(k in ordered.indices){
            val y=ordered[k]
            val next=ordered.drop(k+1).firstOrNull{abs((it-y)-pitch)<pitch*0.055}?:continue
            val pad=maxOf(3,(pitch*0.018).toInt())
            if(next>end||y+pad<top)continue
            for(c in 0 until n){
                if(previousTop==null&&y<top+pitch*0.5&&c==0)continue
                val l=if(c==0)0 else seams[c-1].last+1
                val r=if(c==n-1)w else seams[c].first
                val b=VisualBox(l+2,y+pad,r-2,next-pad)
                if(b.width>pitch*0.85&&b.height>pitch*0.85)cells.add(b)
            }
        }
        return if(cells.isEmpty())fail("未找到完整方形缩略图行") else Grid(top,pitch,cells)
    }
}
