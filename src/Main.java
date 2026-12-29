package dev.ricodek.k50alive;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;

public class Main extends Activity {
 Orb orb; LinearLayout panel; FrameLayout root; Bitmap source; TextView title;
 float zoom=1,cx=.5f,cy=.5f; boolean module; SharedPreferences prefs;
 static final String ID="dev.ricodek.k50alive";
 static final String WP_CLS="dev.ricodek.k50alive.QihangWallpaperService";
 static final String ACTION_RELOAD="dev.ricodek.k50alive.RELOAD";
 static final android.net.Uri URI=android.net.Uri.parse("content://"+ID+".config/current");
 int seq;

 int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}

 Context storeCtx(){
  if(!module)return this;
  try{
   Context de=createDeviceProtectedStorageContext();
   return de!=null?de:this;
  }catch(Throwable ignored){return this;}
 }

 boolean isUnifiedActive(){
  if(!module)return false;
  try{
   WallpaperManager wm=WallpaperManager.getInstance(this);
   WallpaperInfo info=wm.getWallpaperInfo();
   int lockId=-1;
   try{lockId=wm.getWallpaperId(WallpaperManager.FLAG_LOCK);}catch(Throwable ignored){}
   return info!=null&&ID.equals(info.getPackageName())&&lockId<0;
  }catch(Throwable ignored){return false;}
 }

 void updateTitle(){
  if(title==null)return;
  if(module){
   boolean active=isUnifiedActive();
   title.setText("启航  /  3.3 一体化("+(active?"已激活":"未设为壁纸")+")  ·  轻触显隐 · 长按收放");
  }else{
   title.setText("启航  /  3.3 原版曲线预览  ·  轻触显隐 · 长按收放");
  }
 }

 public void onCreate(Bundle state){
  super.onCreate(state);
  module=getPackageName().equals(ID);
  prefs=storeCtx().getSharedPreferences("local",0);
  WindowManager.LayoutParams lp=getWindow().getAttributes();
  lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
  getWindow().setAttributes(lp);
  root=new FrameLayout(this);setContentView(root);
  root.setKeepScreenOn(true);root.postDelayed(()->root.setKeepScreenOn(false),180000);
  root.post(()->{
   WindowInsetsController ctl=root.getWindowInsetsController();
   if(ctl==null)return;
   getWindow().setDecorFitsSystemWindows(false);
   ctl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
   ctl.hide(WindowInsets.Type.systemBars());
  });
  source=BitmapFactory.decodeFile(new File(storeCtx().getFilesDir(),"draft.png").getPath());
  if(source==null)source=BitmapFactory.decodeFile(new File(getFilesDir(),"draft.png").getPath());
  if(source==null)source=Orb.demo();
  orb=new Orb(this,source);
  orb.position=prefs.getFloat("y",prefs.getFloat("position",.335f));
  orb.speed=prefs.getFloat("s",prefs.getFloat("speed",1f));
  root.addView(orb);
  orb.setOnLongClickListener(v->{++seq;orb.go(orb.mode==0?1:0,true);return true;});
  orb.setOnClickListener(v->{seq++;panel.setVisibility(panel.isShown()?View.GONE:View.VISIBLE);});
  panel=new LinearLayout(this);panel.setOrientation(1);panel.setPadding(dp(14),dp(14),dp(14),dp(24));
  panel.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xc4101426,0xff0d1021}));
  root.addView(panel,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
  title=new TextView(this);title.setTextColor(0xffccd8ff);title.setTextSize(14);updateTitle();panel.addView(title);
  LinearLayout row=row();
  button(row,"息屏",v->{seq++;orb.go(0,true);});
  button(row,"锁屏",v->{seq++;orb.go(1,true);});
  button(row,"桌面",v->{seq++;orb.go(2,true);});
  row=row();
  button(row,"选择图片",v->{seq++;startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),1);});
  button(row,"调整构图",v->edit());
  button(row,"全屏演示",v->play());
  button(row,"示例",v->{++seq;source=Orb.demo();zoom=1;cx=cy=.5f;orb.setImage(source);orb.go(1,false);saveDraft();});
  if(module){
   row=row();
   button(row,"设为一体化壁纸",v->applyUnified());
   button(row,"恢复原生壁纸",v->restoreNative());
  }
  root.postDelayed(()->{if(seq==0)orb.go(1,true);},1850);
 }

 @Override protected void onResume(){
  super.onResume();
  updateTitle();
 }

 LinearLayout row(){LinearLayout l=new LinearLayout(this);panel.addView(l);return l;}
 void button(LinearLayout l,String label,View.OnClickListener cb){
  Button b=new Button(this);b.setPadding(0,0,0,0);b.setText(label);b.setTextSize(14);b.setTextColor(0xffe4eaff);
  b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff343e69));b.setOnClickListener(cb);
  l.addView(b,new LinearLayout.LayoutParams(0,dp(52),1));
 }

 void play(){
  int n=++seq;panel.setVisibility(View.GONE);orb.go(0,false);
  int[] times={1900,3700,6700,8400,9800,13500};int[] modes={1,0,1,2,0,0};
  for(int i=0;i<times.length;i++){
   int j=i;
   root.postDelayed(()->{
    if(seq==n){orb.go(modes[j],true);if(j==times.length-1)panel.setVisibility(View.VISIBLE);}
   },times[i]);
  }
 }

 void message(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}

 protected void onActivityResult(int a,int r,Intent data){
  super.onActivityResult(a,r,data);if(r!=RESULT_OK||data==null)return;
  try{
   source=ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(),data.getData()),(d,info,s)->{
    d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
    android.util.Size z=info.getSize();int max=Math.max(z.getWidth(),z.getHeight());
    if(max>4800)d.setTargetSize(Math.max(1,z.getWidth()*4800/max),Math.max(1,z.getHeight()*4800/max));
   });
   zoom=1;cx=cy=.5f;crop();orb.go(1,false);saveDraft();
  }catch(Exception e){message("无法读取图片 "+e.getMessage());}
 }

 void crop(){
  float scale=Math.max(1220f/source.getWidth(),2712f/source.getHeight())*zoom;
  Bitmap out=Bitmap.createBitmap(1220,2712,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(out);
  c.drawColor(Color.BLACK);c.translate((1220-source.getWidth()*scale)*cx,(2712-source.getHeight()*scale)*cy);
  c.scale(scale,scale);c.drawBitmap(source,0,0,new Paint(3));orb.setImage(out);
 }

 void saveDraft(){
  Bitmap b=orb.image;
  float y=orb.position,s=orb.speed;
  boolean syncNow=module&&isUnifiedActive();
  prefs.edit().putFloat("position",y).putFloat("speed",s)
    .putFloat("y",y).putFloat("s",s).apply();
  new Thread(()->{
   try{
    write(b,"draft.png");
    if(syncNow){
     write(b,"current.png");
     prefs.edit().putFloat("y",y).putFloat("s",s)
       .putFloat("position",y).putFloat("speed",s)
       .putBoolean("active",true).commit();
     getContentResolver().notifyChange(URI,null);
     sendBroadcast(new Intent(ACTION_RELOAD).setPackage(ID));
     runOnUiThread(()->message("已同步更新息屏、锁屏与桌面壁纸"));
    }
   }catch(Exception e){runOnUiThread(()->message("保存失败"));}
  }).start();
 }

 synchronized void write(Bitmap b,String name)throws IOException{
  File dir=storeCtx().getFilesDir();
  if(!dir.exists())dir.mkdirs();
  File f=new File(dir,name);File tmp=new File(dir,name+".tmp");
  try(FileOutputStream out=new FileOutputStream(tmp)){if(!b.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException();}
  if(!tmp.renameTo(f))throw new IOException();
 }

 void edit(){
  ++seq;orb.go(1,false);LinearLayout box=new LinearLayout(this);box.setOrientation(1);
  String[] labels={"缩放","横向构图","纵向构图","球体高度","动画速度"};
  float[] initial={(zoom-1)/2,cx,cy,(orb.position-.22f)/.26f,(orb.speed-.5f)/1.5f};
  for(int i=0;i<5;i++){
   int j=i;TextView label=new TextView(this);label.setText("     "+labels[i]);box.addView(label);
   SeekBar bar=new SeekBar(this);bar.setProgress(Math.round(initial[i]*100));box.addView(bar);
   bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
    public void onStartTrackingTouch(SeekBar b){}
    public void onProgressChanged(SeekBar b,int n,boolean user){
     float t=n/100f;
     if(j==0)zoom=1+2*t;if(j==1)cx=t;if(j==2)cy=t;
     if(j==3){orb.position=.22f+.26f*t;orb.go(0,false);}
     if(j==4)orb.speed=.5f+1.5f*t;
    }
    public void onStopTrackingTouch(SeekBar b){
     if(j<3){orb.go(1,false);crop();}
     if(j==4)orb.go(orb.mode==0?1:0,true);
    }
   });
  }
  AlertDialog d=new AlertDialog.Builder(this).setView(box).setPositiveButton("完成",null).create();
  d.setOnDismissListener(v->saveDraft());d.show();d.getWindow().setGravity(Gravity.BOTTOM);d.getWindow().setDimAmount(0);
 }

 void applyUnified(){
  Bitmap b=orb.image;float y=orb.position,s=orb.speed;
  new Thread(()->{
   try{
    write(b,"current.png");
    write(b,"draft.png");
    prefs.edit().putFloat("y",y).putFloat("s",s)
      .putFloat("position",y).putFloat("speed",s)
      .putBoolean("active",true).commit();
    getContentResolver().notifyChange(URI,null);
    sendBroadcast(new Intent(ACTION_RELOAD).setPackage(ID));
    boolean alreadyUnified=isUnifiedActive();
    if(alreadyUnified){
     runOnUiThread(()->{updateTitle();message("息屏、锁屏与桌面已同步为同一张壁纸");});
     return;
    }
    try{WallpaperManager.getInstance(this).clear(WallpaperManager.FLAG_LOCK);}catch(Throwable ignored){}
    runOnUiThread(()->{
     updateTitle();
     try{
      Intent i=new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
      i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,new ComponentName(ID,WP_CLS));
      startActivity(i);
      message("请选择应用到「主屏幕和锁屏」");
     }catch(Throwable e){
      try{
       startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
       message("请选择「启航 · 一体化动态壁纸」并应用到双屏");
      }catch(Throwable e2){message("未找到动态壁纸选择器 "+e2.getMessage());}
     }
    });
   }catch(Exception e){
    runOnUiThread(()->message("保存失败 "+e.getMessage()));
   }
  }).start();
 }

 void restoreNative(){
  prefs.edit().putBoolean("active",false).commit();
  getContentResolver().notifyChange(URI,null);
  updateTitle();
  try{
   startActivity(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER),"选择原生壁纸（切换后模块自动零介入）"));
  }catch(Throwable e){
   message("请在系统设置中切换任意壁纸即可自动回退");
  }
 }
}
