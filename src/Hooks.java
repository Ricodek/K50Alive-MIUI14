package dev.ricodek.k50alive;
import android.content.*;
import android.graphics.drawable.Drawable;
import android.os.*;
import android.view.*;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.*;

/**
 * K50Alive v3.0 system-level 3-scope MIUI 14.0.5.0 hooks (22081212C ONLY).
 * Scopes: android (system_server), com.android.systemui, com.miui.aod.
 *
 * Strictly dexdump-verified signatures against K50 Ultra services.jar,
 * miui-services.jar, SystemUI, and MiuiAod.
 *
 * Strict Fail-Open: ALL hooks become zero-op and restore any hidden native views
 * or backgrounds whenever K50Alive is NOT the active unified wallpaper.
 * ZERO modification to fingerprint recognition, PIN/password validation, or unlock logic.
 */
public final class Hooks implements IXposedHookLoadPackage {
 private static final String TAG="K50Alive";
 private static final String PERM_AMBIENT="android.permission.AMBIENT_WALLPAPER";

 // AOD reversible backup state
 private static final WeakHashMap<View,Drawable> sSavedBg=new WeakHashMap<>();
 private static final WeakHashMap<View,Float> sSavedAlpha=new WeakHashMap<>();
 private static WeakReference<View> sAodClock=new WeakReference<>(null);
 private static WeakReference<View> sAodMask=new WeakReference<>(null);
 private static WeakReference<View> sAodBlackBg=new WeakReference<>(null);
 private static WeakReference<View> sAodRoot=new WeakReference<>(null);

 // SystemUI reversible backup state
 private static WeakReference<View> sKgClock=new WeakReference<>(null);
 private static WeakReference<Object> sMiuiWpClient=new WeakReference<>(null);
 private static volatile String sLastScrimState="";
 private static volatile String sLastHidePictorialState="";
 private static volatile boolean sKgOccluded;
 private static volatile boolean sKgBouncer;
 private static volatile boolean sFodVisible;

 static void logErr(Throwable t){android.util.Log.w(TAG,"hook err",t);}

 public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p){
  if(!"V14.0.5.0.TLFCNXM".equals(Build.VERSION.INCREMENTAL)||!"22081212C".equals(Build.MODEL))return;
  if(p==null||p.packageName==null)return;
  try{
   if("android".equals(p.packageName)||"system".equals(p.packageName)){
    installSystemServer(p.classLoader);
   }else if("com.miui.aod".equals(p.packageName)){
    installAod(p.classLoader);
   }else if("com.android.systemui".equals(p.packageName)){
    installSystemUi(p.classLoader);
   }
  }catch(Throwable t){logErr(t);}
 }

 // ───────────────────────── Reflection Helpers ─────────────────────────
 private static Class<?> findClass(String name,ClassLoader cl){
  try{return cl.loadClass(name);}catch(Throwable ignored){return null;}
 }

 private static int hookAll(ClassLoader cl,String clsName,String methodName,XC_MethodHook cb){
  Class<?> c=findClass(clsName,cl);
  if(c==null)return 0;
  int n=0;
  for(Method m:c.getDeclaredMethods()){
   if(methodName.equals(m.getName())){
    try{XposedBridge.hookMethod(m,cb);n++;}catch(Throwable t){logErr(t);}
   }
  }
  return n;
 }

 private static Object getField(Object o,String name){
  if(o==null)return null;
  Class<?> c=o.getClass();
  while(c!=null){
   try{
    Field f=c.getDeclaredField(name);
    f.setAccessible(true);
    return f.get(o);
   }catch(NoSuchFieldException ignored){c=c.getSuperclass();}
   catch(Throwable ignored){return null;}
  }
  return null;
 }

 private static void setField(Object o,String name,Object val){
  if(o==null)return;
  Class<?> c=o.getClass();
  while(c!=null){
   try{
    Field f=c.getDeclaredField(name);
    f.setAccessible(true);
    f.set(o,val);
    return;
   }catch(NoSuchFieldException ignored){c=c.getSuperclass();}
   catch(Throwable ignored){return;}
  }
 }

 // ───────────────────────── 1. system_server (android) ─────────────────────────
 private static void installSystemServer(ClassLoader cl){
  // 1.1 Grant AMBIENT_WALLPAPER permission to dev.ricodek.k50alive
  XC_MethodHook permHook=new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(p.args!=null&&p.args.length>=2&&PERM_AMBIENT.equals(p.args[0])&&StateSync.PKG_SELF.equals(p.args[1])){
     p.setResult(0); // PERMISSION_GRANTED
    }
   }
  };
  hookAll(cl,"com.android.server.pm.permission.PermissionManagerServiceImpl","checkPermission",permHook);
  hookAll(cl,"com.android.server.pm.PackageManagerService","checkPermission",permHook);

  // 1.2 WallpaperManagerService allow + ownership tracking + OEM silent reset guard
  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerService","isSetWallpaperAllowed",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(p.args!=null&&p.args.length>=1&&StateSync.PKG_SELF.equals(p.args[0]))p.setResult(Boolean.TRUE);
   }
  });
  XC_MethodHook wpChanged=new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    StateSync.invalidate();
    StateSync.refreshOwnershipAsync(StateSync.systemContext());
   }
  };
  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerService","bindWallpaperComponentLocked",wpChanged);
  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerService","clearWallpaperLocked",wpChanged);
  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerService","clearWallpaper",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isResetAllowed()||!StateSync.isOwnedFast())return;
    if(p.args!=null&&p.args.length>=1&&"com.miui.miwallpaper".equals(String.valueOf(p.args[0]))){
     android.util.Log.i(TAG,"blocked silent miwallpaper clearWallpaper");
     p.setResult(null);
    }
   }
   protected void afterHookedMethod(MethodHookParam p){
    StateSync.invalidate();
    StateSync.refreshOwnershipAsync(StateSync.systemContext());
   }
  });
  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerService","setWallpaper",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isResetAllowed()||!StateSync.isOwnedFast())return;
    if(p.args!=null&&p.args.length>=2&&p.args[0]==null&&"com.miui.miwallpaper".equals(String.valueOf(p.args[1]))){
     android.util.Log.i(TAG,"blocked silent miwallpaper setWallpaper(null)");
     p.setResult(null);
    }
   }
  });
  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerService","setWallpaperComponentChecked",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isResetAllowed()||!StateSync.isOwnedFast())return;
    if(p.args!=null&&p.args.length>=2&&"com.miui.miwallpaper".equals(String.valueOf(p.args[1]))){
     android.util.Log.i(TAG,"blocked silent miwallpaper setWallpaperComponentChecked");
     p.setResult(null);
    }
   }
  });

  // 1.3 PowerGroup zero-latency power feed-forward (primary display group 0 only)
  Class<?> pg=findClass("com.android.server.power.PowerGroup",cl);
  if(pg!=null){
   try{
    Method m=pg.getDeclaredMethod("setWakefulnessLocked",
      int.class,long.class,int.class,int.class,int.class,String.class,String.class);
    XposedBridge.hookMethod(m,new XC_MethodHook(){
     protected void beforeHookedMethod(MethodHookParam p){
      if(!Integer.valueOf(0).equals(getField(p.thisObject,"mGroupId")))return;
      Object prevObj=getField(p.thisObject,"mWakefulness");
      if(!(prevObj instanceof Integer))return;
      int prev=(Integer)prevObj;
      int next=(Integer)p.args[0];
      if(prev==next)return;
      Context ctx=StateSync.systemContext();
      if(!StateSync.isOwnedFast(ctx))return;
      long now=SystemClock.uptimeMillis();
      if(next==1){ // AWAKE
       StateSync.sAsleep=false;
       StateSync.sSleepAtMs=0L;
       StateSync.sWakeAtMs=now;
       StateSync.propSet(StateSync.PROP_SLEEP_AT,"0");
       StateSync.propSet(StateSync.PROP_WAKE_AT,String.valueOf(now));
       StateSync.thawSelf(ctx);
       android.util.Log.i(TAG,"pg "+prev+"->"+next+" wake");
       StateSync.sendCmd(ctx,Motion.LOCK,true,"power_wake",1);
      }else if((next==0||next==3)&&(prev==1||prev==2)){ // ASLEEP / DOZING
       StateSync.sAsleep=true;
       StateSync.sSleepAtMs=now;
       StateSync.propSet(StateSync.PROP_SLEEP_AT,String.valueOf(now));
       StateSync.propSet(StateSync.PROP_WAKE_AT,"0");
       StateSync.thawSelf(ctx);
       android.util.Log.i(TAG,"pg "+prev+"->"+next+" sleep");
       if(StateSync.isAodEnabledFast()){
        StateSync.sendCmd(ctx,Motion.AOD,true,"power_sleep",1);
       }
      }
     }
    });
   }catch(Throwable t){logErr(t);}
  }

  // 1.4 Screen-off black flash elimination (redirect transient STATE_OFF -> STATE_DOZE & skip ColorFade)
  XC_MethodHook screenStateHook=new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(p.args==null||p.args.length<1||!(p.args[0] instanceof Integer))return;
    int st=(Integer)p.args[0];
    if(st!=1||!StateSync.sAsleep)return;
    if(!StateSync.isOwnedFast()||!StateSync.isAodEnabledFast())return;
    long el=SystemClock.uptimeMillis()-StateSync.sSleepAtMs;
    if(el>=0L&&el<1500L){
     p.args[0]=3; // Display.STATE_DOZE
     StateSync.thawSelf(StateSync.systemContext());
    }
   }
  };
  hookAll(cl,"com.android.server.display.DisplayPowerState","setScreenState",screenStateHook);
  hookAll(cl,"com.android.server.display.DisplayPowerController","setScreenState",screenStateHook);
  hookAll(cl,"com.android.server.display.DisplayPowerControllerImpl","setScreenState",screenStateHook);
  hookAll(cl,"com.android.server.display.DisplayPowerState","prepareColorFade",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.sAsleep||!StateSync.isOwnedFast()||!StateSync.isAodEnabledFast())return;
    long el=SystemClock.uptimeMillis()-StateSync.sSleepAtMs;
    if(el>=0L&&el<1500L)p.setResult(Boolean.FALSE);
   }
  });

  // 1.5 MIUI Greezer anti-freeze (only while K50Alive is the active wallpaper)
  hookAll(cl,"com.miui.server.greeze.AurogonImmobulusMode","isWallPaperApp",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast())return;
    if(p.args!=null&&p.args.length>=1&&StateSync.PKG_SELF.equals(p.args[0]))p.setResult(Boolean.TRUE);
   }
  });
  hookAll(cl,"com.miui.server.greeze.AurogonImmobulusMode","freezeActionForImmobulus",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<1||p.args[0]==null)return;
    Object pkg=getField(p.args[0],"mPackageName");
    if(StateSync.PKG_SELF.equals(pkg))p.setResult(Boolean.FALSE);
   }
  });
  hookAll(cl,"com.miui.server.greeze.GreezeManagerService","freezeAction",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<2)return;
    int selfUid=StateSync.selfUid(null);
    int uid=p.args[0] instanceof Integer?(Integer)p.args[0]:-1;
    int pid=p.args[1] instanceof Integer?(Integer)p.args[1]:-1;
    if((selfUid>0&&uid==selfUid)||StateSync.isSelfPid(pid))p.setResult(Boolean.FALSE);
   }
  });
  hookAll(cl,"com.miui.server.greeze.GreezeManagerService","freezeProcess",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<1||p.args[0]==null)return;
    Object pname=getField(p.args[0],"processName");
    if(pname instanceof String&&((String)pname).startsWith(StateSync.PKG_SELF)){p.setResult(Boolean.FALSE);return;}
    Object uidObj=getField(p.args[0],"uid");
    int selfUid=StateSync.selfUid(null);
    if(selfUid>0&&uidObj instanceof Integer&&((Integer)uidObj)==selfUid)p.setResult(Boolean.FALSE);
   }
  });
  hookAll(cl,"com.miui.server.greeze.FreezeUtils","freezePid",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<1)return;
    int pid=p.args[0] instanceof Integer?(Integer)p.args[0]:-1;
    if(StateSync.isSelfPid(pid))p.setResult(Boolean.FALSE);
   }
  });
  hookAll(cl,"com.miui.server.greeze.FreezeUtils","writeNode",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<2)return;
    int val=p.args[1] instanceof Integer?(Integer)p.args[1]:0;
    if(val!=1)return;
    String path=String.valueOf(p.args[0]);
    int selfUid=StateSync.selfUid(null);
    if(selfUid>0&&path.contains("uid_"+selfUid))p.setResult(Boolean.TRUE);
   }
  });

  // 1.6 Suppress MiuiKeyguardPictorialWallpaper directly at WM WallpaperWindowToken layer (Fail-Open)
  XC_MethodHook hidePictorialToken=new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<1||!Boolean.TRUE.equals(p.args[0]))return;
    if(isPictorialToken(p.thisObject))p.args[0]=Boolean.FALSE;
   }
  };
  hookAll(cl,"com.android.server.wm.WallpaperWindowToken","setVisibility",hidePictorialToken);
  hookAll(cl,"com.android.server.wm.WallpaperWindowToken","updateWallpaperWindows",hidePictorialToken);
  hookAll(cl,"com.android.server.wm.WallpaperWindowToken","setVisible",hidePictorialToken);

  hookAll(cl,"com.android.server.wallpaper.WallpaperManagerServiceImpl","isSuperWallpaper",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(p.args!=null&&p.args.length>=1&&StateSync.PKG_SELF.equals(p.args[0]))p.setResult(Boolean.TRUE);
   }
  });
  android.util.Log.i(TAG,"loaded v3.2 SYS");
 }

 private static boolean isPictorialToken(Object token){
  try{
   Object list=getField(token,"mChildren");
   if(list instanceof List){
    List<?> kids=(List<?>)list;
    for(int i=0;i<kids.size();i++){
     Object child=kids.get(i);
     if(child!=null&&String.valueOf(child).contains("MiuiKeyguardPictorialWallpaper"))return true;
    }
   }
  }catch(Throwable ignored){}
  return false;
 }

 // ───────────────────────── 2. com.miui.aod ─────────────────────────
 private static void installAod(ClassLoader cl){
  // 2.1 Super-wallpaper transparent pass-through
  hookAll(cl,"com.miui.aod.DozeHost","isWallpaperSupportsAmbientMode",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast())p.setResult(Boolean.TRUE);
   }
  });
  hookAll(cl,"com.miui.aod.DozeHost","updateWallpaperSupportsAmbientModeState",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast()){
     setField(p.thisObject,"mWallpaperSupportsAmbientMode",Boolean.TRUE);
    }
   }
  });
  hookAll(cl,"com.miui.aod.Utils","isUsingSuperWallpaperStyle",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast())p.setResult(Boolean.TRUE);
   }
  });
  hookAll(cl,"com.miui.aod.DozeHost","disableShowWallpaper",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast())p.setResult(null);
   }
  });
  hookAll(cl,"com.miui.aod.DozeHost","setWallpaperAsTarget",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast()&&p.args!=null&&p.args.length>=1&&p.args[0] instanceof Boolean){
     p.args[0]=Boolean.TRUE;
    }
   }
  });
  XC_MethodHook bgHook=new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    Object bgObj=getField(p.thisObject,"mBlackBg");
    if(bgObj instanceof View){
     View bg=(View)bgObj;
     if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast()){
      if(!sSavedAlpha.containsKey(bg))sSavedAlpha.put(bg,bg.getAlpha());
      sAodBlackBg=new WeakReference<>(bg);
      bg.setAlpha(0f);
     }else{
      Float orig=sSavedAlpha.remove(bg);
      if(orig!=null)bg.setAlpha(orig);
     }
    }
   }
  };
  hookAll(cl,"com.miui.aod.DozeHost","prepareAodViewAndShow",bgHook);
  hookAll(cl,"com.miui.aod.DozeHost","setAodWindow",bgHook);

  // 2.2 Block black mask animation & reversibly hide native AOD clock/bg
  hookAll(cl,"com.miui.aod.AODView","startMaskAnimation",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast())p.setResult(null);
   }
  });
  XC_MethodHook aodViewHook=new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    if(!(p.thisObject instanceof View))return;
    View root=(View)p.thisObject;
    StateSync.setContext(root.getContext());
    sAodRoot=new WeakReference<>(root);
    root.post(()->syncAodViews(root));
   }
  };
  hookAll(cl,"com.miui.aod.AODView","onAttachedToWindow",aodViewHook);
  hookAll(cl,"com.miui.aod.AODView","handleUpdateView",aodViewHook);
  hookAll(cl,"com.miui.aod.AODView","updateClockType",aodViewHook);
  android.util.Log.i(TAG,"loaded v3 AOD");
 }

 private static void saveAndHideAlpha(View v){
  if(v==null)return;
  if(!sSavedAlpha.containsKey(v))sSavedAlpha.put(v,v.getAlpha());
  v.setAlpha(0f);
 }

 private static void restoreAlpha(View v){
  if(v==null)return;
  Float orig=sSavedAlpha.remove(v);
  if(orig!=null)v.setAlpha(orig);
 }

 private static void enforceKgClock(View kc,boolean owned){
  if(kc==null)return;
  if(owned){
   saveAndHideAlpha(kc);
   if(kc.getVisibility()!=View.INVISIBLE)kc.setVisibility(View.INVISIBLE);
  }else{
   restoreAlpha(kc);
   if(kc.getVisibility()==View.INVISIBLE)kc.setVisibility(View.VISIBLE);
  }
 }

 private static void syncAodViews(View root){
  if(root==null)return;
  boolean owned=StateSync.isOwnedFast(root.getContext())&&StateSync.isAodEnabledFast();
  try{
   Object ctl=getField(root,"mAodStyleController");
   Object cont=ctl!=null?getField(ctl,"mAodContainerView"):null;
   View clockV=(cont!=null&&getField(cont,"mClockContent") instanceof View)?(View)getField(cont,"mClockContent"):null;
   View maskV=getField(root,"mMaskForSuperWallpaper") instanceof View?(View)getField(root,"mMaskForSuperWallpaper"):null;

   if(owned){
    if(clockV!=null&&clockV!=root){sAodClock=new WeakReference<>(clockV);saveAndHideAlpha(clockV);}
    if(maskV!=null&&maskV!=root){sAodMask=new WeakReference<>(maskV);saveAndHideAlpha(maskV);}
    // Clear any opaque backgrounds along AODView -> root chain (keep notification icons intact).
    View cur=root;
    int depth=0;
    while(cur!=null&&depth<8){
     Drawable bg=cur.getBackground();
     if(bg!=null){
      if(!sSavedBg.containsKey(cur))sSavedBg.put(cur,bg);
      cur.setBackground(null);
     }
     ViewParent vp=cur.getParent();
     cur=(vp instanceof View)?(View)vp:null;
     depth++;
    }
   }else{
    restoreAlpha(clockV);
    restoreAlpha(sAodClock.get());sAodClock.clear();
    restoreAlpha(maskV);
    restoreAlpha(sAodMask.get());sAodMask.clear();
    restoreAlpha(sAodBlackBg.get());sAodBlackBg.clear();
    for(Map.Entry<View,Drawable> e:new ArrayList<>(sSavedBg.entrySet())){
     View v=e.getKey();
     if(v!=null&&e.getValue()!=null)v.setBackground(e.getValue());
    }
    sSavedBg.clear();
   }
  }catch(Throwable t){logErr(t);}
 }

 private static void hideMiuiPictorialIfOwned(String stateTag){
  Object client=sMiuiWpClient.get();
  if(client==null||!StateSync.isOwnedFast())return;
  if(stateTag!=null&&stateTag.equals(sLastHidePictorialState))return;
  sLastHidePictorialState=stateTag==null?"":stateTag;
  try{
   Method m=client.getClass().getDeclaredMethod("hideKeyguardWallpaper",boolean.class);
   m.setAccessible(true);
   m.invoke(client,Boolean.FALSE);
  }catch(Throwable ignored){
   try{
    Method m=client.getClass().getDeclaredMethod("hideKeyguardWallpaper");
    m.setAccessible(true);
    m.invoke(client);
   }catch(Throwable ignored2){}
  }
 }

 // ───────────────────────── 3. com.android.systemui ─────────────────────────
 private static void installSystemUi(ClassLoader cl){
  // 3.0 Suppress opaque MiuiKeyguardPictorialWallpaper overlay while K50Alive owns wallpaper (Fail-Open)
  XC_MethodHook wpClientHideBool=new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    sMiuiWpClient=new WeakReference<>(p.thisObject);
    if(StateSync.isOwnedFast()&&p.args!=null&&p.args.length>=1&&p.args[0] instanceof Boolean){
     p.args[0]=Boolean.FALSE;
    }
   }
  };
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiWallpaperClient","updateKeyguardWallpaperState",wpClientHideBool);
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiWallpaperClient","onKeyguardShowingChanged",wpClientHideBool);
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiWallpaperClient","showWallpaperScreenOnAnim",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    sMiuiWpClient=new WeakReference<>(p.thisObject);
    if(StateSync.isOwnedFast())p.setResult(null);
   }
  });
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiWallpaperClient","showWallpaperUnlockAnim",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    sMiuiWpClient=new WeakReference<>(p.thisObject);
    if(StateSync.isOwnedFast())p.setResult(null);
   }
  });
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiWallpaperClient","bindService",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    sMiuiWpClient=new WeakReference<>(p.thisObject);
    hideMiuiPictorialIfOwned("bind");
   }
  });
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiKeyguardWallPaperManager","isSuperWallpaper",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast())p.setResult(Boolean.TRUE);
   }
  });
  hookAll(cl,"com.android.keyguard.wallpaper.MiuiKeyguardWallPaperManager","isWallpaperShouldBlur",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&!sKgBouncer)p.setResult(Boolean.FALSE);
   }
  });

  // 3.1 ScrimController: transparent scrims on AOD / PULSING / KEYGUARD + state broadcast
  XC_MethodHook scrimAlphaGuard=new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||sKgBouncer)return;
    String st=sLastScrimState;
    if(!"AOD".equals(st)&&!"PULSING".equals(st)&&!"KEYGUARD".equals(st))return;
    if(p.args==null||p.args.length<2||!(p.args[1] instanceof Float))return;
    Object v=p.args[0];
    Object sb=getField(p.thisObject,"mScrimBehind");
    Object sf=getField(p.thisObject,"mScrimInFront");
    if(v!=null&&(v==sb||v==sf))p.args[1]=0f;
   }
  };
  hookAll(cl,"com.android.systemui.statusbar.phone.ScrimController","setScrimAlpha",scrimAlphaGuard);
  hookAll(cl,"com.android.systemui.statusbar.phone.ScrimController","updateScrim",scrimAlphaGuard);

  hookAll(cl,"com.android.systemui.statusbar.phone.ScrimController","updateScrims",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    Object self=p.thisObject;
    View sb=getField(self,"mScrimBehind") instanceof View?(View)getField(self,"mScrimBehind"):null;
    View sf=getField(self,"mScrimInFront") instanceof View?(View)getField(self,"mScrimInFront"):null;
    Context ctx=sb!=null?sb.getContext():StateSync.systemContext();
    boolean owned=StateSync.isOwnedFast(ctx);
    if(!owned){
     enforceKgClock(sKgClock.get(),false);
     if(sb!=null&&sb.getAlpha()==0f)sb.setAlpha(1f);
     if(sf!=null&&sf.getAlpha()==0f)sf.setAlpha(1f);
     sLastScrimState="";
     sLastHidePictorialState="";
     return;
    }
    enforceKgClock(sKgClock.get(),true);
    try{
     setField(self,"mWallpaperSupportsAmbientMode",Boolean.TRUE);
    }catch(Throwable ignored){}
    Object stObj=getField(self,"mState");
    String st=stObj!=null?String.valueOf(stObj):"";
    // Keep scrims transparent in AOD, PULSING, and KEYGUARD so there is zero dark snap on wake.
    if(("AOD".equals(st)||"PULSING".equals(st)||"KEYGUARD".equals(st))&&!sKgBouncer){
     setField(self,"mBehindAlpha",0f);
     setField(self,"mInFrontAlpha",0f);
     if(sb!=null)sb.setAlpha(0f);
     if(sf!=null)sf.setAlpha(0f);
    }else if(!"BOUNCER".equals(st)&&!"BOUNCER_SCRIMMED".equals(st)){
     if(sb!=null&&sb.getAlpha()==0f)sb.setAlpha(1f);
     if(sf!=null&&sf.getAlpha()==0f)sf.setAlpha(1f);
    }
    if(!st.equals(sLastScrimState)){
     sLastScrimState=st;
     if("AOD".equals(st)||"PULSING".equals(st)){
      hideMiuiPictorialIfOwned(st);
      StateSync.sendCmd(ctx,Motion.AOD,true,"scrim_aod",1);
     }else if("BOUNCER".equals(st)||"BOUNCER_SCRIMMED".equals(st)){
      StateSync.sendCmd(ctx,Motion.LOCK,true,"scrim_bouncer",0);
     }else if("KEYGUARD".equals(st)){
      hideMiuiPictorialIfOwned(st);
      StateSync.sendCmd(ctx,Motion.LOCK,true,"scrim_keyguard",(sKgOccluded||sKgBouncer)?0:1);
     }else if("UNLOCKED".equals(st)){
      StateSync.sendCmd(ctx,Motion.HOME,true,"scrim_unlocked",0);
     }
    }
   }
  });

  // 3.1b Dual-redundant WakefulnessLifecycle sleep/wake signals
  hookAll(cl,"com.android.systemui.keyguard.WakefulnessLifecycle","dispatchStartedGoingToSleep",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()&&StateSync.isAodEnabledFast()){
     hideMiuiPictorialIfOwned("ui_sleep");
     StateSync.sendCmd(StateSync.systemContext(),Motion.AOD,true,"ui_sleep",1);
    }
   }
  });
  hookAll(cl,"com.android.systemui.keyguard.WakefulnessLifecycle","dispatchStartedWakingUp",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(StateSync.isOwnedFast()){
     enforceKgClock(sKgClock.get(),true);
     hideMiuiPictorialIfOwned("ui_wake");
     StateSync.sendCmd(StateSync.systemContext(),Motion.LOCK,true,"ui_wake",1);
    }
   }
  });

  // 3.2 DozeServiceHost: keep setDozeAfterScreenOff(false) on MIUI 14
  hookAll(cl,"com.android.systemui.statusbar.phone.DozeServiceHost","updateDozeAfterScreenOff",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||!StateSync.isAodEnabledFast())return;
    Object pm=getField(p.thisObject,"mPowerManager");
    if(pm==null)return;
    try{
     Method m=pm.getClass().getMethod("setDozeAfterScreenOff",boolean.class);
     m.invoke(pm,Boolean.FALSE);
    }catch(Throwable ignored){}
   }
  });

  // 3.3 BiometricUnlockController: read-only observer for direct AOD -> Home unlock
  hookAll(cl,"com.android.systemui.statusbar.phone.BiometricUnlockController","startWakeAndUnlock",new XC_MethodHook(){
   protected void beforeHookedMethod(MethodHookParam p){
    if(!StateSync.isOwnedFast()||p.args==null||p.args.length<1||!(p.args[0] instanceof Integer))return;
    int mode=(Integer)p.args[0];
    if(mode==1||mode==2||mode==6||mode==7){
     StateSync.sendCmd(StateSync.systemContext(),Motion.HOME,true,"biometric_unlock",0);
    }
   }
  });

  // 3.4 KeyguardStateControllerImpl: bouncer / occluded clock visibility sync (read-only)
  Class<?> kg=findClass("com.android.systemui.statusbar.policy.KeyguardStateControllerImpl",cl);
  if(kg!=null){
   for(Method m:kg.getDeclaredMethods()){
    String mn=m.getName();
    if("notifyBouncerShowing".equals(mn)&&m.getParameterTypes().length==1){
     XposedBridge.hookMethod(m,new XC_MethodHook(){
      protected void beforeHookedMethod(MethodHookParam p){
       boolean showing=Boolean.TRUE.equals(p.args[0]);
       sKgBouncer=showing;
       if(StateSync.isOwnedFast())StateSync.sendCmd(StateSync.systemContext(),-1,true,"bouncer",showing?0:1);
      }
     });
    }else if("notifyKeyguardGoingAway".equals(mn)&&m.getParameterTypes().length==1){
     XposedBridge.hookMethod(m,new XC_MethodHook(){
      protected void beforeHookedMethod(MethodHookParam p){
       if(Boolean.TRUE.equals(p.args[0])&&StateSync.isOwnedFast()){
        StateSync.sendCmd(StateSync.systemContext(),Motion.HOME,true,"going_away",0);
       }
      }
     });
    }else if("notifyKeyguardState".equals(mn)&&m.getParameterTypes().length==2){
     XposedBridge.hookMethod(m,new XC_MethodHook(){
      protected void beforeHookedMethod(MethodHookParam p){
       boolean occ=Boolean.TRUE.equals(p.args[1]);
       sKgOccluded=occ;
       if(StateSync.isOwnedFast())StateSync.sendCmd(StateSync.systemContext(),-1,true,"kg_occ",occ?0:1);
      }
     });
    }
   }
  }

  // 3.5 Option A unified clock: reversibly hide native KeyguardClockContainer while owned
  XC_MethodHook kgClockHook=new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){
    if(!(p.thisObject instanceof View))return;
    View kc=(View)p.thisObject;
    sKgClock=new WeakReference<>(kc);
    enforceKgClock(kc,StateSync.isOwnedFast(kc.getContext()));
   }
  };
  hookAll(cl,"com.android.keyguard.clock.KeyguardClockContainer","onAttachedToWindow",kgClockHook);
  hookAll(cl,"com.android.keyguard.clock.KeyguardClockContainer","updateKeyguardClock",kgClockHook);
  hookAll(cl,"com.android.keyguard.clock.KeyguardClockContainer","updateClockView",kgClockHook);
  hookAll(cl,"com.android.keyguard.clock.KeyguardClockContainer","animateDoze",kgClockHook);

  // 3.6 Read-only FOD observer (never modifies unlock)
  hookAll(cl,"com.android.keyguard.fod.MiuiGxzwIconView","setGxzwIconOpaque",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){sFodVisible=true;}
  });
  hookAll(cl,"com.android.keyguard.fod.MiuiGxzwIconView","setGxzwIconTransparent",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){sFodVisible=false;}
  });
  hookAll(cl,"com.android.keyguard.fod.MiuiGxzwIconView","dismissGxzwIconView",new XC_MethodHook(){
   protected void afterHookedMethod(MethodHookParam p){sFodVisible=false;}
  });
  android.util.Log.i(TAG,"loaded v3.2 UI");
 }
}
