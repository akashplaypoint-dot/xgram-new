package org.telegram.ui;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.XgramConfig;
import org.telegram.ui.Components.RLottieDrawable;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
/** Renders one Xgram animated emoji item.
 *  .webp/.gif -> ImageDecoder AnimatedImageDrawable (API 28+, static first
 *  frame below that). .tgs (gzipped Lottie) and Lottie .json -> Telegram's
 *  own RLottieDrawable. Files are cached in cacheDir/xgram_emoji.
 *  Until download/decode finishes (or if it fails) the unicode fallback
 *  shows, so a broken URL never leaves a blank hole. */
public class XgramAnimatedEmoji extends FrameLayout {
 private static final ConcurrentHashMap<String,File> CACHE=new ConcurrentHashMap<>();
 private final TextView fallbackView;
 private final ImageView imageView;
 private Drawable drawable;
 public XgramAnimatedEmoji(Context ctx,XgramConfig.EmojiItem item,int sizeDp){
  super(ctx);
  int size=AndroidUtilities.dp(sizeDp);
  fallbackView=new TextView(ctx);
  fallbackView.setText(item==null?"😀":item.fallback);
  fallbackView.setTextSize(sizeDp*0.72f);
  fallbackView.setGravity(android.view.Gravity.CENTER);
  addView(fallbackView,new LayoutParams(size,size));
  imageView=new ImageView(ctx);
  imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
  imageView.setVisibility(View.GONE);
  addView(imageView,new LayoutParams(size,size));
  if(item!=null&&item.animated())load(item,size);
 }
 private void load(XgramConfig.EmojiItem item,int size){
  new Thread(()->{
   try{
    File f=downloadFile(getContext(),item.url);
    Drawable d=decode(f,item.url,size);
    if(d==null)return;
    AndroidUtilities.runOnUIThread(()->{
     drawable=d; imageView.setImageDrawable(d);
     imageView.setVisibility(View.VISIBLE); fallbackView.setVisibility(View.GONE);
     if(d instanceof Animatable)((Animatable)d).start();
     if(d instanceof RLottieDrawable)((RLottieDrawable)d).start();
    });
   }catch(Exception e){FileLog.e(e);}
  }).start();
 }
 @Override protected void onDetachedFromWindow(){
  super.onDetachedFromWindow();
  try{
   if(drawable instanceof Animatable)((Animatable)drawable).stop();
   if(drawable instanceof RLottieDrawable)((RLottieDrawable)drawable).stop();
  }catch(Exception ignored){}
 }
 @Override protected void onAttachedToWindow(){
  super.onAttachedToWindow();
  try{
   if(drawable instanceof Animatable&&!((Animatable)drawable).isRunning())((Animatable)drawable).start();
   if(drawable instanceof RLottieDrawable&&!((RLottieDrawable)drawable).isRunning())((RLottieDrawable)drawable).start();
  }catch(Exception ignored){}
 }
 private static Drawable decode(File f,String url,int size)throws Exception{
  String u=url.toLowerCase();
  if(u.contains(".tgs")||u.contains(".json")){
   File json=f;
   if(u.contains(".tgs")){
    json=new File(f.getParentFile(),f.getName()+".json");
    if(!json.exists()||json.length()==0){
     try(GZIPInputStream gz=new GZIPInputStream(new FileInputStream(f));
         FileOutputStream out=new FileOutputStream(json)){
      byte[] buf=new byte[8192]; int n;
      while((n=gz.read(buf))>0)out.write(buf,0,n);
     }
    }
   }
   RLottieDrawable d=new RLottieDrawable(json,null,size,size,null,false,null,0,false);
   d.setAutoRepeat(1); d.setAutoRepeatCount(-1);
   return d;
  }
  if(Build.VERSION.SDK_INT>=28){
   ImageDecoder.Source src=ImageDecoder.createSource(f);
   return ImageDecoder.decodeDrawable(src,(decoder,info,source)->{
    decoder.setTargetSize(size,size);
   });
  }
  // API 23-27: no AnimatedImageDrawable; show first frame statically.
  android.graphics.Bitmap bmp=BitmapFactory.decodeFile(f.getAbsolutePath());
  return bmp==null?null:new android.graphics.drawable.BitmapDrawable(bmp);
 }
 public static File downloadFile(Context ctx,String url)throws Exception{
  File cached=CACHE.get(url);
  if(cached!=null&&cached.exists()&&cached.length()>0)return cached;
  File dir=new File(ctx.getCacheDir(),"xgram_emoji");
  if(!dir.exists())dir.mkdirs();
  String ext=".bin"; String u=url.toLowerCase();
  for(String e:new String[]{".webp",".gif",".tgs",".json",".png"})
   if(u.contains(e)){ext=e;break;}
  File f=new File(dir,sha1(url)+ext);
  if(!f.exists()||f.length()==0){
   HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
   c.setConnectTimeout(8000); c.setReadTimeout(15000);
   c.setRequestProperty("User-Agent","Xgram");
   File tmp=new File(dir,f.getName()+".tmp");
   try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
    byte[] buf=new byte[8192]; int n; long total=0;
    while((n=in.read(buf))>0){total+=n;
     if(total>5*1024*1024)throw new IOException("emoji file too large");
     out.write(buf,0,n);}
   }
   if(!tmp.renameTo(f)){tmp.delete();throw new IOException("cache rename failed");}
  }
  CACHE.put(url,f);
  return f;
 }
 private static String sha1(String s)throws Exception{
  byte[] h=MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
  StringBuilder sb=new StringBuilder();
  for(byte b:h)sb.append(String.format("%02x",b));
  return sb.toString();
 }
}
