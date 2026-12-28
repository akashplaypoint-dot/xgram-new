package org.telegram.ui;
import android.content.Context; import android.os.Bundle; import android.view.View; import android.widget.*;
import org.telegram.messenger.*; import org.telegram.tgnet.TLRPC; import org.telegram.ui.ActionBar.*;
import java.util.List;
/** Reels (video only) / Feed (photo+text) from admin-configured public channels.
 *  Videos stream via Telegram servers (no full download); tap opens channel. */
public abstract class XgramPostsActivity extends BaseFragment {
 protected abstract boolean videoOnly(); protected abstract String title();
 private LinearLayout list;
 @Override public View createView(Context ctx){
  if(actionBar!=null){actionBar.setTitle(title()); actionBar.setBackButtonDrawable(new BackDrawable(false));
  actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){public void onItemClick(int id){if(id==-1)finishFragment();}});}
  ScrollView sv=new ScrollView(ctx); list=new LinearLayout(ctx); list.setOrientation(LinearLayout.VERTICAL); list.setPadding(24,24,24,160); sv.addView(list);
  fragmentView=sv; addText("Loading channels from admin panel...");
  XgramConfig.fetch(this::load); return sv;
 }
 private void addText(String s){if(list==null||getContext()==null)return; TextView t=new TextView(getContext()); t.setText(s); t.setTextSize(16); t.setPadding(0,12,0,12); list.addView(t);}
 private void load(){
  if(list==null)return; list.removeAllViews();
  List<String> chans=videoOnly()?XgramConfig.reels:XgramConfig.feed;
  if(chans.isEmpty()){addText("No channels yet. Add channel links in Xgram Admin Panel."); return;}
  for(String ch:chans) resolve(ch);
 }
 private void resolve(String username){
  TLRPC.TL_contacts_resolveUsername req=new TLRPC.TL_contacts_resolveUsername(); req.username=username;
  getConnectionsManager().sendRequest(req,(res,err)->AndroidUtilities.runOnUIThread(()->{
   if(!(res instanceof TLRPC.TL_contacts_resolvedPeer)){addText("@"+username+" (not found)");return;}
   TLRPC.TL_contacts_resolvedPeer r=(TLRPC.TL_contacts_resolvedPeer)res;
   getMessagesController().putUsers(r.users,false); getMessagesController().putChats(r.chats,false);
   long did=DialogObject.getPeerDialogId(r.peer); history(username,did);
  }));
 }
 private void history(String username,long did){
  TLRPC.TL_messages_getHistory req=new TLRPC.TL_messages_getHistory();
  req.peer=getMessagesController().getInputPeer(did); req.limit=30;
  getConnectionsManager().sendRequest(req,(res,err)->AndroidUtilities.runOnUIThread(()->{
   if(!(res instanceof TLRPC.messages_Messages))return;
   for(TLRPC.Message m:((TLRPC.messages_Messages)res).messages){
    boolean video=m.media instanceof TLRPC.TL_messageMediaDocument && m.media.document!=null && m.media.document.mime_type!=null && m.media.document.mime_type.startsWith("video");
    boolean photo=m.media instanceof TLRPC.TL_messageMediaPhoto;
    if(videoOnly()?!video:(video||(!photo && (m.message==null||m.message.isEmpty())))) continue;
    String txt=(video?"▶ ":"")+"@"+username+"\n"+(m.message==null?"":m.message);
    TextView t=new TextView(getContext()); t.setText(txt); t.setTextSize(16); t.setPadding(16,20,16,20);
    t.setOnClickListener(v->{Bundle a=new Bundle(); if(did<0)a.putLong("chat_id",-did); else a.putLong("user_id",did); presentFragment(new ChatActivity(a));});
    list.addView(t);
   }
  }));
 }
}
