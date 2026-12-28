package org.telegram.ui;
import android.app.AlertDialog; import android.content.*; import android.graphics.Color; import android.net.Uri; import android.os.Bundle;
import android.view.*; import android.widget.*;
import androidx.recyclerview.widget.*;
import org.telegram.messenger.*; import org.telegram.tgnet.TLRPC; import org.telegram.ui.ActionBar.*; import org.telegram.ui.Components.*;
import java.io.File; import java.util.*;
/** Xgram Reels (full-screen native videos) / Feed (photo+text cards) from admin channels. */
public abstract class XgramPostsActivity extends BaseFragment {
 protected abstract boolean videoOnly(); protected abstract String title();
 static class Post{String username; long did; TLRPC.Message m; TLRPC.Chat chat;}
 private final ArrayList<Post> posts=new ArrayList<>();
 private RecyclerView list; private Adapter adapter; private TextView empty;
 private VideoPlayer player; private int playing=-1; private boolean userPaused=false; private int pendingChannels=0, failedChannels=0;
 // Playing video is tracked by post identity, not position: channel history
 // arriving later re-sorts posts, so a position would point at another video.
 private String playingKey=null; private TextureView playingTexture=null;
 // Position of the last released/paused player, keyed by post, so a rebind,
 // recycle or interstitial resumes there instead of restarting from 0.
 private String savedKey=null; private long savedPosMs=0;
 private boolean destroyed=false, adShowing=false; private int dialogCount=0;
 private final HashSet<String> postKeys=new HashSet<>();
 private int lastAdPos=-1; private long lastAdAt=0;
 // Pagination: per channel oldest loaded message id + dialog id, so
 // scrolling near the end fetches the next older page (offset_id).
 private final HashMap<String,Long> chanDid=new HashMap<>();
 private final HashMap<String,Integer> chanOldest=new HashMap<>();
 private final HashSet<String> chanLoading=new HashSet<>(), chanDone=new HashSet<>();
 private static String keyOf(Post p){return p.username.toLowerCase()+"_"+p.m.id;}
 @Override public View createView(Context ctx){
  if(actionBar!=null){actionBar.setTitle(videoOnly()?title():"Xgram"); if(!videoOnly())actionBar.setSubtitle(title()); actionBar.setBackButtonDrawable(new BackDrawable(false));
   actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){public void onItemClick(int id){if(id==-1)finishFragment();}});}
  FrameLayout root=new FrameLayout(ctx); root.setBackgroundColor(videoOnly()?Color.BLACK:Theme.getColor(Theme.key_windowBackgroundGray));
  list=new RecyclerView(ctx); LinearLayoutManager lm=new LinearLayoutManager(ctx); list.setLayoutManager(lm);
  adapter=new Adapter(); list.setAdapter(adapter); root.addView(list,new FrameLayout.LayoutParams(-1,-1));
  if(videoOnly())new PagerSnapHelper().attachToRecyclerView(list);
  list.addOnScrollListener(new RecyclerView.OnScrollListener(){
   public void onScrollStateChanged(RecyclerView r,int s){if(videoOnly()&&s==RecyclerView.SCROLL_STATE_IDLE)playVisible(lm,true);}
   public void onScrolled(RecyclerView r,int dx,int dy){
    if(dy<=0||posts.isEmpty())return;
    if(lm.findLastVisibleItemPosition()>=posts.size()-5)loadMore();}});
  empty=new TextView(ctx); empty.setText("Loading..."); empty.setTextColor(videoOnly()?Color.WHITE:Color.GRAY); empty.setGravity(Gravity.CENTER);
  root.addView(empty,new FrameLayout.LayoutParams(-1,-1));
  if(!videoOnly()){View wave=new View(ctx);
   android.graphics.drawable.GradientDrawable wg=new android.graphics.drawable.GradientDrawable(
    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xFFB3E5FC,0xFF4FC3F7,0xFF0288D1});
   wg.setCornerRadii(new float[]{0,0,0,0,AndroidUtilities.dp(60),AndroidUtilities.dp(60),AndroidUtilities.dp(120),AndroidUtilities.dp(120)});
   wave.setBackground(wg); root.addView(wave,new FrameLayout.LayoutParams(-1,AndroidUtilities.dp(64),Gravity.TOP));
   list.setPadding(0,AndroidUtilities.dp(40),0,AndroidUtilities.dp(90)); list.setClipToPadding(false);}
  empty.setOnClickListener(v->{stopPlayer(); savedKey=null; savedPosMs=0; posts.clear(); postKeys.clear(); chanDid.clear(); chanOldest.clear(); chanLoading.clear(); chanDone.clear(); lastAdPos=-1; adapter.notifyDataSetChanged(); empty.setText("Loading..."); load();});
  destroyed=false; fragmentView=root; XgramAds.init(getParentActivity()!=null?getParentActivity():ctx); XgramAds.maybeShowAppOpen(getParentActivity());
  XgramConfig.fetch(this::load); return root;
 }
 @Override public void onFragmentDestroy(){destroyed=true; stopPlayer(); super.onFragmentDestroy();}
 @Override public void onPause(){super.onPause(); capturePosition(); if(player!=null)player.pause();}
 @Override public void onResume(){super.onResume();
  if(videoOnly()&&player!=null&&!userPaused&&dialogCount==0&&!adShowing)player.play();
  else if(videoOnly()&&player==null&&!posts.isEmpty()&&list!=null)
   list.post(()->playVisible((LinearLayoutManager)list.getLayoutManager()));}
 private void capturePosition(){
  if(player!=null&&playingKey!=null)try{long pos=player.getCurrentPosition();
   if(pos>0){savedKey=playingKey; savedPosMs=pos;}}catch(Exception ignored){}}
 /** Playback may only start/resume while this fragment is actually in front:
     not destroyed/paused, no dialog or full-screen ad over the video. */
 private boolean canPlay(){return !destroyed&&!isPaused()&&dialogCount==0&&!adShowing
  &&fragmentView!=null&&fragmentView.getVisibility()==View.VISIBLE;}
 private void stopPlayer(){capturePosition();
  if(player!=null){player.releasePlayer(true); player=null;} playing=-1; playingKey=null; playingTexture=null;}
 /** Show a dialog over the video: pause behind it, resume on dismiss
     (unless the user had paused, or the fragment left meanwhile). */
 private void showDialogPaused(AlertDialog dialog){
  // Counter, not a boolean: Report/Privacy opened from the post menu shows
  // before the menu dismisses, and that dismiss must not resume playback.
  dialogCount++; capturePosition(); if(player!=null)player.pause();
  dialog.setOnDismissListener(d->{if(--dialogCount<0)dialogCount=0;
   if(player!=null&&!userPaused&&canPlay())player.play();
   else if(player==null&&videoOnly()&&list!=null) // recycled behind dialog
    list.post(()->playVisible((LinearLayoutManager)list.getLayoutManager()));});
  dialog.show();}
 private void openPrivacy(){
  if(getParentActivity()==null)return;
  dialogCount++; capturePosition(); if(player!=null)player.pause();
  XgramAds.showPrivacyOptions(getParentActivity(),()->{
   if(--dialogCount<0)dialogCount=0;
   if(player!=null&&!userPaused&&canPlay())player.play();
   else if(player==null&&videoOnly()&&list!=null)
    list.post(()->playVisible((LinearLayoutManager)list.getLayoutManager()));});}
 private void load(){List<String> chans=videoOnly()?XgramConfig.reels:XgramConfig.feed;
  if(chans.isEmpty()){empty.setText("No channels yet. Add channel links in Xgram Admin Panel."); return;}
  pendingChannels=chans.size(); failedChannels=0;
  for(String ch:chans)resolve(ch);}
 private void resolve(String username){
  TLRPC.TL_contacts_resolveUsername req=new TLRPC.TL_contacts_resolveUsername(); req.username=username;
  getConnectionsManager().sendRequest(req,(res,err)->AndroidUtilities.runOnUIThread(()->{
   if(!(res instanceof TLRPC.TL_contacts_resolvedPeer)){channelDone(true);return;}
   TLRPC.TL_contacts_resolvedPeer r=(TLRPC.TL_contacts_resolvedPeer)res;
   getMessagesController().putUsers(r.users,false); getMessagesController().putChats(r.chats,false);
   long did=DialogObject.getPeerDialogId(r.peer); chanDid.put(username,did);
   history(username,did,0);}));}
 private void loadMore(){
  for(Map.Entry<String,Long> e:new ArrayList<>(chanDid.entrySet())){
   String u=e.getKey();
   if(chanLoading.contains(u)||chanDone.contains(u))continue;
   Integer oldest=chanOldest.get(u); if(oldest==null)continue;
   history(u,e.getValue(),oldest);}}
 private void history(String username,long did,int offsetId){
  if(!chanLoading.add(username))return;
  TLRPC.TL_messages_getHistory req=new TLRPC.TL_messages_getHistory();
  req.peer=getMessagesController().getInputPeer(did); req.limit=offsetId==0?50:51; req.offset_id=offsetId;
  if(offsetId!=0)req.add_offset=-1; // channel older-page pattern (upstream)
  getConnectionsManager().sendRequest(req,(res,err)->AndroidUtilities.runOnUIThread(()->{
   chanLoading.remove(username);
   if(!(res instanceof TLRPC.messages_Messages)||getContext()==null){if(offsetId==0)channelDone(true);return;}
   int oldest=Integer.MAX_VALUE, raw=0;
   for(TLRPC.Message m:((TLRPC.messages_Messages)res).messages){raw++; if(m.id<oldest)oldest=m.id;
    boolean video=m.media instanceof TLRPC.TL_messageMediaDocument && m.media.document!=null && m.media.document.mime_type!=null && m.media.document.mime_type.startsWith("video");
    boolean photo=m.media instanceof TLRPC.TL_messageMediaPhoto;
    if(videoOnly()?!video:(video||(!photo&&(m.message==null||m.message.isEmpty()))))continue;
    Post p=new Post(); p.username=username; p.did=did; p.m=m; p.chat=did<0?getMessagesController().getChat(-did):null;
    if(postKeys.add(keyOf(p)))posts.add(p);} // dedupe same username+msgId
   Collections.sort(posts,(a,b)->Integer.compare(b.m.date,a.m.date));
   empty.setVisibility(posts.isEmpty()?View.VISIBLE:View.GONE);
   if(posts.isEmpty())empty.setText(videoOnly()?"No videos yet":"No posts yet");
   adapter.notifyDataSetChanged();
   if(videoOnly()&&!posts.isEmpty())list.post(()->{
    LinearLayoutManager lm=(LinearLayoutManager)list.getLayoutManager();
    if(player!=null&&playingKey!=null){
     // Re-sort/rebind must not restart the playing video: if it is still the
     // visible post, keep the same player and just reattach it to the
     // holder's (possibly fresh) TextureView at its current position.
     int vis=lm.findFirstCompletelyVisibleItemPosition();
     if(vis<0)vis=lm.findFirstVisibleItemPosition();
     if(vis>=0&&vis<posts.size()&&playingKey.equals(keyOf(posts.get(vis)))){
      playing=vis;
      RecyclerView.ViewHolder h=list.findViewHolderForAdapterPosition(vis);
      if(h instanceof Holder&&playingKey.equals(((Holder)h).boundKey)
          &&((Holder)h).texture!=null&&((Holder)h).texture!=playingTexture){
       playingTexture=((Holder)h).texture; player.setTextureView(playingTexture);}
      return;}}
    playVisible(lm);});
   if(raw<(offsetId==0?50:51)||oldest==Integer.MAX_VALUE)chanDone.add(username);
   else chanOldest.put(username,oldest);
   if(offsetId==0)channelDone(false);}));}
 private void channelDone(boolean failed){
  if(failed)failedChannels++;
  if(--pendingChannels>0)return;
  if(posts.isEmpty()){empty.setVisibility(View.VISIBLE);
   empty.setText(failedChannels>0?"Could not load. Check internet, tap to retry":(videoOnly()?"No videos yet":"No posts yet"));}}
 private void playVisible(LinearLayoutManager lm){playVisible(lm,false);}
 /** fromScroll=true only for a user scroll settling: that clears a manual
     pause for the newly visible post. Programmatic calls (history rebind,
     resume, ad close) respect userPaused and never autoplay over a
     dialog/ad or while paused/destroyed/hidden. */
 private void playVisible(LinearLayoutManager lm,boolean fromScroll){
  if(lm==null||list==null||!canPlay())return;
  int pos=lm.findFirstCompletelyVisibleItemPosition(); if(pos<0)pos=lm.findFirstVisibleItemPosition();
  if(pos<0||pos>=posts.size())return;
  Post p=posts.get(pos); String k=keyOf(p);
  if(k.equals(playingKey)&&player!=null){playing=pos;
   // Same post, maybe a fresh TextureView after rebind: reattach the same
   // player (position preserved), never recreate it.
   RecyclerView.ViewHolder h=list.findViewHolderForAdapterPosition(pos);
   if(h instanceof Holder&&k.equals(((Holder)h).boundKey)&&((Holder)h).texture!=null
       &&((Holder)h).texture!=playingTexture){
    playingTexture=((Holder)h).texture; player.setTextureView(playingTexture);}
   if(!userPaused)player.play();
   return;}
  if(fromScroll)userPaused=false;
  // Interstitial at most once per ad position per 2 minutes, so scrolling
  // up/down over the same position cannot re-show it repeatedly.
  long now=System.currentTimeMillis();
  if(!userPaused&&pos>0&&pos%5==0&&(pos!=lastAdPos||now-lastAdAt>120000)){
   lastAdPos=pos; lastAdAt=now;
   capturePosition(); if(player!=null)player.pause();
   adShowing=true;
   // Resume at the saved position: playVisible seeks if the visible post
   // is the one that was playing, and starts the new post otherwise. The
   // player is not stopped/recreated blindly on ad close.
   if(XgramAds.showInterstitial(getParentActivity(),
       ()->AndroidUtilities.runOnUIThread(()->{adShowing=false;
        playVisible(lm,fromScroll);})))return;
   adShowing=false;}
  RecyclerView.ViewHolder h=list.findViewHolderForAdapterPosition(pos); if(!(h instanceof Holder))return;
  Holder holder=(Holder)h; if(holder.texture==null||!k.equals(holder.boundKey))return;
  stopPlayer(); playing=pos; playingKey=k; playingTexture=holder.texture;
  try{MessageObject mo=new MessageObject(currentAccount,p.m,false,false);
   File f=FileLoader.getInstance(currentAccount).getPathToAttach(p.m.media.document);
   Uri uri=(f!=null&&f.exists())?Uri.fromFile(f):FileStreamLoadOperation.prepareUri(currentAccount,p.m.media.document,mo);
   player=new VideoPlayer(); player.setTextureView(holder.texture); player.preparePlayer(uri,"other"); player.setLooping(true);
   if(k.equals(savedKey)&&savedPosMs>500)player.seekTo(savedPosMs);
   if(!userPaused)player.play(); // else prepared+seeked, tap resumes
  }catch(Exception e){FileLog.e(e); stopPlayer();} }
 private void openPost(Post p,boolean withMsg){Bundle a=new Bundle(); if(p.did<0)a.putLong("chat_id",-p.did); else a.putLong("user_id",p.did);
  if(withMsg)a.putInt("message_id",p.m.id); presentFragment(new ChatActivity(a));}
 private void toast(String s){if(getContext()!=null)Toast.makeText(getContext(),s,Toast.LENGTH_SHORT).show();}
 private void like(Post p){like(p,null);}
 private void like(Post p,TextView btn){
  XgramSocial.toggleLike(p.username,p.m.id,getUserConfig().getClientUserId(),(liked,err)->
   AndroidUtilities.runOnUIThread(()->{if(err!=null)toast("Like failed: "+err);
    else{toast(liked?"Liked \u2764":"Like removed"); if(btn!=null)refreshCounts(p,btn,null);}}));}
 private void refreshCounts(Post p,TextView likeBtn,TextView commentBtn){refreshCounts(p,likeBtn,commentBtn,null);}
 private void refreshCounts(Post p,TextView likeBtn,TextView commentBtn,TextView shareBtn){
  String k=keyOf(p); if(likeBtn!=null)likeBtn.setTag(k);
  XgramSocial.counts(p.username,p.m.id,(c,err)->AndroidUtilities.runOnUIThread(()->{
   if(likeBtn!=null&&k.equals(likeBtn.getTag())){boolean nl=likeBtn.getText().toString().contains("\n");
    likeBtn.setText(nl?"\u2661\n"+c[0]:"\u2661 "+c[0]);
    XgramSocial.isLiked(p.username,p.m.id,(liked,e2)->AndroidUtilities.runOnUIThread(()->{
     if(!k.equals(likeBtn.getTag()))return; // recycled for another post
     likeBtn.setText(nl?(liked?"\u2665\n":"\u2661\n")+c[0]:(liked?"\u2665 ":"\u2661 ")+c[0]);
     likeBtn.setTextColor(liked?0xFFE0245E:(nl?Color.WHITE:Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)));}));}
   if(commentBtn!=null)commentBtn.setText(commentBtn.getText().toString().contains("\n")?"💬\n"+c[1]:"💬 "+c[1]);
   if(shareBtn!=null&&c.length>2)shareBtn.setText(shareBtn.getText().toString().contains("\n")?"↗\n"+c[2]:"↗ "+c[2]);}));}
 private void comments(Post p){
  if(getParentActivity()==null)return;
  Context ctx=getParentActivity();
  LinearLayout box=new LinearLayout(ctx); box.setOrientation(LinearLayout.VERTICAL);
  int pad=AndroidUtilities.dp(16); box.setPadding(pad,pad,pad,pad);
  LinearLayout listBox=new LinearLayout(ctx); listBox.setOrientation(LinearLayout.VERTICAL); box.addView(listBox);
  TextView status=new TextView(ctx); status.setText("Loading comments..."); listBox.addView(status);
  TextView replyTo=new TextView(ctx); replyTo.setVisibility(View.GONE); replyTo.setTextSize(13);
  replyTo.setPadding(0,AndroidUtilities.dp(8),0,0); box.addView(replyTo);
  EditText input=new EditText(ctx); input.setHint("Write a comment"); box.addView(input);
  // replyTarget[0]=parent comment id, [1]=parent name; null id = top-level comment
  String[] replyTarget=new String[2];
  // Unlimited comments, loaded a page at a time: cursor walks the whole
  // collection (no total cap), "Load more" fetches the next page until
  // hasMore is false. Reload (after posting/deleting) restarts from page 1.
  ArrayList<XgramSocial.Comment> loaded=new ArrayList<>();
  Object[] cursor=new Object[1]; boolean[] hasMore={false}, loadingPage={false};
  Runnable[] reload=new Runnable[1], render=new Runnable[1], loadPage=new Runnable[1];
  render[0]=()->{
   listBox.removeAllViews();
   if(loaded.isEmpty()&&!hasMore[0]){TextView t=new TextView(ctx);t.setText("No comments yet");listBox.addView(t);return;}
   // top-level comments first, each followed by its loaded replies (indented);
   // replies whose parent is on a later page show at the end until it loads
   ArrayList<XgramSocial.Comment> ordered=new ArrayList<>();
   for(XgramSocial.Comment c:loaded)if(c.parentId==null){ordered.add(c);
    for(XgramSocial.Comment r:loaded)if(c.id.equals(r.parentId))ordered.add(r);}
   for(XgramSocial.Comment c:loaded)if(c.parentId!=null&&!ordered.contains(c))ordered.add(c);
   for(XgramSocial.Comment c:ordered){
    boolean isReply=c.parentId!=null;
    LinearLayout row=new LinearLayout(ctx); row.setOrientation(LinearLayout.VERTICAL);
    row.setPadding(isReply?AndroidUtilities.dp(28):0,AndroidUtilities.dp(6),0,AndroidUtilities.dp(2));
    TextView body=new TextView(ctx);
    body.setText(c.name+": "+c.text); body.setTextSize(isReply?14:15); row.addView(body);
    LinearLayout acts=new LinearLayout(ctx); acts.setOrientation(LinearLayout.HORIZONTAL);
    TextView likeB=new TextView(ctx);
    likeB.setText((c.liked?"♥ ":"♡ ")+c.likeCount); likeB.setTextSize(14);
    likeB.setPadding(AndroidUtilities.dp(8),AndroidUtilities.dp(10),AndroidUtilities.dp(16),AndroidUtilities.dp(10));
    likeB.setMinHeight(AndroidUtilities.dp(44)); ripple(likeB);
    likeB.setOnClickListener(v->XgramSocial.toggleCommentLike(p.username,p.m.id,c.id,
     getUserConfig().getClientUserId(),(liked,e2)->AndroidUtilities.runOnUIThread(()->{
      if(e2!=null)toast("Like failed: "+e2);
      else{c.liked=liked;c.likeCount+=liked?1:-1;if(c.likeCount<0)c.likeCount=0;
       likeB.setText((c.liked?"♥ ":"♡ ")+c.likeCount);}})));
    acts.addView(likeB);
    if(!isReply){TextView replyB=new TextView(ctx); replyB.setText("Reply"); replyB.setTextSize(14);
     replyB.setPadding(AndroidUtilities.dp(8),AndroidUtilities.dp(10),AndroidUtilities.dp(16),AndroidUtilities.dp(10));
     replyB.setMinHeight(AndroidUtilities.dp(44)); ripple(replyB);
     replyB.setOnClickListener(v->{replyTarget[0]=c.id;replyTarget[1]=c.name;
      replyTo.setText("Replying to "+c.name+"  (tap to cancel)");replyTo.setVisibility(View.VISIBLE);
      input.setHint("Write a reply");input.requestFocus();});
     acts.addView(replyB);}
    if(c.mine){TextView delB=new TextView(ctx); delB.setText("Delete"); delB.setTextSize(14);
     delB.setTextColor(0xFFE53935);
     delB.setPadding(AndroidUtilities.dp(8),AndroidUtilities.dp(10),AndroidUtilities.dp(16),AndroidUtilities.dp(10));
     delB.setMinHeight(AndroidUtilities.dp(44)); ripple(delB);
     delB.setOnClickListener(v->new AlertDialog.Builder(ctx).setTitle("Delete comment?")
      .setMessage("Your comment will be deleted.").setNegativeButton("Cancel",null)
      .setPositiveButton("Delete",(dd,ww)->XgramSocial.deleteComment(p.username,p.m.id,c.id,
       (ok,e3)->AndroidUtilities.runOnUIThread(()->{toast(ok?"Comment deleted":"Delete failed: "+e3);
        if(ok)reload[0].run();}))).show());
     acts.addView(delB);}
    row.addView(acts); listBox.addView(row);}
   if(hasMore[0]){TextView more=new TextView(ctx);
    more.setText(loadingPage[0]?"Loading...":"Load more comments");
    more.setTextSize(15); more.setGravity(Gravity.CENTER);
    more.setPadding(0,AndroidUtilities.dp(14),0,AndroidUtilities.dp(14));
    more.setMinHeight(AndroidUtilities.dp(48)); ripple(more);
    more.setOnClickListener(v->loadPage[0].run());
    listBox.addView(more);}};
  loadPage[0]=()->{
   if(loadingPage[0])return; loadingPage[0]=true;
   if(!loaded.isEmpty())render[0].run(); // show Loading... on the button
   XgramSocial.commentsPage(p.username,p.m.id,
    (com.google.firebase.firestore.DocumentSnapshot)cursor[0],
    (page,err)->AndroidUtilities.runOnUIThread(()->{
     loadingPage[0]=false;
     if(err!=null){listBox.removeAllViews();
      TextView t=new TextView(ctx);t.setText("Comments failed: "+err);listBox.addView(t);
      {TextView retry=new TextView(ctx);retry.setText("Retry");
       retry.setGravity(Gravity.CENTER);retry.setMinHeight(AndroidUtilities.dp(48));
       retry.setPadding(0,AndroidUtilities.dp(14),0,AndroidUtilities.dp(14));ripple(retry);
       retry.setOnClickListener(v->loadPage[0].run());listBox.addView(retry);}
      return;}
     loaded.addAll(page.items); cursor[0]=page.last; hasMore[0]=page.hasMore;
     render[0].run();}));};
  reload[0]=()->{loaded.clear();cursor[0]=null;hasMore[0]=false;loadPage[0].run();};
  replyTo.setOnClickListener(v->{replyTarget[0]=null;replyTarget[1]=null;
   replyTo.setVisibility(View.GONE);input.setHint("Write a comment");});
  reload[0].run();
  ScrollView scroll=new ScrollView(ctx); scroll.addView(box);
  AlertDialog dialog=new AlertDialog.Builder(ctx).setTitle("Comments").setView(scroll)
   .setNegativeButton("Close",null)
   .setPositiveButton("Send",null).create();
  dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String text=input.getText().toString().trim(); if(text.isEmpty())return;
   if(XgramSocial.commentRateLimited()){toast("Please wait a few seconds before commenting again");return;}
   XgramSocial.markComment();
   String name="Xgram user"; try{TLRPC.User u=getUserConfig().getCurrentUser();
    if(u!=null&&u.first_name!=null)name=u.first_name;}catch(Exception ignored){}
   boolean isReply=replyTarget[0]!=null;
   XgramSocial.addComment(p.username,p.m.id,getUserConfig().getClientUserId(),name,text,
    replyTarget[0],replyTarget[1],(ok,err)->AndroidUtilities.runOnUIThread(()->{
     toast(ok?(isReply?"Reply posted":"Comment posted"):"Comment failed: "+err);
     if(ok){input.setText("");replyTarget[0]=null;replyTarget[1]=null;
      replyTo.setVisibility(View.GONE);input.setHint("Write a comment");reload[0].run();}}));}));
  showDialogPaused(dialog);}

 private void share(Post p){share(p,null);}
 private void share(Post p,TextView btn){
  XgramSocial.recordShare(p.username,p.m.id,getUserConfig().getClientUserId(),(count,err)->
   AndroidUtilities.runOnUIThread(()->{if(btn!=null&&err==null)
    btn.setText(btn.getText().toString().contains("\n")?"↗\n"+count:"↗ "+count);}));
  Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
  i.putExtra(Intent.EXTRA_TEXT,"https://t.me/"+p.username+"/"+p.m.id);
  if(getParentActivity()!=null)getParentActivity().startActivity(Intent.createChooser(i,"Share"));}
 private void rewarded(Post p){
  capturePosition(); if(player!=null)player.pause();
  boolean[] earned={false}; adShowing=true;
  // Resume only on close/fail; thanks toast only if actually earned.
  boolean shown=XgramAds.showRewarded(getParentActivity(),
   ()->earned[0]=true,
   ()->AndroidUtilities.runOnUIThread(()->{adShowing=false;
    if(earned[0])toast("Thanks for supporting Xgram ❤");
    if(player!=null&&!userPaused&&canPlay())player.play();}));
  if(!shown){adShowing=false; toast("Reward ad not ready yet, try again later");
   if(player!=null&&!userPaused&&canPlay())player.play();}}
 private void postMenu(Post p){
  if(getParentActivity()==null)return;
  boolean privacy=XgramAds.isPrivacyOptionsRequired(getParentActivity());
  CharSequence[] items=privacy
   ?new CharSequence[]{"Open channel","Share","Save","Watch reward ad","Report","Ad privacy choices"}
   :new CharSequence[]{"Open channel","Share","Save","Watch reward ad","Report"};
  showDialogPaused(new AlertDialog.Builder(getParentActivity()).setTitle("@"+p.username)
   .setItems(items,(d,w)->{
    if(w==0)openPost(p,false); else if(w==1)share(p); else if(w==2)save(p);
    else if(w==3)rewarded(p); else if(w==4)report(p);
    else openPrivacy();}).create());}
 private void save(Post p){TLRPC.TL_messages_forwardMessages req=new TLRPC.TL_messages_forwardMessages();
  req.from_peer=getMessagesController().getInputPeer(p.did);
  req.to_peer=getMessagesController().getInputPeer(getUserConfig().getClientUserId());
  req.id.add(p.m.id); req.random_id.add(Utilities.random.nextLong());
  getConnectionsManager().sendRequest(req,(res,err)->AndroidUtilities.runOnUIThread(()->toast(err==null?"Saved to Saved Messages":"Save failed")));}
 private void report(Post p){if(getParentActivity()==null)return;
  showDialogPaused(new AlertDialog.Builder(getParentActivity()).setTitle("Report")
  .setMessage("Report this channel/post as spam?").setNegativeButton("Cancel",null)
  .setPositiveButton("Report",(d,w)->{TLRPC.TL_messages_reportSpam req=new TLRPC.TL_messages_reportSpam();
   req.peer=getMessagesController().getInputPeer(p.did);
   getConnectionsManager().sendRequest(req,(res,err)->AndroidUtilities.runOnUIThread(()->toast(err==null?"Reported":"Report failed")));}).create());}
 private void ripple(TextView t){android.util.TypedValue tv=new android.util.TypedValue();
  if(getContext()!=null&&getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,tv,true))
   t.setBackgroundResource(tv.resourceId); t.setClickable(true);}
 private TextView railBtn(Context c,String icon,String label,View.OnClickListener click){
  TextView t=new TextView(c); t.setText(icon+"\n"+label); t.setTextColor(Color.WHITE); t.setTextSize(13);
  t.setGravity(Gravity.CENTER); t.setPadding(AndroidUtilities.dp(10),AndroidUtilities.dp(12),AndroidUtilities.dp(10),AndroidUtilities.dp(12)); t.setMinWidth(AndroidUtilities.dp(64)); t.setMinHeight(AndroidUtilities.dp(64)); ripple(t); t.setShadowLayer(4,0,1,Color.BLACK); t.setOnClickListener(click); return t;}
 private android.graphics.drawable.GradientDrawable rounded(int color,int radiusDp){
  android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
  d.setColor(color); d.setCornerRadius(AndroidUtilities.dp(radiusDp)); return d;}
 private String timeAgo(int date){long diff=System.currentTimeMillis()/1000L-date;
  if(diff<60)return "now"; if(diff<3600)return (diff/60)+"m ago";
  if(diff<86400)return (diff/3600)+"h ago"; if(diff<604800)return (diff/86400)+"d ago";
  return new java.text.SimpleDateFormat("dd MMM",java.util.Locale.US).format(new java.util.Date(date*1000L));}
 private TextView actBtn(Context c,String label,View.OnClickListener click){
  TextView t=new TextView(c); t.setText(label); t.setTextSize(14); t.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)); t.setGravity(Gravity.CENTER);
  t.setPadding(AndroidUtilities.dp(8),AndroidUtilities.dp(14),AndroidUtilities.dp(8),AndroidUtilities.dp(14)); t.setMinHeight(AndroidUtilities.dp(52)); ripple(t); t.setOnClickListener(click); return t;}
 class Holder extends RecyclerView.ViewHolder{TextureView texture; com.google.android.gms.ads.AdView banner; int boundPos=-1; String boundKey=null; Holder(View v){super(v);}}
 class Adapter extends RecyclerView.Adapter<Holder>{
  public int getItemCount(){return posts.size();}
  public void onViewRecycled(Holder holder){
   if(holder.boundKey!=null&&holder.boundKey.equals(playingKey))stopPlayer();
   holder.boundKey=null; holder.boundPos=-1;
   if(holder.banner!=null){holder.banner.destroy(); holder.banner=null;} super.onViewRecycled(holder);}
  public Holder onCreateViewHolder(ViewGroup parent,int vt){
   Context c=parent.getContext(); FrameLayout f=new FrameLayout(c);
   int h=videoOnly()?ViewGroup.LayoutParams.MATCH_PARENT:ViewGroup.LayoutParams.WRAP_CONTENT;
   f.setLayoutParams(new RecyclerView.LayoutParams(-1,h)); return new Holder(f);}
  public void onBindViewHolder(Holder holder,int pos){
   Post p=posts.get(pos);
   holder.boundPos=pos; holder.boundKey=keyOf(p);
   FrameLayout f=(FrameLayout)holder.itemView; f.removeAllViews(); holder.texture=null;
   if(holder.banner!=null){holder.banner.destroy(); holder.banner=null;}
   Context c=f.getContext();
   if(videoOnly())bindReel(f,holder,p,c); else bindFeed(f,holder,p,c,pos);
   if(videoOnly()&&holder.boundKey.equals(playingKey)&&player!=null
       &&holder.texture!=null&&holder.texture!=playingTexture){
    // Rebind replaced the TextureView: reattach the SAME player to the new
    // surface. Playback position is preserved; nothing restarts from 0.
    playing=pos; playingTexture=holder.texture; player.setTextureView(holder.texture);
    if(!userPaused&&canPlay())player.play();}
   else if(videoOnly()&&player==null&&holder.boundKey.equals(savedKey)&&list!=null){
    // Player was released (holder recycled) for this post: recreate it via
    // playVisible, which seeks to savedPosMs. Guards inside stop autoplay
    // while paused/hidden/dialog/ad, and respect userPaused.
    list.post(()->playVisible((LinearLayoutManager)list.getLayoutManager()));}}
  private void bindReel(FrameLayout f,Holder holder,Post p,Context c){
   f.setBackgroundColor(Color.BLACK);
   BackupImageView thumb=new BackupImageView(c); thumb.setRoundRadius(0);
   try{TLRPC.PhotoSize th=FileLoader.getClosestPhotoSizeWithSize(p.m.media.document.thumbs,800);
    if(th!=null)thumb.setImage(ImageLocation.getForDocument(th,p.m.media.document),"800_800",(android.graphics.drawable.Drawable)null,p.m);}catch(Exception ignored){}
   f.addView(thumb,new FrameLayout.LayoutParams(-1,-1));
   holder.texture=new TextureView(c);
   // Fit-center with the video's real aspect ratio: full-screen
   // MATCH_PARENT stretched non-9:16 videos. Black bars instead.
   int vw=0,vh=0;
   try{for(TLRPC.DocumentAttribute a:p.m.media.document.attributes)
    if(a instanceof TLRPC.TL_documentAttributeVideo){vw=a.w;vh=a.h;break;}}catch(Exception ignored){}
   FrameLayout.LayoutParams tp=new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER);
   if(vw>0&&vh>0){int sw=AndroidUtilities.displaySize.x,sh=AndroidUtilities.displaySize.y;
    if((float)sw/sh>(float)vw/vh){tp.height=sh;tp.width=(int)(sh*(float)vw/vh);}
    else{tp.width=sw;tp.height=(int)(sw*(float)vh/vw);}}
   f.addView(holder.texture,tp);
   LinearLayout rail=new LinearLayout(c); rail.setOrientation(LinearLayout.VERTICAL); rail.setGravity(Gravity.CENTER_HORIZONTAL);
   TextView likeB=railBtn(c,"♡","0",null); likeB.setOnClickListener(v->like(p,likeB)); rail.addView(likeB);
   TextView comB=railBtn(c,"💬","0",v->comments(p)); rail.addView(comB);
   TextView shareB=railBtn(c,"↗","0",null); shareB.setOnClickListener(v->share(p,shareB)); rail.addView(shareB);
   refreshCounts(p,likeB,comB,shareB);
   rail.addView(railBtn(c,"🎁","Reward",v->rewarded(p)));
   rail.addView(railBtn(c,"🔖","Save",v->save(p)));
   rail.addView(railBtn(c,"⚑","Report",v->report(p)));
   if(XgramAds.isPrivacyOptionsRequired(c))
    rail.addView(railBtn(c,"🔒","Privacy",v->openPrivacy()));
   FrameLayout.LayoutParams rp=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.BOTTOM); rp.bottomMargin=AndroidUtilities.dp(110); rp.rightMargin=AndroidUtilities.dp(6);
   f.addView(rail,rp);
   LinearLayout bottom=new LinearLayout(c); bottom.setOrientation(LinearLayout.VERTICAL); bottom.setPadding(AndroidUtilities.dp(14),0,AndroidUtilities.dp(80),AndroidUtilities.dp(96));
   TextView name=new TextView(c); name.setText("@"+p.username); name.setTextColor(Color.WHITE); name.setTextSize(17);
   name.setTypeface(AndroidUtilities.bold()); name.setShadowLayer(4,0,1,Color.BLACK); name.setOnClickListener(v->openPost(p,false)); bottom.addView(name);
   if(p.m.message!=null&&!p.m.message.isEmpty()){TextView cap=new TextView(c); cap.setText(p.m.message); cap.setTextColor(Color.WHITE);
    cap.setTextSize(14); cap.setMaxLines(3); cap.setShadowLayer(4,0,1,Color.BLACK); bottom.addView(cap);}
   f.addView(bottom,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
   f.setOnClickListener(v->{if(player!=null&&holder.boundKey!=null
     &&holder.boundKey.equals(playingKey)&&holder.boundKey.equals(keyOf(p))){
     if(userPaused){userPaused=false;player.play();toast("▶");}
     else{userPaused=true;player.pause();toast("⏸");}}});}
  private void bindFeed(FrameLayout f,Holder holder,Post p,Context c,int pos){
   LinearLayout card=new LinearLayout(c); card.setOrientation(LinearLayout.VERTICAL);
   card.setBackground(rounded(Theme.getColor(Theme.key_windowBackgroundWhite),24));
   card.setElevation(AndroidUtilities.dp(3)); card.setClipToOutline(true);
   int m=AndroidUtilities.dp(10); FrameLayout.LayoutParams cp=new FrameLayout.LayoutParams(-1,-2); cp.setMargins(m,m,m,AndroidUtilities.dp(2)); f.addView(card,cp);
   LinearLayout head=new LinearLayout(c); head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
   head.setPadding(AndroidUtilities.dp(14),AndroidUtilities.dp(12),AndroidUtilities.dp(8),AndroidUtilities.dp(8));
   BackupImageView av=new BackupImageView(c); av.setRoundRadius(AndroidUtilities.dp(26));
   AvatarDrawable ad=new AvatarDrawable(); if(p.chat!=null)ad.setInfo(currentAccount,p.chat);
   av.setImage(ImageLocation.getForChat(currentAccount,p.chat,ImageLocation.TYPE_SMALL),"50_50",ad,p.chat);
   FrameLayout avWrap=new FrameLayout(c);
   avWrap.addView(av,new FrameLayout.LayoutParams(AndroidUtilities.dp(52),AndroidUtilities.dp(52)));
   View dot=new View(c); android.graphics.drawable.GradientDrawable dg=new android.graphics.drawable.GradientDrawable();
   dg.setShape(android.graphics.drawable.GradientDrawable.OVAL); dg.setColor(0xFF00C853);
   dg.setStroke(AndroidUtilities.dp(2),Color.WHITE); dot.setBackground(dg);
   FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(AndroidUtilities.dp(14),AndroidUtilities.dp(14),Gravity.END|Gravity.BOTTOM);
   avWrap.addView(dot,dlp);
   head.addView(avWrap,new LinearLayout.LayoutParams(AndroidUtilities.dp(52),AndroidUtilities.dp(52)));
   LinearLayout names=new LinearLayout(c); names.setOrientation(LinearLayout.VERTICAL);
   names.setPadding(AndroidUtilities.dp(12),0,0,0);
   TextView name=new TextView(c); name.setText(p.chat!=null&&p.chat.title!=null?p.chat.title:"@"+p.username);
   name.setTextSize(17); name.setTypeface(AndroidUtilities.bold());
   name.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)); name.setMaxLines(1);
   name.setEllipsize(android.text.TextUtils.TruncateAt.END); names.addView(name);
   TextView user=new TextView(c); user.setText("@"+p.username); user.setTextSize(14);
   user.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)); names.addView(user);
   head.addView(names,new LinearLayout.LayoutParams(0,-2,1));
   TextView time=new TextView(c); time.setText(timeAgo(p.m.date)); time.setTextSize(13);
   time.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)); head.addView(time);
   TextView menu=new TextView(c); menu.setText("\u22ee"); menu.setTextSize(20); menu.setGravity(Gravity.CENTER);
   menu.setMinWidth(AndroidUtilities.dp(44)); menu.setMinHeight(AndroidUtilities.dp(48)); ripple(menu);
   menu.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
   menu.setOnClickListener(v->postMenu(p)); head.addView(menu);
   head.setOnClickListener(v->openPost(p,false)); card.addView(head);
   if(p.m.message!=null&&!p.m.message.isEmpty()){TextView t=new TextView(c); t.setText(p.m.message); t.setTextSize(15);
    t.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
    t.setPadding(AndroidUtilities.dp(14),AndroidUtilities.dp(2),AndroidUtilities.dp(14),AndroidUtilities.dp(8)); card.addView(t);}
   if(p.m.media instanceof TLRPC.TL_messageMediaPhoto&&p.m.media.photo!=null){
    BackupImageView img=new BackupImageView(c); img.setRoundRadius(AndroidUtilities.dp(18));
    try{TLRPC.PhotoSize s=FileLoader.getClosestPhotoSizeWithSize(p.m.media.photo.sizes,800);
     if(s!=null)img.setImage(ImageLocation.getForPhoto(s,p.m.media.photo),"800_800",(android.graphics.drawable.Drawable)null,p.m);}catch(Exception ignored){}
    img.setOnClickListener(v->openPost(p,true));
    LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-1,AndroidUtilities.dp(340));
    ip.setMargins(AndroidUtilities.dp(12),0,AndroidUtilities.dp(12),0); card.addView(img,ip);}
   LinearLayout acts=new LinearLayout(c); acts.setOrientation(LinearLayout.HORIZONTAL); acts.setGravity(Gravity.CENTER_VERTICAL);
   acts.setBackground(rounded(Theme.getColor(Theme.key_windowBackgroundGray),18));
   LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(-1,-2);
   ap.setMargins(AndroidUtilities.dp(12),AndroidUtilities.dp(10),AndroidUtilities.dp(12),AndroidUtilities.dp(12)); acts.setLayoutParams(ap);
   TextView likeB=actBtn(c,"\u2661 0",null); likeB.setOnClickListener(v->like(p,likeB));
   TextView comB=actBtn(c,"💬 0",v->comments(p));
   TextView shareB=actBtn(c,"\u2197 0",null); shareB.setOnClickListener(v->share(p,shareB));
   refreshCounts(p,likeB,comB,shareB);
   acts.addView(likeB,new LinearLayout.LayoutParams(0,-2,1));
   acts.addView(comB,new LinearLayout.LayoutParams(0,-2,1));
   acts.addView(shareB,new LinearLayout.LayoutParams(0,-2,1));
   acts.addView(actBtn(c,"🔖 Save",v->save(p)),new LinearLayout.LayoutParams(0,-2,1.2f));
   acts.addView(actBtn(c,"\u2691 Report",v->report(p)),new LinearLayout.LayoutParams(0,-2,1.3f));
   card.addView(acts);
   if(pos%5==4){holder.banner=XgramAds.createBanner(c);
    if(holder.banner!=null)card.addView(holder.banner,new LinearLayout.LayoutParams(-1,-2));}}
 }
}
