package org.telegram.messenger;
import android.app.Activity; import android.content.Context; import android.view.View;
import com.google.android.gms.ads.*;
import com.google.android.gms.ads.interstitial.*;
import com.google.android.gms.ads.rewarded.*;
import com.google.android.ump.*;
/** Xgram AdMob ads. Admin config "ads":false in config.json disables all ads. */
public class XgramAds {
 public static final String APP_ID="ca-app-pub-4889402534836747~5942543348";
 public static final String INTERSTITIAL_ID="ca-app-pub-4889402534836747/7935328048";
 public static final String BANNER_ID="ca-app-pub-4889402534836747/1927276712";
 public static final String REWARDED_ID="ca-app-pub-4889402534836747/5479508913";
 private static boolean initialized=false, appOpenShown=false, consentReady=false, consentRequested=false;
 private static InterstitialAd interstitial; private static RewardedAd rewarded;
 public static void init(Context ctx){
  if(ctx==null)return;
  // UMP consent first (EEA etc.); ads load only when consent allows.
  if(ctx instanceof Activity&&!consentReady&&!consentRequested){ consentRequested=true;
   try{ConsentInformation ci=UserMessagingPlatform.getConsentInformation(ctx);
    ci.requestConsentInfoUpdate((Activity)ctx,new ConsentRequestParameters.Builder().build(),
     ()->UserMessagingPlatform.loadAndShowConsentFormIfRequired((Activity)ctx,err->{
       consentReady=ci.canRequestAds(); if(consentReady)startAds(ctx);}),
     err->{consentReady=ci.canRequestAds(); if(consentReady)startAds(ctx);});
    return;
   }catch(Throwable e){FileLog.e(e);}
  }
  if(initialized)return; startAds(ctx);
  // Refresh admin on/off flag (default on).
  XgramConfig.fetch(null);
 }
 private static void startAds(Context ctx){
  if(initialized)return; initialized=true; consentReady=true;
  try{ MobileAds.initialize(ctx.getApplicationContext(),status->{
    loadInterstitial(ctx.getApplicationContext()); loadRewarded(ctx.getApplicationContext()); });
  }catch(Throwable e){FileLog.e(e);}
 }
 private static boolean enabled(){return XgramConfig.adsEnabled&&consentReady;}
 public static void loadInterstitial(Context ctx){
  if(ctx==null||interstitial!=null)return;
  try{ InterstitialAd.load(ctx,INTERSTITIAL_ID,new AdRequest.Builder().build(),
   new InterstitialAdLoadCallback(){
    public void onAdLoaded(InterstitialAd ad){interstitial=ad;}
    public void onAdFailedToLoad(LoadAdError e){interstitial=null;}});
  }catch(Throwable e){FileLog.e(e);}
 }
 /** Show interstitial if loaded+enabled; returns true if shown. Reloads next. */
 public static boolean showInterstitial(Activity activity){return showInterstitial(activity,null);}
 /** onDone runs after dismiss/fail so caller can resume paused video. */
 public static boolean showInterstitial(Activity activity,Runnable onDone){
  if(!enabled()||activity==null||activity.isFinishing())return false;
  init(activity);
  if(interstitial==null){loadInterstitial(activity); return false;}
  try{
   interstitial.setFullScreenContentCallback(new FullScreenContentCallback(){
    public void onAdDismissedFullScreenContent(){interstitial=null; loadInterstitial(activity); if(onDone!=null)onDone.run();}
    public void onAdFailedToShowFullScreenContent(AdError e){interstitial=null; loadInterstitial(activity); if(onDone!=null)onDone.run();}});
   interstitial.show(activity); interstitial=null; return true;
  }catch(Throwable e){FileLog.e(e); interstitial=null; return false;}
 }
 /** App-open style interstitial, at most once per process. */
 public static void maybeShowAppOpen(Activity activity){
  if(appOpenShown||!enabled())return;
  // Delay so it never blocks first screen / login.
  AndroidUtilities.runOnUIThread(()->{ if(showInterstitial(activity))appOpenShown=true; },4000);
 }
 public static void loadRewarded(Context ctx){
  if(ctx==null||rewarded!=null)return;
  try{ RewardedAd.load(ctx,REWARDED_ID,new AdRequest.Builder().build(),
   new RewardedAdLoadCallback(){
    public void onAdLoaded(RewardedAd ad){rewarded=ad;}
    public void onAdFailedToLoad(LoadAdError e){rewarded=null;}});
  }catch(Throwable e){FileLog.e(e);}
 }
 public static boolean showRewarded(Activity activity,Runnable onReward){
  if(!enabled()||activity==null||rewarded==null){if(activity!=null)loadRewarded(activity); return false;}
  try{
   boolean[] rewardedEarned={false};
   rewarded.setFullScreenContentCallback(new FullScreenContentCallback(){
    public void onAdDismissedFullScreenContent(){rewarded=null; loadRewarded(activity); if(onReward!=null&&!rewardedEarned[0])onReward.run();}
    public void onAdFailedToShowFullScreenContent(AdError e){rewarded=null; loadRewarded(activity);}});
   rewarded.show(activity,item->{rewardedEarned[0]=true; if(onReward!=null)onReward.run();}); rewarded=null; return true;
  }catch(Throwable e){FileLog.e(e); rewarded=null; return false;}
 }
 /** Banner for Feed list; null when ads disabled. Caller must destroy on recycle if desired. */
 public static AdView createBanner(Context ctx){
  if(!enabled()||ctx==null)return null;
  try{
   init(ctx);
   AdView v=new AdView(ctx); v.setAdUnitId(BANNER_ID); v.setAdSize(AdSize.BANNER);
   v.loadAd(new AdRequest.Builder().build()); return v;
  }catch(Throwable e){FileLog.e(e); return null;}
 }
}
