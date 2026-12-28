package org.telegram.messenger;
import java.util.*;
/** Xgram own free emoji packs (NOT Telegram Premium).
 *  Real Telegram custom/premium emoji are server-side: sending them needs
 *  document ids + Premium entitlement checked by Telegram servers, so a
 *  client cannot unlock them. Xgram packs are original curated unicode
 *  emoji + combos that render on every device and in every app.
 *  Admin can add more via config.json "emoji": ["🔥","👑✨", ...]
 *  (xgram-admin Emoji section). Admin entries appear first. */
public class XgramEmoji {
 public static class Pack{public final String name;public final String[] items;
  Pack(String n,String[] i){name=n;items=i;}}
 public static final Pack[] BUILTIN={
  new Pack("Xgram Fire",new String[]{"🔥","🔥🔥","⚡","💥","🚀","👑","👑✨","💎","🏆","🎯","💯","🌟"}),
  new Pack("Xgram Love",new String[]{"❤️","💖","💗","🥰","😍","🫶","💋","🌹","✨❤️","💞","😘","🤍"}),
  new Pack("Xgram Fun",new String[]{"😂","🤣","😎","🥳","🤯","😜","🙃","🐸","🍿","🎉","🕺","💃"}),
  new Pack("Xgram Sky",new String[]{"☁️","🌤️","🌈","⭐","🌙","☀️","🪐","🌌","🦋","🕊️","🌊","🍃"}),
  new Pack("Xgram BD",new String[]{"🇧🇩","💚❤️","🍚","🐟","🌾","🛺","☕","🥭","🌧️","🏏","⚽","🎶"}),
 };
 /** Admin pack (from config) first if present, then built-in packs. */
 public static List<Pack> packs(){
  List<Pack> out=new ArrayList<>();
  try{List<String> a=XgramConfig.emoji;
   if(a!=null&&!a.isEmpty())out.add(new Pack("Xgram Admin",a.toArray(new String[0])));}catch(Exception ignored){}
  out.addAll(Arrays.asList(BUILTIN)); return out;
 }
}
