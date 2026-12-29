package dev.ricodek.k50alive;
import android.content.*;
import android.database.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import java.io.*;

/**
 * DirectBoot-safe configuration & wallpaper image storage.
 * Uses device-protected storage so QihangWallpaperService renders immediately
 * after reboot even before first user unlock.
 */
public class Config extends ContentProvider {
 static final Uri URI=Uri.parse("content://dev.ricodek.k50alive.config/current");

 static Context storeContext(Context ctx){
  if(ctx==null)return null;
  try{
   Context de=ctx.createDeviceProtectedStorageContext();
   return de!=null?de:ctx;
  }catch(Throwable ignored){return ctx;}
 }

 static SharedPreferences prefs(Context ctx){
  return storeContext(ctx).getSharedPreferences("local",0);
 }

 static File currentFile(Context ctx){
  return new File(storeContext(ctx).getFilesDir(),"current.png");
 }

 static File draftFile(Context ctx){
  return new File(storeContext(ctx).getFilesDir(),"draft.png");
 }

 static Bitmap loadBitmap(Context ctx){
  if(ctx==null)return OrbRenderer.demo();
  File[] candidates=new File[]{
   currentFile(ctx),
   new File(ctx.getFilesDir(),"current.png"),
   draftFile(ctx),
   new File(ctx.getFilesDir(),"draft.png")
  };
  for(File f:candidates){
   try{
    if(f!=null&&f.exists()&&f.length()>0){
     Bitmap b=BitmapFactory.decodeFile(f.getPath());
     if(b!=null)return b;
    }
   }catch(Throwable ignored){}
  }
  return OrbRenderer.demo();
 }

 public boolean onCreate(){return true;}

 private SharedPreferences checked(Uri uri){
  int uid=Binder.getCallingUid();
  if(!URI.equals(uri)||(uid!=1000&&uid!=android.os.Process.myUid()&&
    !("com.android.systemui".equals(getCallingPackage())||"com.miui.aod".equals(getCallingPackage()))))throw new SecurityException();
  return prefs(getContext());
 }

 public Cursor query(Uri u,String[] p,String s,String[] a,String order){
  SharedPreferences pref=checked(u);
  MatrixCursor c=new MatrixCursor(new String[]{"enabled","y","speed"});
  c.addRow(new Object[]{pref.getBoolean("active",false)?1:0,pref.getFloat("y",.335f),pref.getFloat("s",1)});
  return c;
 }

 public ParcelFileDescriptor openFile(Uri u,String m)throws FileNotFoundException{
  if(!"r".equals(m)||!checked(u).getBoolean("active",false))throw new FileNotFoundException();
  File f=currentFile(getContext());
  if(!f.exists())f=new File(getContext().getFilesDir(),"current.png");
  return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
 }

 public String getType(Uri u){return "image/png";}
 public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
 public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
 public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
}
