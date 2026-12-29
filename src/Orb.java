package dev.ricodek.k50alive;
import android.content.*;
import android.graphics.*;
import android.view.*;
import android.os.SystemClock;

/**
 * Thin preview View wrapper over OrbRenderer.
 * Preserves every public/package-private field and method used by Main & Check.
 */
public final class Orb extends View {
 final OrbRenderer core;
 final RuntimeShader fx;
 final Motion motion;
 Bitmap image,veil,mist;
 float position=.335f,speed=1f;
 int mode;
 boolean real,drift,drawClock=true;
 Runnable fallback;

 public Orb(Context c,Bitmap b){
  super(c);
  core=new OrbRenderer(b);
  fx=core.fx;
  motion=core.motion;
  syncFromCore();
  go(0,false);
 }

 private void syncToCore(){
  core.position=position;
  core.speed=speed;
  core.real=real;
  core.drift=drift;
  core.drawClock=drawClock;
 }

 private void syncFromCore(){
  image=core.image;
  veil=core.veil;
  mist=core.mist;
  mode=core.mode;
 }

 static Bitmap blur(Bitmap b,int passes,int radius){return OrbRenderer.blur(b,passes,radius);}
 void setImage(Bitmap b){core.setImage(b);syncFromCore();invalidate();}
 void bindAll(){core.bindAll(getWidth(),getHeight());}

 protected void onSizeChanged(int w,int h,int ow,int oh){core.bindAll(w,h);}
 protected void onDetachedFromWindow(){motion.moving=false;super.onDetachedFromWindow();}

 void go(int target,boolean animate){
  syncToCore();
  core.go(target,animate,SystemClock.uptimeMillis());
  mode=core.mode;
  invalidate();
 }

 protected void onDraw(Canvas c){
  long now=SystemClock.uptimeMillis();
  try{
   syncToCore();
   core.tick(now);
   core.render(c,getWidth(),getHeight());
  }catch(RuntimeException e){
   android.util.Log.e("K50Alive","draw",e);
   if(real)post(()->{if(fallback!=null)fallback.run();});
   return;
  }
  boolean visible=isShown()&&getWindowVisibility()==VISIBLE;
  if(motion.moving)postInvalidateOnAnimation();
  else if(core.needsNextFrame(visible)){
   if(!real)postInvalidateOnAnimation();
   else postInvalidateDelayed(16);
  }
 }

 void render(Canvas c){
  syncToCore();
  core.render(c,getWidth(),getHeight());
 }

 static Bitmap demo(){return OrbRenderer.demo();}
}
