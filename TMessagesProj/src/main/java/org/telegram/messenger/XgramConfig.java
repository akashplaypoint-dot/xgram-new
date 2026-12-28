package org.telegram.messenger;
import org.json.JSONArray; import org.json.JSONObject;
import java.io.*; import java.net.*; import java.util.*;
/** Xgram admin config: https://xgram-admin.vercel.app/config.json
 *  {"reels":["@chan"],"feed":["@chan"],"promo":[],
 *   "emojiPacks":[{"id":"mine","name":"My Pack","items":[
 *     {"id":"fire","name":"Fire","url":"https://example.com/fire.webp","fallback":"🔥"},
 *     {"id":"wave","name":"Wave","url":"https://example.com/wave.tgs","fallback":"👋"}]}],
 *   "emoji":["🔥","https://example.com/old.gif"]}
 *  Animated item url may be .webp/.gif (animated), .tgs or Lottie .json.
 *  Legacy flat "emoji" strings still work: a URL becomes an animated item,
 *  anything else is a unicode emoji. Owner adds own files later via admin. */
public class XgramConfig {
 public static final String URL="https://xgram-admin.vercel.app/config.json";
 public static volatile List<String> reels=new ArrayList<>(), feed=new ArrayList<>(), promo=new ArrayList<>(), emoji=new ArrayList<>();
 public static class EmojiItem{
  public String id,name,url,fallback;
  public EmojiItem(String id,String name,String url,String fallback){
   this.id=id;this.name=name;this.url=url;this.fallback=fallback==null||fallback.isEmpty()?"😀":fallback;}
  public boolean animated(){return url!=null&&!url.isEmpty();}
  /** Token stored inside comment text; resolved against current config. */
  public String token(){return "[xemoji:"+id+"]";}
 }
 public static class EmojiPack{
  public String id,name; public List<EmojiItem> items=new ArrayList<>();
  public EmojiPack(String id,String name){this.id=id;this.name=name;}
 }
 public static volatile List<EmojiPack> emojiPacks=new ArrayList<>();
 public static EmojiItem findEmoji(String id){
  if(id==null)return null;
  for(EmojiPack p:emojiPacks)for(EmojiItem i:p.items)if(id.equals(i.id))return i;
  return null;}
 public static volatile boolean adsEnabled=true;
 public interface Callback{void done();}
 public static void fetch(Callback cb){
  new Thread(()->{ try{
   HttpURLConnection c=(HttpURLConnection)new URL(URL).openConnection(); c.setConnectTimeout(8000); c.setReadTimeout(8000);
   BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream())); StringBuilder s=new StringBuilder(); String l;
   while((l=r.readLine())!=null)s.append(l);
   JSONObject o=new JSONObject(s.toString());
   reels=parse(o.optJSONArray("reels")); feed=parse(o.optJSONArray("feed"));
   promo=parse(o.optJSONArray("promo"));
   emoji=new ArrayList<>(); JSONArray ea=o.optJSONArray("emoji");
   if(ea!=null)for(int i=0;i<ea.length();i++){String v=ea.optString(i,"").trim(); if(!v.isEmpty())emoji.add(v);}
   emojiPacks=parsePacks(o);
   Object ads=o.opt("ads");
   if(ads instanceof Boolean)adsEnabled=(Boolean)ads;
   else if(ads instanceof JSONObject)adsEnabled=((JSONObject)ads).optBoolean("enabled",true);
  }catch(Exception e){FileLog.e(e);} if(cb!=null)AndroidUtilities.runOnUIThread(cb::done); }).start();
 }
 private static List<EmojiPack> parsePacks(JSONObject o){
  List<EmojiPack> out=new ArrayList<>();
  JSONArray packs=o.optJSONArray("emojiPacks");
  if(packs!=null)for(int i=0;i<packs.length();i++){
   JSONObject po=packs.optJSONObject(i); if(po==null)continue;
   String pid=slug(po.optString("id","pack"+i));
   EmojiPack pack=new EmojiPack(pid,po.optString("name","Emoji Pack"));
   JSONArray items=po.optJSONArray("items");
   if(items!=null)for(int j=0;j<items.length();j++){
    Object raw=items.opt(j);
    if(raw instanceof JSONObject){JSONObject io=(JSONObject)raw;
     String url=io.optString("url","").trim();
     String fb=io.optString("fallback",io.optString("emoji","😀"));
     String iid=pid+"/"+slug(io.optString("id","item"+j));
     pack.items.add(new EmojiItem(iid,io.optString("name","Emoji"),url.isEmpty()?null:url,fb));
    }else{String v=String.valueOf(raw).trim(); if(v.isEmpty())continue;
     boolean isUrl=v.startsWith("http://")||v.startsWith("https://");
     pack.items.add(new EmojiItem(pid+"/item"+j,"Emoji",isUrl?v:null,isUrl?"😀":v));}}
   if(!pack.items.isEmpty())out.add(pack);}
  // Legacy flat emoji list -> one pack, so old admin entries keep working.
  if(!emoji.isEmpty()){EmojiPack legacy=new EmojiPack("admin","Xgram Admin");
   for(int i=0;i<emoji.size();i++){String v=emoji.get(i);
    boolean isUrl=v.startsWith("http://")||v.startsWith("https://");
    legacy.items.add(new EmojiItem("admin/item"+i,"Emoji",isUrl?v:null,isUrl?"😀":v));}
   out.add(0,legacy);}
  return out;}
 private static String slug(String s){String v=s==null?"":s.trim().toLowerCase().replaceAll("[^a-z0-9_-]+","-");
  return v.isEmpty()?"item":v;}
 private static List<String> parse(JSONArray a){List<String> out=new ArrayList<>(); if(a!=null)for(int i=0;i<a.length();i++){String v=a.optString(i,"").trim(); v=v.replace("https://t.me/","").replace("t.me/","").replace("@",""); if(!v.isEmpty())out.add(v);} return out;}
}
