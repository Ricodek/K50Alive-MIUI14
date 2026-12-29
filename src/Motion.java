package dev.ricodek.k50alive;

/**
 * Official Flyme / OpenAlive / HyperAlive 10-channel motion timeline.
 * Exact cubic-bezier curves & durations (zero overshoot, zero spring wobble,
 * immediate rotation stop on wake), with 1:1 clock sync bound to scale.
 */
final class Motion {
 static final int AOD=0, LOCK=1, HOME=2;
 static final int N=10;
 static final int BLUR=0, SCALE=1, DISTORTION=2, DECOR_ALPHA=3, DECOR_ANGLE=4,
                  Y_FRAC=5, SPEED=6, PHOTO_ANGLE=7, OPACITY=8, LIFT=9;

 static final float AOD_SCALE=.22f;
 static final float EXPANDED_SCALE=1.24f;
 static final float AOD_DISTORTION=9f;
 static final float AOD_BLUR=22f;
 static final float DEG_PER_SEC=40f;

 static float sat(float x){return Math.min(1f,Math.max(0f,x));}
 static float ease(float a,float b,float x){float t=sat((x-a)/(b-a));return t*t*(3f-2f*t);}

 static final class Curve {
  static final Curve DEFAULT=new Curve(-1,0,0,0);
  static final Curve LINEAR=new Curve(-2,0,0,0);
  static final Curve EASE=new Curve(.33f,0f,.67f,1f);
  static final Curve EXPAND=new Curve(.13f,.04f,0f,1f);
  static final Curve COLLAPSE=new Curve(.37f,.04f,.04f,1f);
  static final Curve DISTORT=new Curve(0f,.5f,0f,1f);
  static final Curve ROTATE=new Curve(.17f,0f,.67f,1f);
  static final Curve CRASH_IN=new Curve(0f,0f,0f,1f);
  static final Curve BLUR_IN=new Curve(.17f,0f,.83f,1f);
  static final Curve DECOR_IN=new Curve(.37f,.02f,.04f,1f);

  final float x1,y1,x2,y2;
  Curve(float x1,float y1,float x2,float y2){this.x1=x1;this.y1=y1;this.x2=x2;this.y2=y2;}
  private static float bez(float s,float c1,float c2){
   float u=1f-s;return 3f*u*u*s*c1+3f*u*s*s*c2+s*s*s;
  }
  float eval(float t){
   if(t<=0f)return 0f;
   if(t>=1f)return 1f;
   if(this==DEFAULT)return t*t*(3f-2f*t);
   if(this==LINEAR)return t;
   float lo=0f,hi=1f,s=t;
   for(int i=0;i<24;i++){
    if(bez(s,x1,x2)<t)lo=s;else hi=s;
    s=(lo+hi)*.5f;
   }
   return bez(s,y1,y2);
  }
 }

 static int transition(int from,int to){
  if(from==AOD)return to==LOCK?0:2;
  if(to==AOD)return from==LOCK?1:3;
  return from==LOCK?4:5;
 }

 static float nearestRotation(float current,float target){
  float d=((target-current)%360f+360f)%360f;
  return target+(d>=180f?360f-d:-d);
 }

 final float[] v=new float[N];
 final float[] from=new float[N];
 final float[] to=new float[N];
 final float[] dur=new float[N];
 final Curve[] curves=new Curve[N];
 final boolean[] tracked=new boolean[N];

 float clockT=1f;
 float idleAge;
 float duration;
 float rate=1f;
 int mode=AOD;
 int lastTr=-1;
 long start,lastNow;
 boolean moving,real;

 private float[] stateOf(int scene){
  if(scene==AOD)return new float[]{AOD_BLUR,AOD_SCALE,AOD_DISTORTION,1f,0f,0f,1f,Float.NaN,1f,0f};
  float op=scene==HOME?0f:1f;
  float lf=scene==HOME?1f:0f;
  return new float[]{0f,EXPANDED_SCALE,0f,0f,-149f,1f,0f,-360f,op,lf};
 }

 private void syncClock(){
  clockT=sat((EXPANDED_SCALE-v[SCALE])/(EXPANDED_SCALE-AOD_SCALE));
 }

 void go(int toMode,boolean animate,long now,float speed){
  if(animate&&toMode==mode)return;
  if(animate)tick(now);
  int prev=mode;
  mode=toMode;
  rate=Math.max(.1f,speed);
  start=now;
  lastNow=now;
  if(!animate){
   float[] s=stateOf(toMode);
   for(int i=0;i<N;i++){v[i]=s[i];from[i]=s[i];to[i]=s[i];dur[i]=0f;curves[i]=Curve.LINEAR;tracked[i]=false;}
   v[PHOTO_ANGLE]=-360f;
   idleAge=0f;
   lastTr=-1;
   duration=0f;
   moving=false;
   syncClock();
   return;
  }
  int tr=transition(prev,toMode);
  lastTr=tr;
  float[] target=stateOf(toMode);
  for(int i=0;i<N;i++){
   from[i]=v[i];
   to[i]=target[i];
   dur[i]=0f;
   curves[i]=Curve.DEFAULT;
   tracked[i]=!Float.isNaN(target[i]);
  }
  switch(tr){
   case 0: // AOD -> LOCK (950ms EXPAND)
    dur[BLUR]=183f;curves[BLUR]=Curve.EASE;
    dur[SCALE]=950f;curves[SCALE]=Curve.EXPAND;
    dur[Y_FRAC]=950f;curves[Y_FRAC]=Curve.EXPAND;
    dur[DISTORTION]=800f;curves[DISTORTION]=Curve.DISTORT;
    dur[DECOR_ALPHA]=33f;curves[DECOR_ALPHA]=Curve.EASE;
    dur[DECOR_ANGLE]=950f;curves[DECOR_ANGLE]=Curve.DEFAULT;
    dur[SPEED]=0f;v[SPEED]=0f;from[SPEED]=0f; // immediate rotation stop on wake
    dur[PHOTO_ANGLE]=24f;curves[PHOTO_ANGLE]=Curve.ROTATE;
    from[PHOTO_ANGLE]=nearestRotation(v[PHOTO_ANGLE],target[PHOTO_ANGLE]);
    dur[OPACITY]=300f;curves[OPACITY]=Curve.EASE;
    dur[LIFT]=300f;curves[LIFT]=Curve.EASE;
    break;
   case 2: // AOD -> HOME (1000ms CRASH_IN)
    dur[BLUR]=183f;curves[BLUR]=Curve.EASE;
    dur[SCALE]=1000f;curves[SCALE]=Curve.CRASH_IN;
    dur[Y_FRAC]=1000f;curves[Y_FRAC]=Curve.CRASH_IN;
    dur[DISTORTION]=900f;curves[DISTORTION]=Curve.DISTORT;
    dur[DECOR_ALPHA]=33f;curves[DECOR_ALPHA]=Curve.EASE;
    dur[DECOR_ANGLE]=1000f;curves[DECOR_ANGLE]=Curve.DEFAULT;
    dur[SPEED]=0f;v[SPEED]=0f;from[SPEED]=0f;
    dur[PHOTO_ANGLE]=24f;curves[PHOTO_ANGLE]=Curve.ROTATE;
    from[PHOTO_ANGLE]=nearestRotation(v[PHOTO_ANGLE],target[PHOTO_ANGLE]);
    dur[OPACITY]=500f;curves[OPACITY]=Curve.EASE;
    dur[LIFT]=500f;curves[LIFT]=Curve.EASE;
    break;
   case 1: // LOCK -> AOD (650ms COLLAPSE)
   case 3: // HOME -> AOD (650ms COLLAPSE)
    dur[BLUR]=650f;curves[BLUR]=Curve.BLUR_IN;
    dur[SCALE]=650f;curves[SCALE]=Curve.COLLAPSE;
    dur[Y_FRAC]=650f;curves[Y_FRAC]=Curve.COLLAPSE;
    dur[DISTORTION]=650f;curves[DISTORTION]=Curve.EASE;
    dur[DECOR_ALPHA]=650f;curves[DECOR_ALPHA]=Curve.EASE;
    dur[DECOR_ANGLE]=650f;curves[DECOR_ANGLE]=Curve.DECOR_IN;
    dur[SPEED]=650f;curves[SPEED]=Curve.DEFAULT;
    tracked[PHOTO_ANGLE]=false; // keep current angle seamlessly
    dur[OPACITY]=450f;curves[OPACITY]=Curve.EASE;
    dur[LIFT]=450f;curves[LIFT]=Curve.EASE;
    idleAge=0f;
    break;
   default: // LOCK <-> HOME (500ms EASE)
    dur[BLUR]=0f;dur[SCALE]=0f;dur[Y_FRAC]=0f;dur[DISTORTION]=0f;
    dur[DECOR_ALPHA]=0f;dur[DECOR_ANGLE]=0f;dur[SPEED]=0f;
    dur[PHOTO_ANGLE]=24f;curves[PHOTO_ANGLE]=Curve.ROTATE;
    from[PHOTO_ANGLE]=nearestRotation(v[PHOTO_ANGLE],target[PHOTO_ANGLE]);
    dur[OPACITY]=220f;curves[OPACITY]=Curve.EASE;
    dur[LIFT]=220f;curves[LIFT]=Curve.EASE;
    break;
  }
  float maxMs=0f;
  for(int i=0;i<N;i++){
   if(tracked[i]){
    dur[i]/=rate;
    if(dur[i]>maxMs)maxMs=dur[i];
   }
  }
  duration=maxMs;
  moving=true;
  syncClock();
 }

 void tick(long now){
  float dt=(lastNow==0||now<=lastNow)?0f:Math.min(.05f,(now-lastNow)*.001f);
  lastNow=now;
  float elapsedMs=Math.max(0f,now-start);
  if(moving){
   boolean done=true;
   for(int i=0;i<N;i++){
    if(!tracked[i])continue;
    float p=dur[i]<=0f?1f:sat(elapsedMs/dur[i]);
    v[i]=from[i]+(to[i]-from[i])*curves[i].eval(p);
    if(p<1f)done=false;
   }
   if(done){
    moving=false;
    for(int i=0;i<N;i++)if(tracked[i])v[i]=to[i];
   }
  }
  if(mode==AOD&&v[SPEED]>0f&&dt>0f){
   float step=dt*rate;
   idleAge+=step;
   float mul=1f;
   if(real){
    if(idleAge>=3.6f)mul=0f;
    else if(idleAge>1.6f)mul=1f-ease(1.6f,3.6f,idleAge);
   }
   if(mul>0f){
    v[PHOTO_ANGLE]=(v[PHOTO_ANGLE]-step*DEG_PER_SEC*v[SPEED]*mul)%360f;
   }
  }
  syncClock();
 }
}
