package dev.ricodek.k50alive;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.os.*;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.*;

/**
 * Single-Surface unified live WallpaperService hosting AOD, Lockscreen, and Home
 * on ONE HardwareCanvas Surface so there is zero Surface rebuild or cut flicker.
 */
public final class QihangWallpaperService extends WallpaperService {
 static final String TAG="K50Alive";
 public static final String ACTION_CMD="dev.ricodek.k50alive.CMD";
 public static final String ACTION_RELOAD="dev.ricodek.k50alive.RELOAD";
 public static final String EXTRA_MODE="mode";
 public static final String EXTRA_ANIMATE="animate";
 public static final String EXTRA_SRC="src";
 public static final String EXTRA_CLOCK_VIS="clock_visible";

 @Override
 public Engine onCreateEngine(){
  return new UnifiedEngine();
 }

 final class UnifiedEngine extends Engine {
  private HandlerThread renderThread;
  private Handler renderHandler;
  private Choreographer choreographer;
  private OrbRenderer renderer;
  private PowerManager pm;
  private KeyguardManager km;
  private DisplayManager dm;
  private PowerManager.WakeLock wakeLock;
  private BroadcastReceiver receiver;

  private volatile boolean destroyed;
  private volatile boolean surfaceValid;
  private volatile boolean engineVisible=true;
  private volatile boolean frameScheduled;
  private volatile boolean dozeTimerScheduled;
  private volatile boolean pendingWakeExpand;
  private volatile long lastSleepCmdMs;
  private volatile long lastWakeCmdMs;
  private volatile long lastBioUnlockMs;
  private int surfaceW=1220,surfaceH=2712;

  private final Runnable wakeExpandFallback=()->triggerPendingWakeExpand("timeout");
  private final Runnable wakeExpandLit=()->triggerPendingWakeExpand("display_on");

  private final DisplayManager.DisplayListener displayListener=new DisplayManager.DisplayListener(){
   @Override public void onDisplayAdded(int id){}
   @Override public void onDisplayRemoved(int id){}
   @Override public void onDisplayChanged(int id){
    if(id!=Display.DEFAULT_DISPLAY||!pendingWakeExpand||destroyed||dm==null)return;
    Display d=dm.getDisplay(Display.DEFAULT_DISPLAY);
    if(d!=null&&d.getState()==Display.STATE_ON){
     Handler h=renderHandler;
     if(h!=null){
      h.removeCallbacks(wakeExpandFallback);
      h.removeCallbacks(wakeExpandLit);
      h.postDelayed(wakeExpandLit,25L);
     }
    }
   }
  };

  private void triggerPendingWakeExpand(String reason){
   if(!pendingWakeExpand||destroyed||renderer==null)return;
   pendingWakeExpand=false;
   if(renderHandler!=null){
    renderHandler.removeCallbacks(wakeExpandFallback);
    renderHandler.removeCallbacks(wakeExpandLit);
   }
   long now=SystemClock.uptimeMillis();
   if(renderer.mode==Motion.AOD){
    renderer.go(Motion.LOCK,true,now);
    Log.i(TAG,"wake expand start reason="+reason);
    scheduleFrame(true);
   }
  }

  private void cancelPendingWakeExpand(){
   pendingWakeExpand=false;
   if(renderHandler!=null){
    renderHandler.removeCallbacks(wakeExpandFallback);
    renderHandler.removeCallbacks(wakeExpandLit);
   }
  }

  @Override
  public WallpaperColors onComputeColors(){
   // Clean neutral blue palette so Android 13 Monet never extracts brown from dark AOD frames.
   return new WallpaperColors(
     Color.valueOf(0xFF2B6CB0),
     Color.valueOf(0xFF60A5FA),
     Color.valueOf(0xFF93C5FD),
     WallpaperColors.HINT_SUPPORTS_DARK_THEME);
  }

  private final Choreographer.FrameCallback frameCb=new Choreographer.FrameCallback(){
   @Override public void doFrame(long frameTimeNanos){
    frameScheduled=false;
    drawFrame(true);
   }
  };

  private final Runnable dozeTick=new Runnable(){
   @Override public void run(){
    dozeTimerScheduled=false;
    drawFrame(true);
   }
  };

  private void acquireWakeLock(){
   try{
    if(wakeLock==null&&pm!=null){
     wakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"K50Alive:Transition");
     wakeLock.setReferenceCounted(false);
    }
    if(wakeLock!=null&&!wakeLock.isHeld())wakeLock.acquire(6000L);
   }catch(Throwable t){Log.w(TAG,"wl acquire",t);}
  }

  private void releaseWakeLock(){
   try{
    if(wakeLock!=null&&wakeLock.isHeld())wakeLock.release();
   }catch(Throwable ignored){}
  }

  private void postRender(Runnable r){
   Handler h=renderHandler;
   if(h!=null&&!destroyed)h.post(r);
  }

  private int initialMode(){
   try{
    boolean interactive=pm==null||pm.isInteractive();
    if(!interactive)return Motion.AOD;
    boolean locked=km!=null&&km.isKeyguardLocked();
    return locked?Motion.LOCK:Motion.HOME;
   }catch(Throwable ignored){return Motion.LOCK;}
  }

  private void updateBatteryFromIntent(Intent bi){
   if(bi==null||renderer==null)return;
   int level=bi.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);
   int scale=bi.getIntExtra(BatteryManager.EXTRA_SCALE,100);
   int status=bi.getIntExtra(BatteryManager.EXTRA_STATUS,-1);
   int pct=(level>=0&&scale>0)?Math.round(level*100f/scale):-1;
   boolean chg=(status==BatteryManager.BATTERY_STATUS_CHARGING||status==BatteryManager.BATTERY_STATUS_FULL);
   renderer.setBattery(pct,chg);
  }

  @Override
  public void onCreate(SurfaceHolder holder){
   super.onCreate(holder);
   setOffsetNotificationsEnabled(false);
   setTouchEventsEnabled(false);
   pm=(PowerManager)getSystemService(Context.POWER_SERVICE);
   km=(KeyguardManager)getSystemService(Context.KEYGUARD_SERVICE);
   dm=(DisplayManager)getSystemService(Context.DISPLAY_SERVICE);

   renderThread=new HandlerThread("K50AliveRender",android.os.Process.THREAD_PRIORITY_DISPLAY);
   renderThread.start();
   renderHandler=new Handler(renderThread.getLooper());
   if(dm!=null){
    try{dm.registerDisplayListener(displayListener,renderHandler);}catch(Throwable ignored){}
   }

   final int initMode=initialMode();
   postRender(()->{
    choreographer=Choreographer.getInstance();
    Bitmap b=Config.loadBitmap(QihangWallpaperService.this);
    SharedPreferences prefs=Config.prefs(QihangWallpaperService.this);
    renderer=new OrbRenderer(b);
    renderer.real=true;
    renderer.drift=true;
    renderer.drawClock=true;
    renderer.position=prefs.getFloat("y",prefs.getFloat("position",.335f));
    renderer.speed=prefs.getFloat("s",prefs.getFloat("speed",1f));
    try{
     Intent bi=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
     updateBatteryFromIntent(bi);
    }catch(Throwable ignored){}
    renderer.go(initMode,false,SystemClock.uptimeMillis());
    Log.i(TAG,"engine created mode="+initMode+" img="+b.getWidth()+"x"+b.getHeight());
    scheduleFrame(true);
   });

   receiver=new BroadcastReceiver(){
    @Override public void onReceive(Context ctx,Intent intent){
     if(intent==null||destroyed)return;
     String action=intent.getAction();
     if(ACTION_CMD.equals(action)){
      int nextMode=intent.getIntExtra(EXTRA_MODE,-1);
      boolean animate=intent.getBooleanExtra(EXTRA_ANIMATE,true);
      String src=intent.getStringExtra(EXTRA_SRC);
      int clockVis=intent.getIntExtra(EXTRA_CLOCK_VIS,-1);
      postRender(()->handleCmd(nextMode,animate,src==null?"":src,clockVis));
     }else if(ACTION_RELOAD.equals(action)){
      postRender(()->reloadConfig());
     }else if(Intent.ACTION_TIME_TICK.equals(action)){
      postRender(()->{if(renderer!=null&&renderer.mode==Motion.AOD)drawFrame(false);});
     }else if(Intent.ACTION_USER_PRESENT.equals(action)){
      postRender(()->handleCmd(Motion.HOME,true,"user_present",0));
     }else if(Intent.ACTION_BATTERY_CHANGED.equals(action)){
      final Intent copy=intent;
      postRender(()->{
       updateBatteryFromIntent(copy);
       if(renderer!=null&&renderer.mode==Motion.AOD)drawFrame(false);
      });
     }
    }
   };
   IntentFilter f=new IntentFilter();
   f.addAction(ACTION_CMD);
   f.addAction(ACTION_RELOAD);
   f.addAction(Intent.ACTION_TIME_TICK);
   f.addAction(Intent.ACTION_USER_PRESENT);
   f.addAction(Intent.ACTION_BATTERY_CHANGED);
   if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,f,Context.RECEIVER_EXPORTED);
   else registerReceiver(receiver,f);
  }

  private void reloadConfig(){
   if(renderer==null)return;
   Bitmap b=Config.loadBitmap(QihangWallpaperService.this);
   SharedPreferences prefs=Config.prefs(QihangWallpaperService.this);
   renderer.setImage(b);
   renderer.position=prefs.getFloat("y",prefs.getFloat("position",.335f));
   renderer.speed=prefs.getFloat("s",prefs.getFloat("speed",1f));
   Log.i(TAG,"engine reloaded img="+b.getWidth()+"x"+b.getHeight()+" y="+renderer.position+" s="+renderer.speed);
   try{notifyColorsChanged();}catch(Throwable ignored){}
   drawFrame(true);
  }

  private void handleCmd(int nextMode,boolean animate,String src,int clockVis){
   if(renderer==null||destroyed)return;
   long now=SystemClock.uptimeMillis();
   if(clockVis==0)renderer.setClockVisible(false);
   else if(clockVis==1)renderer.setClockVisible(true);

   if(nextMode<0){
    scheduleFrame(true);
    return;
   }

   boolean isSleepSrc="power_sleep".equals(src)||"ui_sleep".equals(src);
   boolean isWakeSrc="power_wake".equals(src)||"ui_wake".equals(src);

   // Smart Command Arbiter to eliminate cross-process races & flicker.
   if("biometric_unlock".equals(src)&&nextMode==Motion.HOME){
    cancelPendingWakeExpand();
    lastBioUnlockMs=now;
   }else if(nextMode==Motion.LOCK&&(now-lastBioUnlockMs)<1200L&&(isWakeSrc||src.startsWith("scrim"))){
    return;
   }
   if(isSleepSrc&&nextMode==Motion.AOD){
    cancelPendingWakeExpand();
    lastSleepCmdMs=now;
    acquireWakeLock();
   }else if(nextMode==Motion.LOCK&&src.startsWith("scrim")&&(now-lastSleepCmdMs)<450L){
    return;
   }
   if(isWakeSrc&&nextMode==Motion.LOCK){
    lastWakeCmdMs=now;
    releaseWakeLock();
   }else if(nextMode==Motion.AOD&&src.startsWith("scrim")&&(now-lastWakeCmdMs)<450L){
    return;
   }

   if(nextMode==Motion.AOD)acquireWakeLock();
   else if(nextMode==Motion.HOME&&!renderer.motion.moving)releaseWakeLock();

   // Hardware brightness sync: hold AOD orb until panel enters STATE_ON (+25ms lit settle, max 110ms).
   if(nextMode==Motion.LOCK&&animate&&renderer.mode==Motion.AOD&&(isWakeSrc||"scrim_keyguard".equals(src))){
    Display d=dm!=null?dm.getDisplay(Display.DEFAULT_DISPLAY):null;
    if(d!=null&&d.getState()!=Display.STATE_ON){
     if(!pendingWakeExpand){
      pendingWakeExpand=true;
      if(renderHandler!=null){
       renderHandler.removeCallbacks(wakeExpandFallback);
       renderHandler.postDelayed(wakeExpandFallback,110L);
      }
      Log.i(TAG,"cmd wake deferred waiting STATE_ON src="+src+" dstate="+d.getState());
     }
     return;
    }
    cancelPendingWakeExpand();
   }

   if(nextMode==Motion.HOME&&"scrim_unlocked".equals(src)&&renderer.mode==Motion.LOCK&&!renderer.motion.moving){
    renderer.go(Motion.HOME,true,now);
   }else if(renderer.mode!=nextMode){
    renderer.go(nextMode,animate,now);
   }
   Log.i(TAG,"cmd mode="+nextMode+" anim="+animate+" src="+src+" cvis="+clockVis);
   scheduleFrame(true);
  }

  private void scheduleFrame(boolean allowDozeFallback){
   if(destroyed||!surfaceValid||renderer==null)return;
   if(choreographer!=null&&!frameScheduled){
    frameScheduled=true;
    choreographer.postFrameCallback(frameCb);
   }
   // During STATE_DOZE, VSync may throttle or stop; keep a 24ms safety timer until settled.
   if(allowDozeFallback&&renderHandler!=null&&!dozeTimerScheduled){
    boolean interactive=pm==null||pm.isInteractive();
    if(!interactive||renderer.mode==Motion.AOD){
     dozeTimerScheduled=true;
     renderHandler.postDelayed(dozeTick,24L);
    }
   }
  }

  private void drawFrame(boolean scheduleNext){
   if(destroyed||!surfaceValid||renderer==null)return;
   SurfaceHolder holder=getSurfaceHolder();
   if(holder==null)return;
   Surface s=holder.getSurface();
   if(s==null||!s.isValid())return;
   long now=SystemClock.uptimeMillis();
   renderer.tick(now);
   Canvas c=null;
   try{
    c=holder.lockHardwareCanvas();
    if(c!=null){
     int cw=c.getWidth()>0?c.getWidth():surfaceW;
     int ch=c.getHeight()>0?c.getHeight():surfaceH;
     renderer.render(c,cw,ch);
    }
   }catch(Throwable t){
    Log.w(TAG,"wp draw error",t);
   }finally{
    if(c!=null){
     try{holder.unlockCanvasAndPost(c);}catch(Throwable ignored){}
    }
   }
   boolean wantMore=renderer.needsNextFrame(engineVisible||renderer.mode==Motion.AOD);
   if(scheduleNext&&wantMore){
    scheduleFrame(true);
   }else if(!wantMore){
    if(renderHandler!=null&&dozeTimerScheduled){
     renderHandler.removeCallbacks(dozeTick);
     dozeTimerScheduled=false;
    }
    releaseWakeLock();
   }
  }

  @Override
  public void onSurfaceCreated(SurfaceHolder holder){
   super.onSurfaceCreated(holder);
   surfaceValid=true;
   postRender(()->{
    try{notifyColorsChanged();}catch(Throwable ignored){}
    drawFrame(true);
   });
  }

  @Override
  public void onSurfaceChanged(SurfaceHolder holder,int format,int width,int height){
   super.onSurfaceChanged(holder,format,width,height);
   surfaceValid=true;
   if(width>0)surfaceW=width;
   if(height>0)surfaceH=height;
   postRender(()->{
    if(renderer!=null)renderer.bindAll(surfaceW,surfaceH);
    drawFrame(true);
   });
  }

  @Override
  public void onSurfaceDestroyed(SurfaceHolder holder){
   surfaceValid=false;
   if(renderHandler!=null){
    renderHandler.removeCallbacks(dozeTick);
    dozeTimerScheduled=false;
   }
   if(choreographer!=null&&frameScheduled){
    try{choreographer.removeFrameCallback(frameCb);}catch(Throwable ignored){}
    frameScheduled=false;
   }
   releaseWakeLock();
   super.onSurfaceDestroyed(holder);
  }

  @Override
  public void onVisibilityChanged(boolean visible){
   super.onVisibilityChanged(visible);
   engineVisible=visible;
   postRender(()->{
    if(renderer==null)return;
    if(visible){
     drawFrame(true);
    }else if(renderer.mode==Motion.HOME&&!renderer.motion.moving){
     if(renderHandler!=null){
      renderHandler.removeCallbacks(dozeTick);
      dozeTimerScheduled=false;
     }
     releaseWakeLock();
    }
   });
  }

  @Override
  public void onDestroy(){
   destroyed=true;
   surfaceValid=false;
   cancelPendingWakeExpand();
   if(dm!=null){
    try{dm.unregisterDisplayListener(displayListener);}catch(Throwable ignored){}
   }
   if(receiver!=null){
    try{unregisterReceiver(receiver);}catch(Throwable ignored){}
    receiver=null;
   }
   if(renderHandler!=null){
    renderHandler.removeCallbacksAndMessages(null);
   }
   releaseWakeLock();
   if(renderThread!=null){
    renderThread.quitSafely();
    renderThread=null;
   }
   super.onDestroy();
  }
 }
}
