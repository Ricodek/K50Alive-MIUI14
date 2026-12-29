package dev.ricodek.k50alive;
import android.graphics.*;
import android.os.SystemClock;
import java.util.*;
import java.text.*;

/**
 * Shared AGSL GPU renderer used by BOTH Orb (preview View) and
 * QihangWallpaperService (single-Surface HardwareCanvas WallpaperService).
 * Implements official OpenAlive/HyperAlive lens_photo_frag.glsl optical lens
 * distortion, off-center (0, -200) pivot flow, +50% AOD saturation, procedural
 * diagonal pearl decorator, 1:1 clock sync, and crisp Flyme AOD battery capsule.
 */
final class OrbRenderer {
 static final String PROGRAM =
 "uniform shader photo; uniform shader veil; uniform shader mist;"+
 "uniform float2 size; uniform float2 center; uniform float scale;"+
 "uniform float distortion; uniform float blur; uniform float decorAlpha;"+
 "uniform float2 photoSpin; uniform float2 decorSpin;"+
 "half4 main(float2 p){"+
 "if(scale>=1.239&&distortion<=0.0005&&blur<=0.01&&decorAlpha<=0.0005)return photo.eval(p);"+
 "float2 uv=p/size.x;"+
 "float2 uvCenter=center/size.x;"+
 "float2 r=uv-uvCenter;"+
 "float dist=length(r);"+
 "if(dist>scale)return half4(0.,0.,0.,1.);"+
 "float alpha=distortion/max(scale,0.0001);"+
 "float2 distorted=r*(1.0-alpha*dot(r,r));"+
 "float uZoom=1.0/(min(scale,0.5)*4.0);"+
 "float2 distortionPx=(uvCenter+(r+distorted)*uZoom)*size.x;"+
 "float2 mid=size*0.5;"+
 "float2 rel=distortionPx-center;"+
 "float2 piv=float2(0.0,size.y*(200.0/2712.0));"+
 "float2 rp=rel-piv;"+
 "float2 rotP=float2(rp.x*photoSpin.x-rp.y*photoSpin.y,rp.x*photoSpin.y+rp.y*photoSpin.x)+piv;"+
 "float2 q=mid+rotP;"+
 "half4 color=photo.eval(q);"+
 "float bNorm=clamp(blur/22.0,0.0,1.0);"+
 "if(bNorm>0.001){"+
 "half4 vC=veil.eval(q);"+
 "half4 mC=mist.eval(q);"+
 "float vMix=smoothstep(0.0,0.72,bNorm);"+
 "float mMix=0.28*smoothstep(0.32,1.0,bNorm);"+
 "color=mix(color,vC,half(vMix));"+
 "color=mix(color,mC,half(mMix));"+
 "}"+
 "float rho=dist/max(scale,0.0001);"+
 "if(decorAlpha>0.0001){"+
 "half luma=dot(color.rgb,half3(0.2125,0.7154,0.0721));"+
 "color.rgb=mix(half3(luma),color.rgb,half(1.0+decorAlpha*0.5));"+
 "float2 dn=r/max(scale,0.0001);"+
 "float2 dr=float2(dn.x*decorSpin.x-dn.y*decorSpin.y,dn.x*decorSpin.y+dn.y*decorSpin.x);"+
 "float diag=clamp(0.5+0.42*dr.x-0.48*dr.y,0.0,1.0);"+
 "float rim=smoothstep(0.45,1.0,rho);"+
 "float hl=pow(max(diag,0.0),2.2)*(0.20+0.24*rim);"+
 "float sh=pow(max(1.0-diag,0.0),2.0)*(0.14+0.16*rim);"+
 "color.rgb=color.rgb*half(1.0-sh*decorAlpha)+half3(0.96,0.98,1.0)*(half(1.0)-color.rgb)*half(hl*decorAlpha);"+
 "}"+
 "float glassRim=smoothstep(0.84,0.995,rho)*clamp(distortion/9.0,0.0,1.0);"+
 "if(glassRim>0.005){"+
 "color.rgb=mix(color.rgb,half3(0.95,0.98,1.0),half(glassRim*0.14));"+
 "}"+
 "float edgeAA=1.0-smoothstep(scale-0.0025,scale,dist);"+
 "return mix(half4(0.,0.,0.,1.),color,half(edgeAA));}";

 final RuntimeShader fx=new RuntimeShader(PROGRAM);
 final Paint paint=new Paint(3);
 final Motion motion=new Motion();
 final RectF capRect=new RectF();
 final RectF fillRect=new RectF();
 final RectF nubRect=new RectF();
 Bitmap image,veil,mist;
 float position=.335f,speed=1f;
 int mode,boundW,boundH;
 boolean real,drift,drawClock=true;
 boolean clockHidden;
 float clockAlpha=1f;
 long lastAlphaNow;
 int batteryPct=-1;
 boolean charging;
 long minute=-1;
 final SimpleDateFormat fmt=new SimpleDateFormat("HH mm M月d日 E",Locale.CHINA);
 String hours,minutes,day;
 final Typeface face=Typeface.create("sans-serif-condensed",Typeface.NORMAL);
 final Typeface labelFace=Typeface.create("sans-serif-medium",Typeface.NORMAL);

 OrbRenderer(Bitmap b){
  if(b!=null)setImage(b);
  go(Motion.AOD,false);
 }

 static Bitmap blur(Bitmap b,int passes,int radius){
  int w=b.getWidth(),h=b.getHeight();int[] pix=new int[w*h],tmp=new int[w*h];
  int div=radius*2+1,half=radius;
  b.getPixels(pix,0,w,0,0,w,h);
  for(int pass=0;pass<passes;pass++)for(int dir=0;dir<2;dir++){
   int width=dir==0?w:h,height=dir==0?h:w;
   for(int y=0;y<height;y++)for(int x=0;x<width;x++){
    int rr=0,g=0,bb=0;
    for(int j=-radius;j<=radius;j++){int v=pix[y*width+Math.min(width-1,Math.max(0,x+j))];rr+=v>>16&255;g+=v>>8&255;bb+=v&255;}
    tmp[x*height+y]=0xff000000|((rr+half)/div<<16)|((g+half)/div<<8)|(bb+half)/div;
   }
   int[] swap=tmp;tmp=pix;pix=swap;
  }
  return Bitmap.createBitmap(pix,w,h,Bitmap.Config.ARGB_8888);
 }

 private void bind(String name,Bitmap b,int w,int h){
  BitmapShader shader=new BitmapShader(b,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
  Matrix m=new Matrix();m.setScale(w/(float)b.getWidth(),h/(float)b.getHeight());
  shader.setLocalMatrix(m);shader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);fx.setInputShader(name,shader);
 }

 void setImage(Bitmap b){
  if(b==null)return;
  image=b;
  int vh=Math.round(305f*b.getHeight()/Math.max(1,b.getWidth()));
  Bitmap v=Bitmap.createScaledBitmap(b,305,Math.max(1,vh),true);
  veil=blur(v,3,3);
  int mh=Math.round(152f*b.getHeight()/Math.max(1,b.getWidth()));
  Bitmap ms=Bitmap.createScaledBitmap(v,152,Math.max(1,mh),true);
  mist=blur(ms,2,4);
  boundW=boundH=0;
 }

 void bindAll(int w,int h){
  if(w>0&&h>0&&image!=null&&veil!=null&&mist!=null){
   bind("photo",image,w,h);bind("veil",veil,w,h);bind("mist",mist,w,h);boundW=w;boundH=h;
  }
 }

 void setClockVisible(boolean visible){
  clockHidden=!visible;
 }

 void setBattery(int pct,boolean isCharging){
  batteryPct=pct;
  charging=isCharging;
 }

 void go(int target,boolean animate){
  go(target,animate,SystemClock.uptimeMillis());
 }

 void go(int target,boolean animate,long now){
  motion.real=real;
  mode=target;
  motion.go(target,animate,now,speed);
  if(!animate)clockAlpha=clockHidden?0f:1f;
  lastAlphaNow=now;
 }

 void tick(long now){
  motion.real=real;
  motion.tick(now);
  float target=clockHidden?0f:1f;
  float dt=(lastAlphaNow==0||now<=lastAlphaNow)?0.016f:Math.min(.05f,(now-lastAlphaNow)*.001f);
  lastAlphaNow=now;
  float step=dt/.15f; // smooth ~150ms fade for bouncer/occluded
  if(clockAlpha<target)clockAlpha=Math.min(target,clockAlpha+step);
  else if(clockAlpha>target)clockAlpha=Math.max(target,clockAlpha-step);
 }

 boolean needsNextFrame(boolean windowVisible){
  float target=clockHidden?0f:1f;
  if(motion.moving)return true;
  if(Math.abs(clockAlpha-target)>.01f)return true;
  if(mode==Motion.AOD&&windowVisible){
   return !real||motion.idleAge<3.65f;
  }
  return false;
 }

 void render(Canvas c,int iw,int ih){
  if(iw<=0||ih<=0||image==null||veil==null||mist==null)return;
  if(boundW!=iw||boundH!=ih)bindAll(iw,ih);
  float w=iw,h=ih,x=w*.5f,y=h*position;
  if(drift){
   float dWeight=motion.clockT;
   if(dWeight>.001f){
    long m=System.currentTimeMillis()/60000;
    x+=w*.012f*(float)Math.sin(m)*dWeight;
    y+=h*.008f*(float)Math.cos(m)*dWeight;
   }
  }
  float cy=y+(h*.5f-y)*motion.v[Motion.Y_FRAC];
  double pRad=Math.toRadians(motion.v[Motion.PHOTO_ANGLE]);
  double dRad=Math.toRadians(-motion.v[Motion.DECOR_ANGLE]);
  fx.setFloatUniform("size",w,h);
  fx.setFloatUniform("center",x,cy);
  fx.setFloatUniform("scale",motion.v[Motion.SCALE]);
  fx.setFloatUniform("distortion",motion.v[Motion.DISTORTION]);
  fx.setFloatUniform("blur",motion.v[Motion.BLUR]);
  fx.setFloatUniform("decorAlpha",motion.v[Motion.DECOR_ALPHA]);
  fx.setFloatUniform("photoSpin",(float)Math.cos(pRad),(float)Math.sin(pRad));
  fx.setFloatUniform("decorSpin",(float)Math.cos(dRad),(float)Math.sin(dRad));
  paint.setStyle(Paint.Style.FILL);
  paint.setColor(Color.WHITE);
  paint.setShader(fx);
  c.drawRect(0,0,w,h,paint);
  paint.setShader(null);

  float opacity=motion.v[Motion.OPACITY]*clockAlpha;
  if(!drawClock||opacity<.015f)return;
  long now=System.currentTimeMillis();
  if(now/60000!=minute){
   minute=now/60000;
   String[] fields=fmt.format(new Date(now)).split(" ",3);
   hours=fields[0];minutes=fields[1];day=fields[2];
  }
  float t=motion.clockT;
  float lift=motion.v[Motion.LIFT];
  float lockY=h*.164f;
  float base=lockY+(y-lockY)*t-h*.022f*lift;
  float sc=1f-.05f*lift;
  paint.setColor(Color.WHITE);
  paint.setTextAlign(Paint.Align.CENTER);
  paint.setTypeface(face);
  paint.setTextSize(w*(.157f-.049f*t)*sc);
  paint.setShadowLayer(.015f*w,0,2,Math.round(100*opacity)<<24);
  float dx=(paint.measureText(hours+":")*.5f)*(1f-Motion.ease(.22f,.92f,t));
  float dy=.064f*w*sc*Motion.ease(.06f,.78f,t);
  paint.setAlpha(Math.round(255*opacity));
  c.drawText(hours,x-dx,base-dy+.035f*w*sc,paint);
  c.drawText(minutes,x+dx,base+dy+.035f*w*sc,paint);
  if(t<.42f){
   paint.setAlpha(Math.round(255*opacity*(1f-Motion.ease(.10f,.42f,t))));
   c.drawText(":",x,base+.035f*w*sc,paint);
  }
  float dateY=base+(.125f+.185f*t)*w*sc;
  paint.setTextSize(.035f*w*sc);
  paint.setAlpha(Math.round(245*opacity));
  c.drawText(day,x,dateY,paint);

  // AOD battery capsule + percentage (fades smoothly with clock motion).
  if(batteryPct>=0&&t>.35f){
   float bAlpha=Motion.ease(.35f,.78f,t)*opacity;
   if(bAlpha>.02f){
    float by=dateY+.048f*w*sc;
    String pctText=batteryPct+"%";
    paint.setTypeface(labelFace);
    paint.setTextSize(.029f*w*sc);
    paint.setTextAlign(Paint.Align.LEFT);
    float textW=paint.measureText(pctText);
    float capW=.052f*w*sc,capH=.024f*w*sc,nubW=.0045f*w*sc,gap=.012f*w*sc;
    float totalW=capW+nubW+gap+textW;
    float startX=x-totalW*.5f;
    float topY=by-capH*.5f-.009f*w*sc;
    int accent=charging?0xff4ade80:0xffffffff;
    int strokeCol=(Color.argb(Math.round(200*bAlpha),255,255,255));
    paint.setShadowLayer(0,0,0,0);
    // Outer capsule
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(Math.max(1.5f,.0028f*w*sc));
    paint.setColor(strokeCol);
    capRect.set(startX,topY,startX+capW,topY+capH);
    c.drawRoundRect(capRect,capH*.32f,capH*.32f,paint);
    // Terminal nub
    paint.setStyle(Paint.Style.FILL);
    float nubH=capH*.42f;
    nubRect.set(startX+capW+.0015f*w*sc,topY+(capH-nubH)*.5f,startX+capW+nubW,topY+(capH+nubH)*.5f);
    c.drawRoundRect(nubRect,nubW*.5f,nubW*.5f,paint);
    // Fill bar
    float pad=.004f*w*sc;
    float frac=Math.max(.08f,Math.min(1f,batteryPct/100f));
    fillRect.set(capRect.left+pad,capRect.top+pad,capRect.left+pad+(capRect.width()-pad*2f)*frac,capRect.bottom-pad);
    paint.setColor(Color.argb(Math.round((charging?240:215)*bAlpha),Color.red(accent),Color.green(accent),Color.blue(accent)));
    c.drawRoundRect(fillRect,capH*.2f,capH*.2f,paint);
    // Percentage text
    paint.setShadowLayer(.012f*w,0,2,Math.round(90*bAlpha)<<24);
    paint.setColor(Color.argb(Math.round(235*bAlpha),255,255,255));
    c.drawText(pctText,startX+capW+nubW+gap,by,paint);
   }
  }
  paint.clearShadowLayer();
  paint.setStyle(Paint.Style.FILL);
 }

 static Bitmap demo(){
  Bitmap b=Bitmap.createBitmap(1220,2712,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);Paint p=new Paint(3);
  p.setShader(new LinearGradient(0,0,650,2712,new int[]{0xff0b143b,0xff635ac5,0xffff9b99,0xff37166c},null,Shader.TileMode.CLAMP));c.drawPaint(p);
  p.setShader(new RadialGradient(830,1050,355,0xfffff4cc,0xffffa790,Shader.TileMode.CLAMP));c.drawCircle(830,1050,355,p);
  Random rnd=new Random(6);p.setShader(null);p.setColor(0xccffffff);for(int i=0;i<180;i++)c.drawCircle(rnd.nextInt(1220),rnd.nextInt(900),rnd.nextFloat()*3,p);
  for(int i=0;i<7;i++){Path path=new Path();path.moveTo(0,2712);for(int j=0;j<=1220;j+=4)path.lineTo(j,(float)(1340+i*185+170*Math.sin(j*.004+i*2)+25*Math.sin(j*.012+i)));path.lineTo(1220,2712);path.close();
   p.setShader(new LinearGradient(0,1200+i*185,0,1910+i*185,Color.rgb(129-17*i,81-10*i,177-17*i),0xff0b143b,Shader.TileMode.CLAMP));c.drawPath(path,p);}
  return b;
 }
}
