package org.telegram.messenger;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.*;
import java.util.*;
/** Xgram own likes/comments in Firestore xgram-ab736.
    posts/{channel_msgId} {likeCount,commentCount,channel,msgId}
    posts/{id}/likes/{firebaseUid} {uid,telegramId,ts}
    posts/{id}/comments/{autoId} {uid,telegramId,name,text,ts} */
public class XgramSocial {
 public interface Cb<T>{void on(T v,String err);}
 private static FirebaseFirestore db(){return FirebaseFirestore.getInstance();}
 private static void auth(Cb<String> cb){
  if(FirebaseAuth.getInstance().getCurrentUser()!=null){cb.on(FirebaseAuth.getInstance().getCurrentUser().getUid(),null);return;}
  FirebaseAuth.getInstance().signInAnonymously()
   .addOnSuccessListener(r->cb.on(r.getUser().getUid(),null))
   .addOnFailureListener(e->cb.on(null,e.getMessage()));}
 public static String key(String channel,int msgId){return channel.toLowerCase()+"_"+msgId;}
 public static void counts(String channel,int msgId,Cb<long[]> cb){
  db().collection("posts").document(key(channel,msgId)).get()
   .addOnSuccessListener(d->{long l=d.getLong("likeCount")==null?0:d.getLong("likeCount");
    long c=d.getLong("commentCount")==null?0:d.getLong("commentCount");cb.on(new long[]{l,c},null);})
   .addOnFailureListener(e->cb.on(new long[]{0,0},e.getMessage()));}
 public static void toggleLike(String channel,int msgId,long telegramId,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=db().collection("posts").document(key(channel,msgId));
   DocumentReference like=post.collection("likes").document(uid);
   db().runTransaction((Transaction.Function<Boolean>)t->{
    boolean exists=t.get(like).exists();
    Map<String,Object> base=new HashMap<>();base.put("channel",channel);base.put("msgId",msgId);
    t.set(post,base,SetOptions.merge());
    if(exists){t.delete(like);t.update(post,"likeCount",FieldValue.increment(-1));}
    else{Map<String,Object> m=new HashMap<>();m.put("uid",uid);m.put("telegramId",telegramId);
     m.put("ts",FieldValue.serverTimestamp());t.set(like,m);
     t.update(post,"likeCount",FieldValue.increment(1));}
    return !exists;})
   .addOnSuccessListener(v->cb.on(v,null))
   .addOnFailureListener(e->cb.on(false,e.getMessage()));});}
 public static void comments(String channel,int msgId,Cb<List<String[]>> cb){
  db().collection("posts").document(key(channel,msgId)).collection("comments")
   .orderBy("ts",Query.Direction.ASCENDING).limit(200).get()
   .addOnSuccessListener(s->{List<String[]> out=new ArrayList<>();
    for(DocumentSnapshot d:s)out.add(new String[]{String.valueOf(d.get("name")),String.valueOf(d.get("text"))});
    cb.on(out,null);})
   .addOnFailureListener(e->cb.on(new ArrayList<>(),e.getMessage()));}
 public static void addComment(String channel,int msgId,long telegramId,String name,String text,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=db().collection("posts").document(key(channel,msgId));
   Map<String,Object> base=new HashMap<>();base.put("channel",channel);base.put("msgId",msgId);
   post.set(base,SetOptions.merge());
   Map<String,Object> m=new HashMap<>();m.put("uid",uid);m.put("telegramId",telegramId);
   m.put("name",name);m.put("text",text);m.put("ts",FieldValue.serverTimestamp());
   post.collection("comments").add(m)
    .addOnSuccessListener(r->{post.update("commentCount",FieldValue.increment(1));cb.on(true,null);})
    .addOnFailureListener(e->cb.on(false,e.getMessage()));});}
}
