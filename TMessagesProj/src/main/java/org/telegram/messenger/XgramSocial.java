package org.telegram.messenger;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
/** Xgram own likes/comments in Firestore xgram-ab736.
    posts/{channel_msgId} {channel,msgId} only - counts are DERIVED from
      subcollection sizes (count aggregation), never denormalised counters,
      so no write ever has to increment a field on a shared document.
    posts/{id}/likes/{firebaseUid} {uid,ts} (no telegramId: less exposure)
    posts/{id}/comments/{autoId} {uid,telegramId,name,text,parentId?,parentName?,ts}
      parentId absent = top-level comment; present = reply to that comment.
    posts/{id}/shares/{firebaseUid} {uid,ts}
    posts/{id}/comments/{commentId}/likes/{firebaseUid} {uid,ts} */
public class XgramSocial {
 public interface Cb<T>{void on(T v,String err);}
 public static class Comment{
  public String id,name,text,parentId,parentName,uid; public boolean mine;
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
 // Counts cache: binds rebind constantly (scroll, notifyDataSetChanged), so
 // without this every bind fired 3 aggregation queries. Fresh entries are
 // served from memory; concurrent binds for one post share one fetch.
 private static final long COUNTS_TTL_MS=60000;
 private static final ConcurrentHashMap<String,long[]> countsCache=new ConcurrentHashMap<>();
 private static final ConcurrentHashMap<String,Long> countsCacheAt=new ConcurrentHashMap<>();
 private static final ConcurrentHashMap<String,ArrayList<Cb<long[]>>> countsPending=new ConcurrentHashMap<>();
 /** Drop cached counts after a like/comment/share/delete so the next
     counts() refetches instead of serving the pre-action numbers. */
 public static void invalidateCounts(String channel,int msgId){
  String k=key(channel,msgId);
  synchronized(countsPending){countsCache.remove(k); countsCacheAt.remove(k);
   // Also drop the pending entry: a fetch started before the action still
   // delivers to its waiters, but must not re-cache its stale result.
   countsPending.remove(k);}}
 /** Derived counts {likes,comments,shares} via count aggregation on each
     subcollection, cached per post for COUNTS_TTL_MS. On aggregation
     failure the stale cached value (or zeros) is returned; the whole
     subcollection is never downloaded as a fallback. */
 public static void counts(String channel,int msgId,Cb<long[]> cb){
  String k=key(channel,msgId);
  long[] cached=countsCache.get(k); Long at=countsCacheAt.get(k);
  if(cached!=null&&at!=null&&System.currentTimeMillis()-at<COUNTS_TTL_MS){
   cb.on(cached.clone(),null); return;}
  ArrayList<Cb<long[]>> waiters=new ArrayList<>(); waiters.add(cb);
  synchronized(countsPending){
   ArrayList<Cb<long[]>> existing=countsPending.get(k);
   if(existing!=null){existing.add(cb); return;}
   countsPending.put(k,waiters);}
  // Seed with stale values so a failed aggregation degrades to them, not 0.
  long[] out=cached!=null?cached.clone():new long[3];
  int[] left={3}; String[] firstErr={null};
  Cb<long[]> done=(v,err)->{
   ArrayList<Cb<long[]>> all;
   synchronized(countsPending){
    // Cache only if this fetch is still the registered one (not invalidated).
    if(err==null&&countsPending.get(k)==waiters){
     if(countsCache.size()>1000){countsCache.clear();countsCacheAt.clear();}
     countsCache.put(k,v.clone()); countsCacheAt.put(k,System.currentTimeMillis());}
    countsPending.remove(k,waiters); all=new ArrayList<>(waiters);}
   for(Cb<long[]> w:all)w.on(v.clone(),err);};
  DocumentReference post=post(channel,msgId);
  countCol(post.collection("likes"),0,out,left,firstErr,done);
  countCol(post.collection("comments"),1,out,left,firstErr,done);
  countCol(post.collection("shares"),2,out,left,firstErr,done);}
 private static void countCol(CollectionReference col,int idx,long[] out,int[] left,String[] firstErr,Cb<long[]> cb){
  col.count().get(AggregateSource.SERVER)
   .addOnSuccessListener(s->{out[idx]=s.getCount(); if(--left[0]==0)cb.on(out,firstErr[0]);})
   // No col.get() fallback: downloading the whole subcollection to count it
   // costs a read per document. Keep the seeded stale/zero value instead.
   .addOnFailureListener(e->{if(firstErr[0]==null)firstErr[0]=e.getMessage();
    if(--left[0]==0)cb.on(out,firstErr[0]);});}
 /** Post doc merge payload: identity only, plus deletes that clean any
     legacy denormalised count fields off old documents. */
 private static Map<String,Object> base(String channel,int msgId){
  Map<String,Object> base=new HashMap<>();base.put("channel",channel);base.put("msgId",msgId);
  base.put("likeCount",FieldValue.delete());base.put("commentCount",FieldValue.delete());
  base.put("shareCount",FieldValue.delete());return base;}
 public static void toggleLike(String channel,int msgId,long telegramId,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=post(channel,msgId);
   DocumentReference like=post.collection("likes").document(uid);
   // telegramId param kept for API compat, deliberately not stored.
   db().runTransaction((Transaction.Function<Boolean>)t->{
    boolean exists=t.get(like).exists(); // all reads before any write
    t.set(post,base(channel,msgId),SetOptions.merge());
    if(exists)t.delete(like);
    else{Map<String,Object> m=new HashMap<>();m.put("uid",uid);
     m.put("ts",FieldValue.serverTimestamp());t.set(like,m);}
    return !exists;})
   .addOnSuccessListener(v->{invalidateCounts(channel,msgId);cb.on(v,null);})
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
      c.uid=String.valueOf(d.get("uid")); c.mine=uid!=null&&uid.equals(c.uid); c.name=String.valueOf(d.get("name"));c.text=String.valueOf(d.get("text"));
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
   post.set(base(channel,msgId),SetOptions.merge());
   // Clamp to firestore.rules limits so a long name/text cannot fail the write.
   String safeName=name==null||name.trim().isEmpty()?"Xgram user":name.trim();
   if(safeName.length()>64)safeName=safeName.substring(0,64);
   String safeText=text==null?"":text.trim();
   if(safeText.length()>1000)safeText=safeText.substring(0,1000);
   Map<String,Object> m=new HashMap<>();m.put("uid",uid);m.put("telegramId",telegramId);
   m.put("name",safeName);m.put("text",safeText);m.put("ts",FieldValue.serverTimestamp());
   if(parentId!=null){m.put("parentId",parentId);
    if(parentName!=null)m.put("parentName",parentName.length()>64?parentName.substring(0,64):parentName);}
   post.collection("comments").add(m)
    .addOnSuccessListener(r->{invalidateCounts(channel,msgId);cb.on(true,null);})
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
     else{Map<String,Object> m=new HashMap<>();m.put("uid",uid); // telegramId not stored
      m.put("ts",FieldValue.serverTimestamp());
      like.set(m).addOnSuccessListener(v->cb.on(true,null))
       .addOnFailureListener(e->cb.on(false,e.getMessage()));}})
    .addOnFailureListener(e->cb.on(false,e.getMessage()));});}

 private static long lastCommentAt=0;
 /** Basic client rate limit: one comment/reply per 10s per app process. */
 public static boolean commentRateLimited(){return System.currentTimeMillis()-lastCommentAt<10000;}
 public static void markComment(){lastCommentAt=System.currentTimeMillis();}
 /** Record a share once per user; returned count = unique sharers, derived
     from the shares subcollection AFTER the transaction commits (a
     transaction may not read after writing). telegramId not stored. */
 public static void recordShare(String channel,int msgId,long telegramId,Cb<Long> cb){
  auth((uid,err)->{if(uid==null){cb.on(0L,err);return;}
   DocumentReference post=post(channel,msgId);
   DocumentReference share=post.collection("shares").document(uid);
   db().runTransaction((Transaction.Function<Boolean>)t->{
    boolean exists=t.get(share).exists(); // read first, then writes only
    t.set(post,base(channel,msgId),SetOptions.merge());
    if(!exists){Map<String,Object> m=new HashMap<>();m.put("uid",uid);
     m.put("ts",FieldValue.serverTimestamp());t.set(share,m);}
    return !exists;})
   .addOnSuccessListener(created->{
    invalidateCounts(channel,msgId);
    long[] out=new long[1]; int[] left={1}; String[] firstErr={null};
    countCol(post.collection("shares"),0,out,left,firstErr,
     (counts,countErr)->cb.on(counts[0],countErr));})
   .addOnFailureListener(e->cb.on(0L,e.getMessage()));});}
 /** Delete own comment (and its replies); rules enforce ownership. */
 public static void deleteComment(String channel,int msgId,String commentId,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=post(channel,msgId);
   CollectionReference col=post.collection("comments");
   col.whereEqualTo("parentId",commentId).get()
    .addOnSuccessListener(replies->{
     WriteBatch batch=db().batch();
     for(DocumentSnapshot r:replies)if(uid.equals(r.getString("uid")))batch.delete(r.getReference()); // others' replies stay (rules)
     batch.delete(col.document(commentId));
     batch.commit().addOnSuccessListener(v->{invalidateCounts(channel,msgId);cb.on(true,null);})
      .addOnFailureListener(e->cb.on(false,e.getMessage()));})
    .addOnFailureListener(e->cb.on(false,e.getMessage()));});}
}
