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
 private static final long CACHE_TTL_MS=7L*24*60*60*1000; // re-download after 7 days
 private static final long MAX_BYTES=5L*1024*1024; // download + gunzipped .tgs cap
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
   File f=null;
   try{
    f=downloadFile(getContext(),item.url);
    Drawable d=decode(f,item.url,size);
    if(d==null)throw new IOException("emoji decode returned null");
    AndroidUtilities.runOnUIThread(()->{
     drawable=d; imageView.setImageDrawable(d);
     imageView.setVisibility(View.VISIBLE); fallbackView.setVisibility(View.GONE);
     if(d instanceof Animatable)((Animatable)d).start();
     if(d instanceof RLottieDrawable)((RLottieDrawable)d).start();
    });
   }catch(Exception e){FileLog.e(e);
    // Corrupt cache must not stick forever: drop it so a retry re-downloads.
    CACHE.remove(item.url);
    if(f!=null){f.delete(); new File(f.getParentFile(),f.getName()+".json").delete();}
   }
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
    if(json.exists()&&(json.length()==0||json.length()>MAX_BYTES))json.delete();
    if(!json.exists()){
     File tmpJson=new File(f.getParentFile(),f.getName()+".json.tmp");
     try(GZIPInputStream gz=new GZIPInputStream(new FileInputStream(f));
         FileOutputStream out=new FileOutputStream(tmpJson)){
      byte[] buf=new byte[8192]; int n; long total=0;
      while((n=gz.read(buf))>0){total+=n;
       if(total>MAX_BYTES)throw new IOException("tgs gunzipped too large");
       out.write(buf,0,n);}
     }catch(Exception e){tmpJson.delete(); throw e;}
     if(!tmpJson.renameTo(json)){tmpJson.delete(); throw new IOException("tgs cache rename failed");}
    }
   }
   if(!looksLikeJson(json))throw new IOException("emoji json corrupt");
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
  String ext=".bin"; String u=url.toLowerCase();
  for(String e:new String[]{".webp",".gif",".tgs",".json",".png"})
   if(u.contains(e)){ext=e;break;}
  File cached=CACHE.get(url);
  if(cached!=null&&isFresh(cached)&&validMagic(cached,ext))return cached;
  File dir=new File(ctx.getCacheDir(),"xgram_emoji");
  if(!dir.exists())dir.mkdirs();
  File f=new File(dir,sha1(url)+ext);
  if(isFresh(f)&&validMagic(f,ext)){CACHE.put(url,f); return f;}
  HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
  c.setConnectTimeout(8000); c.setReadTimeout(15000);
  c.setRequestProperty("User-Agent","Xgram");
  File tmp=new File(dir,f.getName()+".tmp");
  try{
   int code=c.getResponseCode();
   if(code!=200)throw new IOException("emoji HTTP "+code);
   String ct=c.getContentType();
   if(ct!=null&&!ct.trim().isEmpty()){
    String type=ct.split(";")[0].trim().toLowerCase();
    // Missing header is tolerated: magic bytes below still gate the cache.
    if(!type.startsWith("image/")&&!type.equals("application/json")
        &&!type.equals("application/octet-stream"))
     throw new IOException("emoji bad content-type "+type);
   }
   try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
    byte[] buf=new byte[8192]; int n; long total=0;
    while((n=in.read(buf))>0){total+=n;
     if(total>MAX_BYTES)throw new IOException("emoji file too large");
     out.write(buf,0,n);}
   }
   if(!validMagic(tmp,ext))throw new IOException("emoji bad magic bytes for "+ext);
  }catch(Exception e){tmp.delete(); CACHE.remove(url); throw e;}
  finally{c.disconnect();}
  if(f.exists())f.delete();
  if(!tmp.renameTo(f)){tmp.delete();throw new IOException("cache rename failed");}
  f.setLastModified(System.currentTimeMillis());
  CACHE.put(url,f);
  return f;
 }
 private static boolean isFresh(File f){
  return f!=null&&f.exists()&&f.length()>0
   &&System.currentTimeMillis()-f.lastModified()<CACHE_TTL_MS;
 }
 /** Magic-byte check so an HTML error page etc. is never cached as emoji. */
 private static boolean validMagic(File f,String ext){
  try{
   byte[] h=new byte[16]; int n;
   try(FileInputStream in=new FileInputStream(f)){n=in.read(h);}
   if(n<=0)return false;
   boolean gif=n>=4&&h[0]=='G'&&h[1]=='I'&&h[2]=='F'&&h[3]=='8';
   boolean webp=n>=12&&h[0]=='R'&&h[1]=='I'&&h[2]=='F'&&h[3]=='F'
    &&h[8]=='W'&&h[9]=='E'&&h[10]=='B'&&h[11]=='P';
   boolean png=n>=4&&(h[0]&0xFF)==0x89&&h[1]=='P'&&h[2]=='N'&&h[3]=='G';
   boolean gzip=n>=2&&(h[0]&0xFF)==0x1F&&(h[1]&0xFF)==0x8B;
   boolean json=false;
   for(int i=0;i<n;i++){if(h[i]==' '||h[i]=='\n'||h[i]=='\r'||h[i]=='\t')continue;
    json=h[i]=='{'; break;}
   switch(ext){
    case ".gif":return gif;
    case ".webp":return webp;
    case ".png":return png;
    case ".tgs":return gzip;
    case ".json":return json;
    default:return gif||webp||png||gzip||json;
   }
  }catch(Exception e){return false;}
 }
 private static boolean looksLikeJson(File f){return f.exists()&&validMagic(f,".json");}
 private static String sha1(String s)throws Exception{
  byte[] h=MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
  StringBuilder sb=new StringBuilder();
  for(byte b:h)sb.append(String.format("%02x",b));
  return sb.toString();
 }
}
