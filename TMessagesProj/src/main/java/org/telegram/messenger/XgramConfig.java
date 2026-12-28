package org.telegram.messenger;
import org.json.JSONArray; import org.json.JSONObject;
import java.io.*; import java.net.*; import java.util.*;
/** Xgram admin config: https://xgram-admin.vercel.app/config.json
 *  {"reels":["@chan"],"feed":["@chan"],"promo":[],
 *   "emojiPacks":[{"id":"mine","name":"My Pack","items":[
 *     {"id":"fire","name":"Fire","url":"https://example.com/fire.webp","fallback":"🔥"},
 *     {"id":"wave","name":"Wave","url":"https://example.com/wave.tgs","fallback":"👋"}]}],
 *   "emoji":["🔥","https://t.me/addemoji/MyPack"]}
 *  emojiPacks may also be ["https://t.me/addemoji/MyPack"] or
 *  [{"link":"t.me/addemoji/MyPack"}] / [{"short_name":"MyPack"}]:
 *  resolved in-app via messages.getStickerSet (custom emoji pack).
 *  Animated item url may be .webp/.gif (animated), .tgs or Lottie .json.
 *  Legacy flat "emoji" strings still work: a URL becomes an animated item,
 *  anything else is a unicode emoji. Owner adds own files later via admin. */
public class XgramConfig {
 public static final String URL="https://xgram-admin.vercel.app/config.json";
 /** Admin writes Firestore config/app (public read); it overrides the
  *  static config.json above, which stays as the fallback. */
 public static final String FIRESTORE_URL=
  "https://firestore.googleapis.com/v1/projects/xgram-ab736/databases/(default)/documents/config/app";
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
  public String id,name,shortName; public List<EmojiItem> items=new ArrayList<>();
  public EmojiPack(String id,String name){this.id=id;this.name=name;}
  public boolean isTelegramPack(){return shortName!=null&&!shortName.isEmpty();}
 }
 /** Extract pack short name from t.me/addemoji/<name> (or bare name). */
 public static String addEmojiShortName(String v){
  if(v==null)return null; String t=v.trim();
  int i=t.indexOf("addemoji/"); if(i>=0)t=t.substring(i+9);
  else if(t.contains("/")||t.contains(" ")||t.startsWith("http"))return null;
  t=t.split("[/?#]")[0].trim();
  return t.matches("[A-Za-z0-9_]{2,64}")?t:null;}
 public static volatile List<EmojiPack> emojiPacks=new ArrayList<>();
 public static EmojiItem findEmoji(String id){
  if(id==null)return null;
  for(EmojiPack p:emojiPacks)for(EmojiItem i:p.items)if(id.equals(i.id))return i;
  return null;}
 public static volatile boolean adsEnabled=true;
 public interface Callback{void done();}
 /** Static config.json first (fallback), then Firestore config/app:
  *  fields present in Firestore override the static ones. Callback fires
  *  exactly once, after both attempts (each with its own timeout). */
 public static void fetch(Callback cb){
  new Thread(()->{
   try{ apply(fetchJson(URL),false); }
   catch(Exception e){FileLog.e(e);}
   try{ JSONObject doc=fetchJson(FIRESTORE_URL);
    JSONObject fields=doc.optJSONObject("fields");
    if(fields!=null)apply(unwrapFields(fields),true);
   }catch(Exception e){FileLog.e(e);}
   if(cb!=null)AndroidUtilities.runOnUIThread(cb::done);
  }).start();
 }
 private static JSONObject fetchJson(String url)throws Exception{
  HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
  c.setConnectTimeout(8000); c.setReadTimeout(8000);
  if(c.getResponseCode()!=200)throw new IOException("config HTTP "+c.getResponseCode());
  BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream(),"UTF-8"));
  StringBuilder s=new StringBuilder(); String l;
  while((l=r.readLine())!=null)s.append(l);
  r.close(); c.disconnect();
  return new JSONObject(s.toString());
 }
 /** Firestore REST typed values -> plain JSON matching config.json shape. */
 private static JSONObject unwrapFields(JSONObject fields)throws Exception{
  JSONObject out=new JSONObject();
  Iterator<String> keys=fields.keys();
  while(keys.hasNext()){String k=keys.next(); out.put(k,unwrap(fields.optJSONObject(k)));}
  return out;
 }
 private static Object unwrap(JSONObject v)throws Exception{
  if(v==null)return JSONObject.NULL;
  if(v.has("stringValue"))return v.optString("stringValue","");
  if(v.has("booleanValue"))return v.optBoolean("booleanValue",false);
  if(v.has("integerValue"))return v.optLong("integerValue",0);
  if(v.has("doubleValue"))return v.optDouble("doubleValue",0);
  if(v.has("timestampValue"))return v.optString("timestampValue","");
  if(v.has("nullValue"))return JSONObject.NULL;
  JSONObject arr=v.optJSONObject("arrayValue");
  if(arr!=null){JSONArray out=new JSONArray(); JSONArray vals=arr.optJSONArray("values");
   if(vals!=null)for(int i=0;i<vals.length();i++)out.put(unwrap(vals.optJSONObject(i)));
   return out;}
  JSONObject map=v.optJSONObject("mapValue");
  if(map!=null){JSONObject f=map.optJSONObject("fields");
   return f==null?new JSONObject():unwrapFields(f);}
  return JSONObject.NULL;
 }
 private static volatile JSONArray lastPacksRaw;
 /** onlyPresent=false: full static config. true: Firestore override,
  *  only fields actually present replace the static/fallback values. */
 private static void apply(JSONObject o,boolean onlyPresent){
  if(!onlyPresent||o.has("reels"))reels=parse(o.optJSONArray("reels"));
  if(!onlyPresent||o.has("feed"))feed=parse(o.optJSONArray("feed"));
  if(!onlyPresent||o.has("promo"))promo=parse(o.optJSONArray("promo"));
  boolean emojiChanged=false,packsChanged=false;
  if(!onlyPresent||o.has("emoji")){
   List<String> list=new ArrayList<>(); JSONArray ea=o.optJSONArray("emoji");
   if(ea!=null)for(int i=0;i<ea.length();i++){String v=ea.optString(i,"").trim(); if(!v.isEmpty())list.add(v);}
   emoji=list; emojiChanged=true;}
  if(!onlyPresent||o.has("emojiPacks")){lastPacksRaw=o.optJSONArray("emojiPacks"); packsChanged=true;}
  if(emojiChanged||packsChanged)emojiPacks=parsePacks(lastPacksRaw,emoji);
  if(!onlyPresent||o.has("ads")){
   Object ads=o.opt("ads");
   if(ads instanceof Boolean)adsEnabled=(Boolean)ads;
   else if(ads instanceof JSONObject)adsEnabled=((JSONObject)ads).optBoolean("enabled",true);}
 }
 private static List<EmojiPack> parsePacks(JSONArray packs,List<String> emojiList){
  List<EmojiPack> out=new ArrayList<>();
  if(packs!=null)for(int i=0;i<packs.length();i++){
   Object praw=packs.opt(i);
   if(praw instanceof String){String sn=addEmojiShortName((String)praw);
    if(sn!=null){EmojiPack tp=new EmojiPack(slug(sn),sn); tp.shortName=sn; out.add(tp);} continue;}
   JSONObject po=packs.optJSONObject(i); if(po==null)continue;
   String sn=addEmojiShortName(po.optString("link",po.optString("short_name",po.optString("shortName",""))));
   if(sn==null)sn=addEmojiShortName(po.optString("url",""));
   String pid=slug(po.optString("id",sn!=null?sn:"pack"+i));
   EmojiPack pack=new EmojiPack(pid,po.optString("name",sn!=null?sn:"Emoji Pack"));
   pack.shortName=sn;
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
   if(!pack.items.isEmpty()||pack.isTelegramPack())out.add(pack);}
  // Legacy flat emoji list -> one pack, so old admin entries keep working.
  for(String v:emojiList){String sn=v.contains("addemoji/")?addEmojiShortName(v):null;
   if(sn!=null){EmojiPack tp=new EmojiPack(slug(sn),sn); tp.shortName=sn; out.add(0,tp);}}
  if(!emojiList.isEmpty()){EmojiPack legacy=new EmojiPack("admin","Xgram Admin");
   for(int i=0;i<emojiList.size();i++){String v=emojiList.get(i); if(v.contains("addemoji/"))continue;
    boolean isUrl=v.startsWith("http://")||v.startsWith("https://");
    legacy.items.add(new EmojiItem("admin/item"+i,"Emoji",isUrl?v:null,isUrl?"😀":v));}
   if(!legacy.items.isEmpty())out.add(0,legacy);}
  // Dedupe telegram packs (same link in emoji + emojiPacks).
  List<EmojiPack> dedup=new ArrayList<>(); java.util.Set<String> seen=new java.util.HashSet<>();
  for(EmojiPack pk:out){if(pk.isTelegramPack()&&!seen.add(pk.shortName.toLowerCase()))continue; dedup.add(pk);}
  return dedup;}
 private static String slug(String s){String v=s==null?"":s.trim().toLowerCase().replaceAll("[^a-z0-9_-]+","-");
  return v.isEmpty()?"item":v;}
 private static List<String> parse(JSONArray a){List<String> out=new ArrayList<>(); if(a!=null)for(int i=0;i<a.length();i++){String v=a.optString(i,"").trim(); v=v.replace("https://t.me/","").replace("t.me/","").replace("@",""); if(!v.isEmpty())out.add(v);} return out;}
}
