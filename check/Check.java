package dev.ricodek.k50alive;
import android.app.*;
import android.os.*;
import android.graphics.*;
import android.hardware.*;
import android.media.*;
import java.io.*;
public class Check extends Instrumentation {
 public void onCreate(Bundle args){super.onCreate(args);start();}
 Orb orb; Bitmap demo;
 public void onStart(){
  Bundle result=new Bundle();
  try{
   runOnMainSync(()->{
    demo=Orb.demo();orb=new Orb(getTargetContext(),demo);orb.layout(0,0,1220,2712);
   });
   File dir=new File(getTargetContext().getExternalFilesDir(null),"qa20");dir.mkdirs();
   ImageReader reader=ImageReader.newInstance(1220,2712,PixelFormat.RGBA_8888,3,HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE|HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
   RenderNode root=new RenderNode("OrbCheck2");root.setPosition(0,0,1220,2712);
   HardwareRenderer renderer=new HardwareRenderer();renderer.setSurface(reader.getSurface());renderer.setContentRoot(root);
   long start=10000;
   int count=0;
   Motion m=orb.motion;
   for(int action:new int[]{0,1,0,2}){
    m.go(action,count!=0,start,1f);
    int[] times=action==0
      ?new int[]{0,80,160,260,400,520,650,1550,3200}
      :new int[]{0,67,133,200,300,450,650,800,action==2?1000:950};
    for(int ms:times){
     m.tick(start+ms);
     RecordingCanvas canvas=root.beginRecording();orb.render(canvas);root.endRecording();
     int code=renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
     try(Image image=reader.acquireLatestImage()){
      if(image==null)throw new IOException("no frame "+code);
      try(HardwareBuffer buf=image.getHardwareBuffer()){
       Bitmap gpu=Bitmap.wrapHardwareBuffer(buf,ColorSpace.get(ColorSpace.Named.SRGB));
       Bitmap cpu=gpu.copy(Bitmap.Config.ARGB_8888,false);gpu.recycle();
       if(action==2&&ms==1000){
        int max=0;
        for(int y=0;y<2712;y+=4)for(int x=0;x<1220;x+=4){
         int a=cpu.getPixel(x,y),b=demo.getPixel(x,y);
         for(int shift=0;shift<=16;shift+=8)max=Math.max(max,Math.abs(((a>>shift)&255)-((b>>shift)&255)));
        }result.putInt("maxRGB",max);
       }
       try(OutputStream out=new FileOutputStream(new File(dir,"frame"+count+".png"))){
        Bitmap small=Bitmap.createScaledBitmap(cpu,305,678,true);small.compress(Bitmap.CompressFormat.PNG,100,out);small.recycle();
       }
       cpu.recycle();
      }
     }
     count++;
    }
    start+=times[times.length-1];
   }
   renderer.destroy();reader.close();
   result.putInt("frames",count);
   for(int i=0;i<60;i++){
    start+=17+((i*73)%345);m.tick(start);
    float sc=m.v[Motion.SCALE],bl=m.v[Motion.BLUR],ds=m.v[Motion.DISTORTION],cl=m.clockT;
    float expectedCl=Motion.sat((Motion.EXPANDED_SCALE-sc)/(Motion.EXPANDED_SCALE-Motion.AOD_SCALE));
    if(Math.abs(cl-expectedCl)>.0001f)throw new AssertionError("clockSync "+i);
    m.go(i%2,true,start,1f);m.tick(start);
    float diff=Math.abs(sc-m.v[Motion.SCALE])+Math.abs(bl-m.v[Motion.BLUR])+Math.abs(ds-m.v[Motion.DISTORTION])+Math.abs(cl-m.clockT);
    if(diff>.0001f)throw new AssertionError("jump "+i+" diff="+diff);
   }
   result.putString("reversals","60 OK");
   result.putString("clockSync","1:1 OK");
   // Verify real-mode AOD damping stops cleanly at 3.6s.
   m.real=true;m.go(Motion.AOD,false,start,1f);
   long cur=start;
   while(cur<start+3700){cur=Math.min(start+3700,cur+16);m.tick(cur);}
   float a1=m.v[Motion.PHOTO_ANGLE];
   while(cur<start+60000){cur=Math.min(start+60000,cur+16);m.tick(cur);}
   if(Math.abs(a1-m.v[Motion.PHOTO_ANGLE])>.00001f)throw new AssertionError("real mode did not stop");
   result.putString("realSettle","OK");
   finish(Activity.RESULT_OK,result);
  }catch(Throwable t){result.putString("failed",android.util.Log.getStackTraceString(t));finish(Activity.RESULT_CANCELED,result);}
 }
}
