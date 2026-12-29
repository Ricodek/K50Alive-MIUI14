package dev.ricodek.k50alive;
import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import java.io.*;
import java.lang.reflect.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Cross-process state sync, strict fail-open ownership guard, high-priority
 * power broadcast sender, and cgroup anti-freeze helper.
 * All slow Binder queries run off the hot path on K50OwnerAsync.
 */
final class StateSync {
 static final String TAG="K50Alive";
 static final String PKG_SELF="dev.ricodek.k50alive";
 static final String WP_CLS="dev.ricodek.k50alive.QihangWallpaperService";
 static final String PROP_ACTIVE="sys.k50alive.wp";
 static final String PROP_ALLOW_RESET="sys.k50alive.allow_reset";
 static final String PROP_SLEEP_AT="sys.k50alive.sleep_at";
 static final String PROP_WAKE_AT="sys.k50alive.wake_at";

 private static final long TTL_MS=8000L;
 private static final long PRE_REFRESH_MS=5000L;
 private static final long THROTTLE_MS=250L;

 private static final AtomicBoolean sRefreshing=new AtomicBoolean(false);
 private static volatile boolean sValid;
 private static volatile boolean sOwned;
 private static volatile boolean sAodEnabled=true;
 private static volatile long sUpdatedAt;
 private static volatile long sLastAttempt;
 private static volatile int sEpoch=1;
 private static volatile int sSelfUid=-1;
 private static volatile Context sCtx;

 static volatile boolean sAsleep;
 static volatile long sSleepAtMs;
 static volatile long sWakeAtMs;

 private static Method sPropGet,sPropSet,sSendAsUser;
 private static Object sUserCurrent;
 private static boolean sSysInit;

 private static final ExecutorService sOwnerExec=Executors.newSingleThreadExecutor(r->{
  Thread t=new Thread(r,"K50OwnerAsync");t.setPriority(Thread.NORM_PRIORITY);return t;
 });
 private static final ExecutorService sPowerExec=Executors.newSingleThreadExecutor(r->{
  Thread t=new Thread(r,"K50PowerAsync");t.setPriority(Thread.MAX_PRIORITY);return t;
 });

 private static void initReflect(){
  if(sSysInit)return;
  sSysInit=true;
  try{
   Class<?> sp=Class.forName("android.os.SystemProperties");
   sPropGet=sp.getMethod("get",String.class,String.class);
   sPropSet=sp.getMethod("set",String.class,String.class);
  }catch(Throwable ignored){}
  try{
   sSendAsUser=Context.class.getMethod("sendBroadcastAsUser",Intent.class,UserHandle.class);
   Field f=UserHandle.class.getField("CURRENT");
   sUserCurrent=f.get(null);
  }catch(Throwable ignored){}
 }

 static String propGet(String key,String def){
  initReflect();
  try{
   if(sPropGet!=null){
    Object r=sPropGet.invoke(null,key,def);
    if(r instanceof String)return (String)r;
   }
  }catch(Throwable ignored){}
  return def;
 }

 static void propSet(String key,String val){
  initReflect();
  try{
   if(sPropSet!=null)sPropSet.invoke(null,key,val);
  }catch(Throwable ignored){}
 }

 static long propGetLong(String key,long def){
  try{return Long.parseLong(propGet(key,String.valueOf(def)));}catch(Throwable ignored){return def;}
 }

 static Context systemContext(){
  if(sCtx!=null)return sCtx;
  try{
   Class<?> at=Class.forName("android.app.ActivityThread");
   Object thread=at.getMethod("currentActivityThread").invoke(null);
   if(thread!=null){
    Object c=at.getMethod("getSystemContext").invoke(thread);
    if(c instanceof Context){sCtx=(Context)c;return sCtx;}
   }
  }catch(Throwable ignored){}
  try{
   Class<?> at=Class.forName("android.app.ActivityThread");
   Object app=at.getMethod("currentApplication").invoke(null);
   if(app instanceof Context){sCtx=(Context)app;return sCtx;}
  }catch(Throwable ignored){}
  return null;
 }

 static void setContext(Context ctx){
  if(ctx==null)return;
  try{
   Context app=ctx.getApplicationContext();
   sCtx=app!=null?app:ctx;
  }catch(Throwable ignored){sCtx=ctx;}
 }

 static int selfUid(Context ctx){
  if(sSelfUid>0)return sSelfUid;
  Context c=ctx!=null?ctx:systemContext();
  if(c==null)return -1;
  try{
   sSelfUid=c.getPackageManager().getPackageUid(PKG_SELF,0);
  }catch(Throwable ignored){}
  return sSelfUid;
 }

 static void invalidate(){
  sEpoch++;
  sValid=false;
  sLastAttempt=0L;
 }

 static boolean isResetAllowed(){
  return "1".equals(propGet(PROP_ALLOW_RESET,"0"));
 }

 static boolean isSleepingProp(){
  long sl=propGetLong(PROP_SLEEP_AT,0L);
  long wk=propGetLong(PROP_WAKE_AT,0L);
  return sl>0L&&sl>=wk;
 }

 static boolean isAodEnabledFast(){
  return sAodEnabled;
 }

 /**
  * Non-blocking strict fail-open ownership check.
  * Never executes Binder calls on caller thread; schedules async refresh.
  */
 static boolean isOwnedFast(){
  return isOwnedFast(null);
 }

 static boolean isOwnedFast(Context ctx){
  if(ctx!=null)setContext(ctx);
  long now=SystemClock.uptimeMillis();
  if(sValid&&now>=sUpdatedAt&&(now-sUpdatedAt)<TTL_MS){
   if((now-sUpdatedAt)>=PRE_REFRESH_MS)refreshOwnershipAsync(ctx);
   return sOwned;
  }
  refreshOwnershipAsync(ctx);
  // Allow fast cross-process mirror ONLY when PROP_ACTIVE=="1" was written by system_server
  // and we haven't explicitly observed a lost state yet.
  return sValid?false:"1".equals(propGet(PROP_ACTIVE,"0"));
 }

 static void refreshOwnershipAsync(Context ctx){
  if(ctx!=null)setContext(ctx);
  long now=SystemClock.uptimeMillis();
  if(sLastAttempt>0L&&now>=sLastAttempt&&(now-sLastAttempt)<THROTTLE_MS)return;
  if(!sRefreshing.compareAndSet(false,true))return;
  sLastAttempt=now;
  final Context c=ctx!=null?ctx:systemContext();
  final int ep=sEpoch;
  sOwnerExec.execute(()->{
   try{
    refreshSync(c,ep);
   }finally{
    sRefreshing.set(false);
   }
  });
 }

 private static void refreshSync(Context c,int ep){
  if(c==null)return;
  boolean owned=false;
  boolean queried=false;
  try{
   WallpaperManager wm=(WallpaperManager)c.getSystemService(Context.WALLPAPER_SERVICE);
   if(wm!=null){
    WallpaperInfo info=wm.getWallpaperInfo();
    int lockId=-1;
    try{lockId=wm.getWallpaperId(WallpaperManager.FLAG_LOCK);}catch(Throwable ignored){}
    owned=(info!=null&&PKG_SELF.equals(info.getPackageName())&&lockId<0);
    queried=true;
   }
  }catch(Throwable ignored){}
  try{
   int aod=Settings.Secure.getInt(c.getContentResolver(),"doze_always_on",1);
   sAodEnabled=(aod==1);
  }catch(Throwable ignored){}
  if(queried&&ep==sEpoch){
   sOwned=owned;
   sValid=true;
   sUpdatedAt=SystemClock.uptimeMillis();
   if("android".equals(c.getPackageName())){
    propSet(PROP_ACTIVE,owned?"1":"0");
   }
  }
 }

 static void sendCmd(Context ctx,int mode,boolean animate,String src,int clockVis){
  final Context c=ctx!=null?ctx:systemContext();
  if(c==null)return;
  sPowerExec.execute(()->{
   try{
    initReflect();
    Intent i=new Intent(QihangWallpaperService.ACTION_CMD);
    i.setPackage(PKG_SELF);
    i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND|Intent.FLAG_RECEIVER_REGISTERED_ONLY);
    if(mode>=0)i.putExtra(QihangWallpaperService.EXTRA_MODE,mode);
    i.putExtra(QihangWallpaperService.EXTRA_ANIMATE,animate);
    if(src!=null)i.putExtra(QihangWallpaperService.EXTRA_SRC,src);
    if(clockVis>=0)i.putExtra(QihangWallpaperService.EXTRA_CLOCK_VIS,clockVis);
    if("android".equals(c.getPackageName())&&sSendAsUser!=null&&sUserCurrent!=null){
     sSendAsUser.invoke(c,i,sUserCurrent);
    }else{
     c.sendBroadcast(i);
    }
   }catch(Throwable t){
    Log.w(TAG,"sendCmd err",t);
   }
  });
 }

 static void thawSelf(Context ctx){
  try{
   int uid=selfUid(ctx);
   if(uid<=0)return;
   File uidDir=new File("/sys/fs/cgroup/apps/uid_"+uid);
   if(!uidDir.isDirectory())return;
   File[] subs=uidDir.listFiles();
   if(subs==null)return;
   for(File sub:subs){
    if(!sub.isDirectory()||!sub.getName().startsWith("pid_"))continue;
    File freeze=new File(sub,"cgroup.freeze");
    File ev=new File(sub,"cgroup.events");
    if(!freeze.exists())continue;
    boolean frozen=false;
    if(ev.exists()){
     try(BufferedReader br=new BufferedReader(new FileReader(ev))){
      String line;
      while((line=br.readLine())!=null){
       if(line.contains("frozen 1")){frozen=true;break;}
      }
     }
    }
    if(frozen){
     try(FileOutputStream fos=new FileOutputStream(freeze)){
      fos.write("0\n".getBytes());
      fos.flush();
     }
    }
   }
  }catch(Throwable ignored){}
 }

 static boolean isSelfPid(int pid){
  if(pid<=0)return false;
  try(BufferedReader br=new BufferedReader(new FileReader("/proc/"+pid+"/cmdline"))){
   String line=br.readLine();
   return line!=null&&line.contains(PKG_SELF);
  }catch(Throwable ignored){return false;}
 }
}
