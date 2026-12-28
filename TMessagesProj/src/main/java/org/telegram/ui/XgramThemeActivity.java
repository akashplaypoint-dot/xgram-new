package org.telegram.ui;
import android.content.Context; import android.graphics.Color; import android.graphics.drawable.GradientDrawable;
import android.view.*; import android.widget.*;
import org.telegram.messenger.AndroidUtilities; import org.telegram.ui.ActionBar.*;
import java.util.ArrayList;
/** Xgram Theme: 20 distinct themes, tap to apply. */
public class XgramThemeActivity extends BaseFragment {
 @Override public View createView(Context ctx){
  if(actionBar!=null){actionBar.setTitle("Xgram Theme"); actionBar.setBackButtonDrawable(new BackDrawable(false));
   actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick(){public void onItemClick(int id){if(id==-1)finishFragment();}});}
  ScrollView sv=new ScrollView(ctx); sv.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
  LinearLayout list=new LinearLayout(ctx); list.setOrientation(LinearLayout.VERTICAL);
  list.setPadding(AndroidUtilities.dp(16),AndroidUtilities.dp(12),AndroidUtilities.dp(16),AndroidUtilities.dp(100)); sv.addView(list);
  ArrayList<Theme.ThemeInfo> xs=new ArrayList<>();
  if(Theme.themes!=null)for(Theme.ThemeInfo t:Theme.themes)if(t.name!=null&&t.name.startsWith("Xgram "))xs.add(t);
  xs.sort((a,b)->Integer.compare(a.sortIndex,b.sortIndex));
  for(Theme.ThemeInfo t:xs){
   LinearLayout row=new LinearLayout(ctx); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
   row.setPadding(AndroidUtilities.dp(14),AndroidUtilities.dp(14),AndroidUtilities.dp(14),AndroidUtilities.dp(14));
   View sw=new View(ctx); GradientDrawable g=new GradientDrawable(); g.setShape(GradientDrawable.OVAL);
   int col=0xff00c8ff; try{if(t.themeAccents!=null&&!t.themeAccents.isEmpty())col=t.themeAccents.get(0).accentColor;}catch(Exception ignored){}
   g.setColor(col); sw.setBackground(g);
   row.addView(sw,new LinearLayout.LayoutParams(AndroidUtilities.dp(44),AndroidUtilities.dp(44)));
   TextView name=new TextView(ctx); boolean cur=Theme.getCurrentTheme()==t;
   name.setText(t.name+(cur?"  ✓":"")); name.setTextSize(17); name.setPadding(AndroidUtilities.dp(14),0,0,0);
   name.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
   row.addView(name);
   row.setOnClickListener(v->{Theme.selectedAutoNightType=Theme.AUTO_NIGHT_TYPE_NONE; Theme.saveAutoNightThemeConfig(); Theme.applyTheme(t);
    if(parentLayout!=null)parentLayout.rebuildAllFragmentViews(true,true);
    Toast.makeText(ctx,t.name+" applied",Toast.LENGTH_SHORT).show();});
   list.addView(row);
  }
  if(xs.isEmpty()){TextView e=new TextView(ctx); e.setText("No Xgram themes found");
   e.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)); list.addView(e);}
  fragmentView=sv; return sv;
 }
}
