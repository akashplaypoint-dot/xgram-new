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
 // Single-flight anonymous auth: concurrent like/comment/share calls must
 // share ONE sign-in, otherwise each could mint a different uid (duplicate
 // likes, own-comment delete failing). Waiters queue until it settles.
 private static final Object AUTH_LOCK=new Object();
 private static boolean authInFlight=false;
 private static final ArrayList<Cb<String>> authWaiters=new ArrayList<>();
 private static void auth(Cb<String> cb){
  String existingUid=null;
  synchronized(AUTH_LOCK){
   if(FirebaseAuth.getInstance().getCurrentUser()!=null)
    existingUid=FirebaseAuth.getInstance().getCurrentUser().getUid();
   else{
    authWaiters.add(cb);
    if(authInFlight)return; // join the in-flight sign-in
    authInFlight=true;}}
  if(existingUid!=null){cb.on(existingUid,null);return;}
  FirebaseAuth.getInstance().signInAnonymously()
   .addOnSuccessListener(r->{
    String uid=r.getUser()!=null?r.getUser().getUid():null;
    ArrayList<Cb<String>> waiters;
    synchronized(AUTH_LOCK){authInFlight=false;
     waiters=new ArrayList<>(authWaiters);authWaiters.clear();}
    for(Cb<String> w:waiters)w.on(uid,uid==null?"Sign-in failed":null);})
   .addOnFailureListener(e->{
    ArrayList<Cb<String>> waiters;
    synchronized(AUTH_LOCK){authInFlight=false;
     waiters=new ArrayList<>(authWaiters);authWaiters.clear();}
    for(Cb<String> w:waiters)w.on(null,e.getMessage());});}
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
 /** Whether the current anonymous user liked this post (liked-state UI). */
 public static void isLiked(String channel,int msgId,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   post(channel,msgId).collection("likes").document(uid).get()
    .addOnSuccessListener(d->cb.on(d.exists(),null))
    .addOnFailureListener(e->cb.on(false,e.getMessage()));});}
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
 /** One page of comments+replies, oldest first. There is NO total cap:
     callers keep passing the previous page's last snapshot as cursor until
     hasMore is false, so every comment is reachable however many there are
     (the old 200 cap hid everything past the oldest 200). Page size only
     bounds one fetch. Like count uses count aggregation (not downloading
     the likes subcollection); liked state is one doc read. */
 public static final int COMMENT_PAGE_SIZE=50;
 public static class CommentPage{
  public List<Comment> items=new ArrayList<>();
  public DocumentSnapshot last; public boolean hasMore;
 }
 public static void commentsPage(String channel,int msgId,DocumentSnapshot after,Cb<CommentPage> cb){
  auth((uid,authErr)->{
   CollectionReference col=post(channel,msgId).collection("comments");
   Query q=col.orderBy("ts",Query.Direction.ASCENDING).limit(COMMENT_PAGE_SIZE);
   if(after!=null)q=q.startAfter(after);
   q.get()
    .addOnSuccessListener(s->{
     CommentPage page=new CommentPage();
     for(DocumentSnapshot d:s){Comment c=new Comment();c.id=d.getId();
      c.uid=String.valueOf(d.get("uid")); c.mine=uid!=null&&uid.equals(c.uid); c.name=String.valueOf(d.get("name"));c.text=String.valueOf(d.get("text"));
      Object pid=d.get("parentId");c.parentId=pid==null?null:String.valueOf(pid);
      Object pn=d.get("parentName");c.parentName=pn==null?null:String.valueOf(pn);
      page.items.add(c); page.last=d;}
     page.hasMore=s.size()==COMMENT_PAGE_SIZE;
     if(page.items.isEmpty()){cb.on(page,null);return;}
     int[] left={page.items.size()*2};
     Runnable step=()->{if(--left[0]==0)cb.on(page,null);};
     for(Comment c:page.items){
      CollectionReference likes=col.document(c.id).collection("likes");
      likes.count().get(AggregateSource.SERVER)
       .addOnSuccessListener(ls->{c.likeCount=ls.getCount();step.run();})
       .addOnFailureListener(e->step.run());
      if(uid==null)step.run();
      else likes.document(uid).get()
       .addOnSuccessListener(ld->{c.liked=ld.exists();step.run();})
       .addOnFailureListener(e->step.run());}})
    .addOnFailureListener(e->cb.on(new CommentPage(),e.getMessage()));});}
 /** Every comment+reply, oldest first, fetched page by page with no total
     limit. Prefer commentsPage in UI so a huge thread loads progressively. */
 public static void comments(String channel,int msgId,Cb<List<Comment>> cb){
  ArrayList<Comment> all=new ArrayList<>();
  // Self-recursive page walk; each step is async, so no stack growth.
  class Walk{void next(DocumentSnapshot after){
   commentsPage(channel,msgId,after,(page,err)->{
    if(err!=null){cb.on(all,err);return;}
    all.addAll(page.items);
    if(page.hasMore&&page.last!=null)next(page.last);
    else cb.on(all,null);});}}
  new Walk().next(null);}
 public static void addComment(String channel,int msgId,long telegramId,String name,String text,Cb<Boolean> cb){
  addComment(channel,msgId,telegramId,name,text,null,null,cb);}
 /** parentId/parentName null = top-level comment, otherwise a reply. */
 public static void addComment(String channel,int msgId,long telegramId,String name,String text,
                               String parentId,String parentName,Cb<Boolean> cb){
  auth((uid,err)->{if(uid==null){cb.on(false,err);return;}
   DocumentReference post=post(channel,msgId);
   // Clamp to firestore.rules limits so a long name/text cannot fail the write.
   String safeName=name==null||name.trim().isEmpty()?"Xgram user":name.trim();
   if(safeName.length()>64)safeName=safeName.substring(0,64);
   String safeText=text==null?"":text.trim();
   if(safeText.length()>1000)safeText=safeText.substring(0,1000);
   Map<String,Object> m=new HashMap<>();m.put("uid",uid);m.put("telegramId",telegramId);
   m.put("name",safeName);m.put("text",safeText);m.put("ts",FieldValue.serverTimestamp());
   if(parentId!=null){m.put("parentId",parentId);
    if(parentName!=null)m.put("parentName",parentName.length()>64?parentName.substring(0,64):parentName);}
   // Server-enforced rate limit (firestore.rules): the comment is only
   // accepted in the same batch that stamps rateLimits/{uid}.lastCommentAt
   // with the server time, and that stamp may move at most once per 10s.
   // A modified client skipping the stamp, or commenting faster, is denied
   // by rules - the client-side 10s check is only a courtesy.
   Map<String,Object> rate=new HashMap<>();rate.put("uid",uid);
   rate.put("lastCommentAt",FieldValue.serverTimestamp());
   WriteBatch batch=db().batch();
   batch.set(post,base(channel,msgId),SetOptions.merge());
   batch.set(post.collection("comments").document(),m);
   batch.set(db().collection("rateLimits").document(uid),rate,SetOptions.merge());
   batch.commit()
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
