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
 // One lock per URL so concurrent views/sends of the same emoji share a
 // single download instead of racing on the same cache/tmp files. Entries
 // are kept (bounded by the number of distinct pack URLs): removing a lock
 // while another thread waits on it would let a third thread create a new
 // lock and download in parallel with the waiter.
 private static final ConcurrentHashMap<String,Object> DOWNLOAD_LOCKS=new ConcurrentHashMap<>();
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
    if(f!=null)CACHE.remove(item.url,f); else CACHE.remove(item.url);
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
  // Trust the file's magic bytes, not the URL: admin/CDN URLs often have
  // no extension, a query string, or a misleading suffix.
  String ext=sniffExtension(f);
  if(ext==null)throw new IOException("emoji unknown format");
  if(ext.equals(".tgs")||ext.equals(".json")){
   File json=f;
   if(ext.equals(".tgs")){
    json=new File(f.getParentFile(),f.getName()+".json");
    if(json.exists()&&(json.length()==0||json.length()>MAX_BYTES))json.delete();
    if(!json.exists()){
     // Unique tmp per thread: concurrent decodes of the same .tgs must not
     // write/rename the same tmp file.
     File tmpJson=new File(f.getParentFile(),f.getName()+".json."+Thread.currentThread().getId()+"."+System.nanoTime()+".tmp");
     try(GZIPInputStream gz=new GZIPInputStream(new FileInputStream(f));
         FileOutputStream out=new FileOutputStream(tmpJson)){
      byte[] buf=new byte[8192]; int n; long total=0;
      while((n=gz.read(buf))>0){total+=n;
       if(total>MAX_BYTES)throw new IOException("tgs gunzipped too large");
       out.write(buf,0,n);}
     }catch(Exception e){tmpJson.delete(); throw e;}
     if(!tmpJson.renameTo(json)){tmpJson.delete();
      // Another thread may have produced the same json meanwhile.
      if(!looksLikeJson(json))throw new IOException("tgs cache rename failed");}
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
  // Serialize per URL (double-checked inside): the picker creates one view
  // per cell, so the same URL is routinely requested concurrently.
  Object lock=DOWNLOAD_LOCKS.get(url);
  if(lock==null){Object fresh=new Object();
   Object prev=DOWNLOAD_LOCKS.putIfAbsent(url,fresh);
   lock=prev!=null?prev:fresh;}
  synchronized(lock){
   return downloadFileLocked(ctx,url);
  }
 }
 private static File downloadFileLocked(Context ctx,String url)throws Exception{
  File cached=CACHE.get(url);
  if(cached!=null&&isFresh(cached)&&sniffExtension(cached)!=null)return cached;
  File dir=new File(ctx.getCacheDir(),"xgram_emoji");
  if(!dir.exists())dir.mkdirs();
  String base=sha1(url);
  // Cache files are named by their sniffed (real) extension, so probe the
  // known extensions instead of guessing one from the URL.
  for(String e:KNOWN_EXTS){
   File f=new File(dir,base+e);
   if(isFresh(f)&&e.equals(sniffExtension(f))){CACHE.put(url,f); return f;}
  }
  HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
  c.setConnectTimeout(8000); c.setReadTimeout(15000);
  c.setRequestProperty("User-Agent","Xgram");
  File tmp=new File(dir,base+"."+Thread.currentThread().getId()+"."+System.nanoTime()+".tmp");
  String ext;
  try{
   int code=c.getResponseCode();
   if(code!=200)throw new IOException("emoji HTTP "+code);
   // No content-type gate: servers label .tgs/Lottie variously
   // (application/x-tgsticker, gzip, text/plain, octet-stream...).
   // The magic-byte sniff below is the real gate, so an HTML error
   // page is still never cached or sent as an emoji.
   try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
    byte[] buf=new byte[8192]; int n; long total=0;
    while((n=in.read(buf))>0){total+=n;
     if(total>MAX_BYTES)throw new IOException("emoji file too large");
     out.write(buf,0,n);}
   }
   ext=sniffExtension(tmp);
   if(ext==null)throw new IOException("emoji bad magic bytes");
  }catch(Exception e){tmp.delete(); if(cached!=null)CACHE.remove(url,cached); throw e;}
  finally{c.disconnect();}
  File f=new File(dir,base+ext);
  if(f.exists())f.delete();
  if(!tmp.renameTo(f)){tmp.delete();throw new IOException("cache rename failed");}
  f.setLastModified(System.currentTimeMillis());
  CACHE.put(url,f);
  return f;
 }
 private static final String[] KNOWN_EXTS={".webp",".gif",".tgs",".json",".png",".jpg"};
 /** Real format from magic bytes, as a canonical extension, or null.
  *  Never guess from the URL: a wrong extension/mime makes Telegram
  *  treat the sent emoji as a plain document. */
 public static String sniffExtension(File f){
  if(f==null||!f.exists())return null;
  try{
   byte[] h=new byte[16]; int n;
   try(FileInputStream in=new FileInputStream(f)){n=in.read(h);}
   if(n<=0)return null;
   if(n>=4&&h[0]=='G'&&h[1]=='I'&&h[2]=='F'&&h[3]=='8')return ".gif";
   if(n>=12&&h[0]=='R'&&h[1]=='I'&&h[2]=='F'&&h[3]=='F'
    &&h[8]=='W'&&h[9]=='E'&&h[10]=='B'&&h[11]=='P')return ".webp";
   if(n>=4&&(h[0]&0xFF)==0x89&&h[1]=='P'&&h[2]=='N'&&h[3]=='G')return ".png";
   if(n>=3&&(h[0]&0xFF)==0xFF&&(h[1]&0xFF)==0xD8&&(h[2]&0xFF)==0xFF)return ".jpg";
   if(n>=2&&(h[0]&0xFF)==0x1F&&(h[1]&0xFF)==0x8B)return ".tgs";
   for(int i=0;i<n;i++){if(h[i]==' '||h[i]=='\n'||h[i]=='\r'||h[i]=='\t')continue;
    return h[i]=='{'?".json":null;}
   return null;
  }catch(Exception e){return null;}
 }
 /** Mime matching the file's real format, or null if unrecognised. */
 public static String mimeForFile(File f){
  String ext=sniffExtension(f);
  if(ext==null)return null;
  switch(ext){
   case ".gif":return "image/gif";
   case ".webp":return "image/webp";
   case ".png":return "image/png";
   case ".jpg":return "image/jpeg";
   case ".tgs":return "application/x-tgsticker";
   default:return "application/json";
  }
 }
 private static boolean isFresh(File f){
  return f!=null&&f.exists()&&f.length()>0
   &&System.currentTimeMillis()-f.lastModified()<CACHE_TTL_MS;
 }
 /** Magic-byte check so an HTML error page etc. is never cached as emoji. */
 private static boolean validMagic(File f,String ext){
  String sniffed=sniffExtension(f);
  return sniffed!=null&&(ext==null||ext.equals(sniffed));
 }
 private static boolean looksLikeJson(File f){return f.exists()&&validMagic(f,".json");}
 private static String sha1(String s)throws Exception{
  byte[] h=MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
  StringBuilder sb=new StringBuilder();
  for(byte b:h)sb.append(String.format("%02x",b));
  return sb.toString();
 }
}
