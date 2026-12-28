package org.telegram.messenger;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.*;
import java.util.*;
/** Xgram own likes/comments in Firestore xgram-ab736.
    posts/{channel_msgId} {likeCount,commentCount,channel,msgId}
    posts/{id}/likes/{firebaseUid} {uid,telegramId,ts}
    posts/{id}/comments/{autoId} {uid,telegramId,name,text,parentId?,parentName?,ts}
      parentId absent = top-level comment; present = reply to that comment.
    posts/{id}/comments/{commentId}/likes/{firebaseUid} {uid,telegramId,ts}
      comment like count = size of that subcollection (no denormalised counter,
      so no other user ever has to update someone else's comment document). */
public class XgramSocial {
 public interface Cb<T>{void on(T v,String err);}
 public static class Comment{
  public String id,name,text,parentId,parentName;
  public long likeCount; public boolean liked;
 }
 private static FirebaseFirestore db(){return FirebaseFirestore.getInstance();}
 private static void auth(Cb<String> cb){
  if(FirebaseAuth.getInstance().getCurrentUser()!=null){cb.on(FirebaseAuth.getInstance().getCurrentUser().getUid(),null);return;}
  FirebaseAuth.getInstance().signInAnonymously()
   .addOnSuccessListener(r->cb.on(r.getUser().getUid(),null))
   .addOnFailureListener(e->cb.on(null,e.getMessage()));}
 public static String key(String channel,int msgId){return channel.toLowerCase()+"_"+msgId;}
 private static DocumentReference post(String channel,int msgId){
  return db().collection("posts").document(key(channel,msgId));}
 public static void counts(String channel,int msgId,Cb<long[]> cb){
  post(channel,msgId).get()
   .addOnSuccessListener(d->{long l=d.getLong("likeCount")==null?0:d.getLong("likeCount");
    long c=d.getLong("commentCount")==null?0:d.getLong("commentCount");cb.on(new long[]{l,c},null);})
   .addOnFailureListener(e->cb.on(new long[]{0,0},e.getMessage()));}
 public static void toggleLike(String channel,int msgId,long telegramId,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=post(channel,msgId);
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
 /** All comments+replies for a post, oldest first, each with like count and
     whether the current (anonymous) user liked it. Like counts are read from
     each comment's likes subcollection, so this is 1 + N reads (N<=200). */
 public static void comments(String channel,int msgId,Cb<List<Comment>> cb){
  auth((uid,authErr)->{
   CollectionReference col=post(channel,msgId).collection("comments");
   col.orderBy("ts",Query.Direction.ASCENDING).limit(200).get()
    .addOnSuccessListener(s->{
     List<Comment> out=new ArrayList<>();
     for(DocumentSnapshot d:s){Comment c=new Comment();c.id=d.getId();
      c.name=String.valueOf(d.get("name"));c.text=String.valueOf(d.get("text"));
      Object pid=d.get("parentId");c.parentId=pid==null?null:String.valueOf(pid);
      Object pn=d.get("parentName");c.parentName=pn==null?null:String.valueOf(pn);
      out.add(c);}
     if(out.isEmpty()){cb.on(out,null);return;}
     int[] left={out.size()};
     for(Comment c:out){
      col.document(c.id).collection("likes").get()
       .addOnSuccessListener(ls->{c.likeCount=ls.size();
        if(uid!=null)for(DocumentSnapshot ld:ls)if(uid.equals(ld.getId()))c.liked=true;
        if(--left[0]==0)cb.on(out,null);})
       .addOnFailureListener(e->{if(--left[0]==0)cb.on(out,null);});}})
    .addOnFailureListener(e->cb.on(new ArrayList<>(),e.getMessage()));});}
 public static void addComment(String channel,int msgId,long telegramId,String name,String text,Cb<Boolean> cb){
  addComment(channel,msgId,telegramId,name,text,null,null,cb);}
 /** parentId/parentName null = top-level comment, otherwise a reply. */
 public static void addComment(String channel,int msgId,long telegramId,String name,String text,
                               String parentId,String parentName,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=post(channel,msgId);
   Map<String,Object> base=new HashMap<>();base.put("channel",channel);base.put("msgId",msgId);
   post.set(base,SetOptions.merge());
   Map<String,Object> m=new HashMap<>();m.put("uid",uid);m.put("telegramId",telegramId);
   m.put("name",name);m.put("text",text);m.put("ts",FieldValue.serverTimestamp());
   if(parentId!=null){m.put("parentId",parentId);
    if(parentName!=null)m.put("parentName",parentName);}
   post.collection("comments").add(m)
    .addOnSuccessListener(r->{post.update("commentCount",FieldValue.increment(1));cb.on(true,null);})
    .addOnFailureListener(e->cb.on(false,e.getMessage()));});}
 /** Toggle the current user's like on one comment/reply. Returns new liked state. */
 public static void toggleCommentLike(String channel,int msgId,String commentId,long telegramId,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference like=post(channel,msgId).collection("comments").document(commentId)
    .collection("likes").document(uid);
   like.get().addOnSuccessListener(d->{
     if(d.exists())like.delete()
      .addOnSuccessListener(v->cb.on(false,null))
      .addOnFailureListener(e->cb.on(true,e.getMessage()));
     else{Map<String,Object> m=new HashMap<>();m.put("uid",uid);m.put("telegramId",telegramId);
      m.put("ts",FieldValue.serverTimestamp());
      like.set(m).addOnSuccessListener(v->cb.on(true,null))
       .addOnFailureListener(e->cb.on(false,e.getMessage()));}})
    .addOnFailureListener(e->cb.on(false,e.getMessage()));});}
}
