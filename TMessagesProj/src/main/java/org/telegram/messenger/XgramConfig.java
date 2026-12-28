package org.telegram.messenger;
import org.json.JSONArray; import org.json.JSONObject;
import java.io.*; import java.net.*; import java.util.*;
/** Xgram admin config: https://xgram-admin.vercel.app/config.json
 *  {"reels":["@chan"],"feed":["@chan"],"promo":[],"emoji":[]} */
public class XgramConfig {
 public static final String URL="https://xgram-admin.vercel.app/config.json";
 public static volatile List<String> reels=new ArrayList<>(), feed=new ArrayList<>(), promo=new ArrayList<>(), emoji=new ArrayList<>();
 public static volatile boolean adsEnabled=true;
 public interface Callback{void done();}
 public static void fetch(Callback cb){
  new Thread(()->{ try{
   HttpURLConnection c=(HttpURLConnection)new URL(URL).openConnection(); c.setConnectTimeout(8000); c.setReadTimeout(8000);
   BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream())); StringBuilder s=new StringBuilder(); String l;
   while((l=r.readLine())!=null)s.append(l);
   JSONObject o=new JSONObject(s.toString());
   reels=parse(o.optJSONArray("reels")); feed=parse(o.optJSONArray("feed"));
   promo=parse(o.optJSONArray("promo")); emoji=parse(o.optJSONArray("emoji"));
   Object ads=o.opt("ads");
   if(ads instanceof Boolean)adsEnabled=(Boolean)ads;
   else if(ads instanceof JSONObject)adsEnabled=((JSONObject)ads).optBoolean("enabled",true);
  }catch(Exception e){FileLog.e(e);} if(cb!=null)AndroidUtilities.runOnUIThread(cb::done); }).start();
 }
 private static List<String> parse(JSONArray a){List<String> out=new ArrayList<>(); if(a!=null)for(int i=0;i<a.length();i++){String v=a.optString(i,"").trim(); v=v.replace("https://t.me/","").replace("t.me/","").replace("@",""); if(!v.isEmpty())out.add(v);} return out;}
}
