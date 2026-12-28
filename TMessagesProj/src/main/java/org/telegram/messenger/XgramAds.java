package org.telegram.messenger;
import android.app.Activity; import android.content.Context; import android.view.View;
import com.google.android.gms.ads.*;
import com.google.android.gms.ads.interstitial.*;
import com.google.android.gms.ads.rewarded.*;
import com.google.android.ump.*;
/** Xgram AdMob ads. Admin config "ads":false in config.json disables all ads.
    UMP gate: ads SDK init / load / show happen ONLY after consentReady
    (ConsentInformation.canRequestAds() == true). A non-Activity init or a
    second init while the consent flow is pending defers; it never bypasses. */
public class XgramAds {
 public static final String APP_ID="ca-app-pub-4889402534836747~5942543348";
 public static final String INTERSTITIAL_ID="ca-app-pub-4889402534836747/7935328048";
 public static final String BANNER_ID="ca-app-pub-4889402534836747/1927276712";
 public static final String REWARDED_ID="ca-app-pub-4889402534836747/5479508913";
 private static boolean initialized=false, appOpenShown=false, consentReady=false, consentRequested=false;
 private static InterstitialAd interstitial; private static RewardedAd rewarded;
 public static void init(Context ctx){
  if(ctx==null)return;
  // Refresh admin on/off flag (default on). Harmless before consent.
  XgramConfig.fetch(null);
  if(consentReady){startAds(ctx);return;}
  if(!(ctx instanceof Activity))return; // defer: consent needs an Activity
  if(consentRequested)return; // consent flow pending: do NOT start ads
  consentRequested=true;
  final Activity activity=(Activity)ctx;
  try{final ConsentInformation ci=UserMessagingPlatform.getConsentInformation(ctx);
   ci.requestConsentInfoUpdate(activity,new ConsentRequestParameters.Builder().build(),
    ()->UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity,err->{
      consentReady=ci.canRequestAds(); if(consentReady)startAds(activity);}),
    err->{consentReady=ci.canRequestAds(); if(consentReady)startAds(activity);});
  }catch(Throwable e){FileLog.e(e); consentRequested=false; /* allow a later retry, still no bypass */}
 }
 private static void startAds(Context ctx){
  if(initialized||!consentReady)return; initialized=true;
  try{ MobileAds.initialize(ctx.getApplicationContext(),status->{
    if(enabled()){loadInterstitial(ctx.getApplicationContext()); loadRewarded(ctx.getApplicationContext());} });
  }catch(Throwable e){FileLog.e(e);}
 }
 private static boolean enabled(){return XgramConfig.adsEnabled&&consentReady;}
 public static void loadInterstitial(Context ctx){
  if(ctx==null||interstitial!=null)return;
  if(!enabled()){init(ctx);return;} // triggers consent if Activity; loads later via startAds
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
  if(activity==null||activity.isFinishing())return false;
  if(!enabled()){init(activity);return false;}
  if(interstitial==null){loadInterstitial(activity); return false;}
  try{
   final InterstitialAd ad=interstitial; interstitial=null;
   ad.setFullScreenContentCallback(new FullScreenContentCallback(){
    public void onAdDismissedFullScreenContent(){loadInterstitial(activity); if(onDone!=null)onDone.run();}
    public void onAdFailedToShowFullScreenContent(AdError e){loadInterstitial(activity); if(onDone!=null)onDone.run();}});
   ad.show(activity); return true;
  }catch(Throwable e){FileLog.e(e); interstitial=null; return false;}
 }
 /** App-open style interstitial, at most once per process. */
 public static void maybeShowAppOpen(Activity activity){
  if(appOpenShown||activity==null)return;
  // Delay so it never blocks first screen / login. enabled() re-checked at show time.
  AndroidUtilities.runOnUIThread(()->{ if(!appOpenShown&&enabled()&&showInterstitial(activity))appOpenShown=true; },4000);
 }
 public static void loadRewarded(Context ctx){
  if(ctx==null||rewarded!=null)return;
  if(!enabled()){init(ctx);return;}
  try{ RewardedAd.load(ctx,REWARDED_ID,new AdRequest.Builder().build(),
   new RewardedAdLoadCallback(){
    public void onAdLoaded(RewardedAd ad){rewarded=ad;}
    public void onAdFailedToLoad(LoadAdError e){rewarded=null;}});
  }catch(Throwable e){FileLog.e(e);}
 }
 /** Compatible overload: onReward runs ONLY if the reward was earned
     (previously it also ran on dismiss-without-earn). */
 public static boolean showRewarded(Activity activity,Runnable onReward){
  return showRewarded(activity,onReward,null);
 }
 /** onEarned runs only when the reward is earned (ad may still be showing);
     onClosed runs exactly once on dismiss or fail-to-show. Neither runs if
     this returns false (not shown) - caller resumes playback itself then. */
 public static boolean showRewarded(Activity activity,Runnable onEarned,Runnable onClosed){
  if(activity==null||activity.isFinishing())return false;
  if(!enabled()){init(activity);return false;}
  if(rewarded==null){loadRewarded(activity); return false;}
  try{
   final RewardedAd ad=rewarded; rewarded=null;
   final boolean[] closed={false};
   Runnable close=()->{if(closed[0])return;closed[0]=true;loadRewarded(activity);if(onClosed!=null)onClosed.run();};
   ad.setFullScreenContentCallback(new FullScreenContentCallback(){
    public void onAdDismissedFullScreenContent(){close.run();}
    public void onAdFailedToShowFullScreenContent(AdError e){close.run();}});
   ad.show(activity,item->{if(onEarned!=null)onEarned.run();});
   return true;
  }catch(Throwable e){FileLog.e(e); rewarded=null; return false;}
 }
 /** Banner for Feed list; null when ads disabled / consent pending. */
 public static AdView createBanner(Context ctx){
  if(ctx==null)return null;
  if(!enabled()){init(ctx);return null;}
  try{
   AdView v=new AdView(ctx); v.setAdUnitId(BANNER_ID); v.setAdSize(AdSize.BANNER);
   v.loadAd(new AdRequest.Builder().build()); return v;
  }catch(Throwable e){FileLog.e(e); return null;}
 }
}
