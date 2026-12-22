package com.codex.chatgptglyph;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.AudioDeviceInfo;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import com.codex.chatgptglyph.ChatGptVoiceDetector.Mode;

public final class MainActivity extends Activity {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Edition edition;
    GlyphMatrixController controller;
    private LinearLayout body,group,footer;
    private ScrollView scroll;
    private String page,key="";
    String opened="";
    private int bg,ink,muted,panel,tertiary,taps,sample;
    private long lastTap;
    private boolean zh,guideFromSettings,voicePromo,awaitingVoiceSettings;
    private TextView deviceReport,voiceReport,liveTurn;
    private static final int RECORD_REQUEST=32;
    private static final int[] BLANK_MATRIX=new int[25*25];
    private static final String FOLLOW="voice_follow";
    private static final String VOICE_INTRO_SEEN="voice_intro_seen";
    private static final String VOICE_DENIED="voice_permission_denied";
    private static final String VOICE_AUTHORIZED="voice_authorized_before";
    private static final Mode[] MODES={Mode.VOICE,Mode.REMOTE_WORKING,Mode.REMOTE_NEEDS_INPUT,Mode.REMOTE_READY_REVIEW};
    private static final String PROJECT="https://github.com/keanu-one9ram/codex-pal";
    private final Runnable poll=new Runnable(){
        public void run(){refresh();handler.postDelayed(this,350);}
    };
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        zh=getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh");
        prefs=getSharedPreferences("status",MODE_PRIVATE);
        // Distinguish a legacy install from a first run interrupted by a system settings trip.
        boolean onboarded=prefs.getBoolean("onboarded",prefs.contains("feature_enabled")||access());
        if(!prefs.contains("onboarded"))prefs.edit().putBoolean("onboarded",onboarded).apply();
        controller=GlyphMatrixController.get(this);
        edition=new Edition(this);
        page=onboarded||isLoginReturn(getIntent())?"home":"welcome";
        voicePromo=onboarded&&!prefs.getBoolean(VOICE_INTRO_SEEN,false)&&!prefs.contains(FOLLOW);
        if(state!=null){
            page=state.getString("page",page);
            guideFromSettings=state.getBoolean("guideFromSettings");
            awaitingVoiceSettings=state.getBoolean("awaitingVoiceSettings");
            voicePromo=state.getBoolean("voicePromo",voicePromo);
            opened=state.getString("opened","");
        }
        boolean dark=getResources().getConfiguration().isNightModeActive();
        int mode=(dark?1:0)+(prefs.getBoolean("dynamic_palette",false)?2:0);
        bg=getResources().getIntArray(R.array.surface)[mode];
        ink=getResources().getIntArray(R.array.primary)[mode];
        muted=getResources().getIntArray(R.array.muted)[mode];
        panel=getResources().getIntArray(R.array.panel)[mode];
        tertiary=getResources().getIntArray(R.array.tertiary)[mode];
        getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        LinearLayout root=column();
        scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        // Keep the footer outside the viewport. Both areas share the same safe bounds.
        footer=column();
        footer.setPadding(dp(12),dp(12),dp(12),dp(24));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(footer,-1,-2);
        root.setOnApplyWindowInsetsListener((v,in)->{
            Insets i=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(i.left,i.top,i.right,i.bottom);return in;
        });
        setContentView(root);
        int bars=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(dark?0:bars,bars);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
    }
    private boolean isLoginReturn(Intent intent){
        Uri uri=intent.getData();
        return Intent.ACTION_VIEW.equals(intent.getAction())&&uri!=null
                &&"chatgptglyph".equals(uri.getScheme())&&"login-complete".equals(uri.getHost());
    }
    @Override protected void onSaveInstanceState(Bundle b){
        b.putString("page",page);b.putString("opened",opened);
        b.putBoolean("guideFromSettings",guideFromSettings);
        b.putBoolean("awaitingVoiceSettings",awaitingVoiceSettings);
        b.putBoolean("voicePromo",voicePromo);
        super.onSaveInstanceState(b);
    }
    @Override protected void onResume(){
        super.onResume();edition.visible(true);controller.retryTextRotation();
        // A grant made independently in system settings is not consent to enable this feature.
        if(awaitingVoiceSettings){
            awaitingVoiceSettings=false;
            if(voicePage()&&micGranted())acceptVoice();
        }
        handler.post(poll);
    }
    @Override protected void onPause(){handler.removeCallbacks(poll);edition.visible(false);super.onPause();}
    private boolean access(){return getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(
            new ComponentName(this,ChatGptNotificationListenerV2.class));}
    private boolean assist(){
        String enabled=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName service=new ComponentName(this,ChatGptAccessibilityService.class);
        if(enabled!=null)for(String s:enabled.split(":"))if(service.equals(ComponentName.unflattenFromString(s)))return true;
        return false;
    }
    private boolean on(String k){return prefs.getBoolean(k,true);}
    private boolean dev(){return prefs.getBoolean("developer",false);}
    private long countdown(){return Math.max(0,(controller.testUntilElapsed-SystemClock.elapsedRealtime()+999)/1000);}
    private void refresh(){
        if(page.equals("login")&&edition.signedIn()){finishSetup();return;}
        boolean granted=micGranted();
        if(prefs.getBoolean(FOLLOW,false)&&!granted)setFollow(false);
        String next=page+on("always_respond")+on("text_auto_rotate")+dev()+access()+assist()+on("feature_enabled")
            +controller.previewMode+controller.isGeminiVoice()+controller.isGeminiPanel()+edition.state()+countdown()+sample+prefs.getBoolean("toy_selected",false)
            +prefs.getBoolean("glyph_registered",false)+prefs.getString("display_route","OFF")
            +voicePromo+prefs.getBoolean(FOLLOW,false)+granted+prefs.getBoolean(VOICE_DENIED,false);
        if(page.equals("settings"))next+=followIssue();
        // A turn change updates the caption without recreating the animation or resetting focus.
        if(liveTurn!=null)updateReport(liveTurn,turnCaption());
        if(page.equals("dev")&&deviceReport!=null&&voiceReport!=null){
            updateReport(deviceReport,diagnostics());
            updateReport(voiceReport,voiceDiagnostics(true));
        }
        if(next.equals(key))return;
        key=next;
        int y=scroll.getScrollY();
        footer.removeAllViews();
        deviceReport=null;voiceReport=null;liveTurn=null;
        body=column();group=null;
        switch(page){
            case "home": home();break;
            case "settings": settings();break;
            case "voiceStyle":case "patternStyle":stylePicker(false);break;
            case "geminiStyle":case "patternGeminiStyle":stylePicker(true);break;
            case "about": about();break;
            case "patterns": header(t("状态图案","Patterns"));patterns(false);break;
            case "dev": developer();break;
            case "login": header(t("登录 ChatGPT","Sign in with ChatGPT"));edition.render(this,page);
                plain(t("稍后登录","Maybe later"),this::finishSetup);break;
            case "account": header(t("账号","Account"));edition.render(this,page);break;
            case "simulate": simulate();break;
            case "voice":case "voiceHome":case "voiceSettings":voiceSetup();break;
            default: onboarding();
        }
        boolean hasActions=footer.getChildCount()>0;
        footer.setVisibility(hasActions?View.VISIBLE:View.GONE);
        body.setPadding(dp(12),dp(10),dp(12),dp(hasActions?12:28));
        scroll.removeAllViews();scroll.addView(body);scroll.post(()->scroll.scrollTo(0,y));
    }
    void go(String dest){
        if(page.equals("home")&&voicePromo)voicePromo=false;
        taps=0;page=dest;key="";scroll.scrollTo(0,0);refresh();
    }
    private void back(){
        switch(page){
            case "home":finish();return;
            case "welcome":if(guideFromSettings)go("settings");else finish();return;
            case "login":edition.cancelPending();go("optional");return;
            case "optional":go("voice");return;
            case "voice":go("toy");return;
            case "voiceHome":go("home");return;
            case "voiceSettings":go("settings");return;
            case "patternStyle":case "patternGeminiStyle":go("patterns");return;
            case "toy":go("permission");return;
            case "permission":go("welcome");return;
            case "settings":go("home");return;
            case "simulate":go("dev");return;
            default:go("settings");
        }
    }
    String t(String cn,String en){return zh?cn:en;}
    private boolean launch(Intent i){
        try{startActivity(i);return true;}catch(ActivityNotFoundException|SecurityException e){toast(t("未找到可用应用","No compatible app found"));return false;}
    }
    void web(String url){launch(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
    void copy(String value,boolean sensitive){
        ClipData data=ClipData.newPlainText("AgentPal",value);
        PersistableBundle options=new PersistableBundle();options.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,sensitive);
        data.getDescription().setExtras(options);getSystemService(ClipboardManager.class).setPrimaryClip(data);
    }
    void confirm(String title,Runnable ok){
        new AlertDialog.Builder(this).setTitle(title).setNegativeButton(android.R.string.cancel,null)
          .setPositiveButton(android.R.string.ok,(d,w)->ok.run()).show();
    }
    private void toast(String v){Toast.makeText(this,v,Toast.LENGTH_SHORT).show();}
    private void requestAccess(){launch(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));}
    private String toyAction(){return t("前往 Glyph Toys","Open Glyph Toys");}
    private void openToys(){
        // Nothing's manager edits the active queue. Only a live Toy bind confirms selection.
        Intent manager=new Intent().setClassName("com.nothing.thirdparty",
                "com.nothing.thirdparty.matrix.toys.manager.ToysManagerActivity");
        Intent glyph=new Intent("android.settings.ACTION_GLYPHS_SETTINGS").setPackage("com.nothing.glyph");
        for(Intent target:new Intent[]{manager,glyph,new Intent(Settings.ACTION_SETTINGS)}){
            try{startActivity(target);return;}
            catch(ActivityNotFoundException|SecurityException unavailable){ /* Older OS or restricted settings. */ }
        }
        toast(t("请在系统设置中打开 Glyph Toys","Open Glyph Toys in system settings"));
    }
    private void finishSetup(){
        if(page.equals("login"))edition.cancelPending();
        guideFromSettings=false;
        prefs.edit().putBoolean("onboarded",true).putBoolean(VOICE_INTRO_SEEN,true).apply();
        go("home");
    }
    private String followName(){return t("语音跟随","Voice Follow");}
    private String voiceTitle(boolean gemini){return gemini?t("Gemini 语音","Gemini voice"):t("ChatGPT 语音","ChatGPT Voice");}
    private String styleName(VoiceStyle style){
        return switch(style){
            case FACE -> t("表情脸","Face");
            case BALL -> t("弹力球","Bouncing ball");
            case CLOUD -> t("云海","Cloud");
            case HALO -> t("光晕","Halo");
        };
    }
    private String followDescription(){
        return t("检测到助手说话时，图案随之变化","Change the pattern when the assistant speaks");
    }
    private boolean liveVoiceFor(boolean gemini){
        return controller.previewMode==Mode.VOICE&&countdown()==0&&controller.isGeminiVoice()==gemini;
    }
    private void stylePicker(boolean gemini){
        header(voiceTitle(gemini));
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,0,1));
        Dots preview=hero(Mode.VOICE,null,gemini);
        if(liveVoiceFor(gemini))liveTurn=center(turnCaption(),14,muted);
        else center(t("模拟语音跟随效果","Simulated Voice Follow"),14,muted);
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,dp(24),2));
        LinearLayout[] options=new LinearLayout[VoiceStyle.values().length];
        for(VoiceStyle style:VoiceStyle.values()){
            String title=styleName(style);
            String detail=switch(style){
                case FACE -> t("说话时动嘴，聆听时偶尔眨眼","Talks along and blinks while listening");
                case BALL -> t("说话时加速，聆听时放慢","Speeds up during replies, slows while listening");
                case CLOUD -> t("说话时云层起伏，背屏以明暗呈现","Clouds rise with speech. Monochrome on the Matrix.");
                case HALO -> gemini
                        ?geminiMotionDescription()
                        :t("蓝白光带向右流动，发声时跳动。背屏以明暗呈现","Light flows to the right and bounces with speech. Monochrome on the Matrix.");
            };
            LinearLayout line=row(title,detail,"",()->{
                if(controller.voiceStyle(gemini)==style)return;
                controller.setVoiceStyle(gemini,style);
                for(LinearLayout option:options)option.setSelected(option==options[style.ordinal()]);
                preview.invalidate();
            });
            options[style.ordinal()]=line;
            line.setContentDescription(title+" · "+detail);
            line.setAccessibilityDelegate(new View.AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(host,info);
                    info.setClassName(RadioButton.class.getName());
                    info.setCheckable(true);info.setChecked(host.isSelected());
                }
            });
            LinearLayout.LayoutParams thumb=new LinearLayout.LayoutParams(dp(52),dp(52));
            thumb.rightMargin=dp(12);
            line.addView(new Dots(Mode.NONE,style.demo(size(),0,gemini),style,gemini),0,thumb);
            View mark=new View(this){
                final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas canvas){
                    float cx=getWidth()/2f,cy=getHeight()/2f;
                    pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(dp(2));
                    pen.setColor(isSelected()?ink:muted);
                    canvas.drawCircle(cx,cy,dp(9),pen);
                    if(isSelected()){
                        pen.setStyle(Paint.Style.FILL);canvas.drawCircle(cx,cy,dp(5),pen);
                    }
                }
            };
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(24),dp(24));lp.leftMargin=dp(12);
            line.addView(mark,lp);
            line.setSelected(controller.voiceStyle(gemini)==style);
        }
        if(gemini) {
            note(t("普通语音需要「前台语音检测」。开启「语音跟随」后，光晕会随语音状态变化。等待回答的时间根据聆听结束来推测。",
                    "The regular panel needs foreground detection. Voice Follow makes Halo react to Gemini. The wait for a reply is inferred when listening ends."));
            if(!assist())action(t("开启前台语音检测","Enable foreground detection"),this::openVoiceDetection);
            else if(!following())action(t("开启语音跟随","Enable Voice Follow"),()->go("voiceSettings"));
        } else if(!following())note(t("开启「语音跟随」，让图案随助手的声音变化。",
                "Turn on Voice Follow to make the pattern react to the assistant’s voice."));
    }
    private void openVoiceDetection(){launch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
    private boolean voicePage(){return page.equals("voice")||page.equals("voiceHome")||page.equals("voiceSettings");}
    private boolean micGranted(){
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    private boolean following(){return prefs.getBoolean(FOLLOW,false)&&micGranted();}
    private boolean needsAppSettings(){
        return !micGranted()&&prefs.getBoolean(VOICE_DENIED,false)
                &&!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
    }
    private void setFollow(boolean enabled){
        // Unlike the other settings, committing this switch requires a successful opt-in.
        boolean allowed=enabled&&micGranted();
        SharedPreferences.Editor edit=prefs.edit().putBoolean(VOICE_DENIED,false).putBoolean(VOICE_INTRO_SEEN,true);
        if(allowed)edit.putBoolean(VOICE_AUTHORIZED,true);
        edit.apply();
        controller.setVoiceFollow(allowed);
    }
    private void nextAfterVoice(){
        go(page.equals("voice")?"optional":page.equals("voiceHome")?"home":"settings");
    }
    private void acceptVoice(){
        setFollow(true);
        if(!following()){key="";refresh();return;}
        toast(access()?t("已开启语音跟随","Voice Follow is on")
                :t("开启通知使用权后，语音跟随即可生效","Enable notification access to use Voice Follow"));
        nextAfterVoice();
    }
    private void enableVoice(){
        if(micGranted()){acceptVoice();return;}
        if(needsAppSettings()){
            awaitingVoiceSettings=launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package",getPackageName(),null)));
        }else{
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},RECORD_REQUEST);
        }
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] results){
        super.onRequestPermissionsResult(requestCode,permissions,results);
        if(requestCode!=RECORD_REQUEST||!voicePage())return;
        if(results.length==1&&results[0]==PackageManager.PERMISSION_GRANTED&&micGranted()){
            acceptVoice();
            return;
        }
        if(results.length>0)prefs.edit().putBoolean(VOICE_DENIED,true).apply();
        key="";refresh();
    }
    private String voicePrivacy(){
        return t("优先使用应用提供的发声状态。状态不明时，检测播放音量需要麦克风权限。AgentPal 不采集麦克风声音，不录音，也不上传音频。",
                "Voice Follow checks the app’s speech status first. Android requires microphone permission for the fallback volume check. AgentPal never uses the mic, records or uploads audio.");
    }
    private String voiceApp(){return controller.isGeminiPanel()?"Gemini":controller.isGeminiVoice()?"Gemini Live":"ChatGPT";}
    private String stageLabel(GeminiStage stage){
        return switch(stage){
            case IDLE -> t("待机","Standby");
            case LISTENING -> t("正在聆听","Listening");
            case THINKING -> t("等待回答（推测）","Waiting for a reply (estimated)");
            case ANSWERING -> t("正在回答","Answering");
        };
    }
    private String turnCaption(){
        String prefix=voiceApp()+" · ";
        if(controller.usesGeminiHalo()&&following())return prefix+stageLabel(controller.geminiStage());
        if(controller.isGeminiPanel())return t("Gemini 语音面板已打开","Gemini voice panel open");
        if(!following())return prefix+t("语音跟随已关闭","Voice Follow is off");
        return prefix+switch(controller.voiceTurn()){
            case SPEAKING -> t("正在说话","Speaking");
            case SILENT -> t("暂未发声","Quiet");
            case UNKNOWN -> {
                String issue=followIssue();
                yield issue.isEmpty()?t("暂时无法判断是否发声","Speech status unknown"):issue;
            }
        };
    }
    private String followIssue(){
        if(!following())return "";
        if(controller.usesGeminiHalo())return "";
        if(!access())return t("开启通知使用权后生效","Enable notification access to start");
        if(controller.voiceTurn()!=VoiceTempo.State.UNKNOWN)return "";
        return switch(controller.voiceAudioStatus()){
            case UNAVAILABLE -> t("暂时无法读取当前设备的播放音量","Playback level unavailable on this output");
            case INTERFERENCE -> t("有其他声音播放，暂时无法判断通话状态","Other audio detected. Voice Follow is paused.");
            case NO_SIGNAL -> t("暂未收到发声信号","No speech signal available");
            default -> "";
        };
    }
    private String geminiMotionDescription(){
        return t("聆听时光团反色，思考时缓慢收放。回答时分成几段起伏，结束后重新聚拢。",
                "The orb inverts while listening and pulses slowly while thinking. It splits into pulsing bars during replies, then merges back together.");
    }
    private void voiceSetup(){
        boolean guide=page.equals("voice"),enabled=following(),blocked=needsAppSettings();
        header(followName());
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,0,1));
        hero(Mode.VOICE,null);
        center(voiceApp()+t(" · 模拟预览"," · Simulated preview"),14,muted);
        VoiceStyle style=controller.voiceStyle();
        center(enabled?t("已开启语音跟随","Voice Follow is on"):switch(style){
            case FACE -> t("让小脸开口说话","Let the face talk");
            case BALL -> t("让球跟着声音跳动","Let the ball follow the voice");
            case CLOUD -> t("让云海随声音起伏","Let clouds move with the voice");
            case HALO -> t("让光晕随声音跳动","Let the halo bounce with speech");
        },26,ink);
        center(switch(style){
            case FACE -> t("检测到助手说话时，小脸跟着动嘴。安静时，它会闭上嘴，偶尔眨眨眼。","The face moves its mouth when speech is detected. Between replies, it closes its mouth and blinks now and then.");
            case BALL -> t("检测到助手说话时，弹力球加速跳动。安静时，它会慢下来。","The ball speeds up when speech is detected and slows down between replies.");
            case CLOUD -> t("检测到助手说话时，云层像波浪一样起伏。安静时，云朵缓缓飘过。","The clouds rise and fall when speech is detected and drift gently between replies.");
            case HALO -> controller.usesGeminiHalo()?geminiMotionDescription():t("底部的光带从左向右流动。检测到助手说话时，光带上下跳动，预览里会出现更多颜色。","Light flows from left to right across the bottom. When speech is detected, it bounces and more colors appear in the preview.");
        },16,muted);
        center(voicePrivacy(),14,muted);
        if(blocked)center(t("前往系统设置，在「权限」中允许使用麦克风。","Open app settings and allow Microphone under Permissions."),14,ink);
        else if(!enabled&&!micGranted()&&prefs.getBoolean(VOICE_DENIED,false))
            center(switch(style){
                case FACE -> t("未授权时，小脸仍会眨眼，嘴巴保持闭合。","Without permission, the face still blinks but keeps its mouth closed.");
                case BALL -> t("未授权时，弹力球保持原速。","Without permission, the ball keeps its usual speed.");
                case CLOUD -> t("未授权时，云朵只会缓缓飘动。","Without permission, clouds drift gently throughout the call.");
                case HALO -> controller.usesGeminiHalo()?t("未授权时，光团边缘仍会缓慢流动。","Without permission, the edge of the orb still drifts slowly."):t("未授权时，光带仍会缓缓向右流动。","Without permission, light still drifts to the right.");
            },14,ink);
        else if(!access())center(t("ChatGPT 和 Gemini Live 通话还需要通知使用权。","ChatGPT and Gemini Live calls also need notification access."),14,ink);
        else center(t("Gemini 光晕会参考系统语音识别和播放状态。信号不明确时保持流动。","Gemini Halo uses system speech recognition and playback indicators. It keeps drifting when signals are unclear."),14,muted);
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,dp(16),2));
        if(enabled){
            action(t("继续","Continue"),this::nextAfterVoice);
        }else{
            action(blocked?t("前往系统设置","Open app settings"):t("开启语音跟随","Enable Voice Follow"),this::enableVoice);
            plain(guide?t("稍后设置","Set up later"):t("暂不开启","Not now"),this::nextAfterVoice);
        }
    }
    private void onboarding(){
        if(page.equals("optional")){
            header("AgentPal");
            body.addView(new Space(this),new LinearLayout.LayoutParams(-1,0,1));
            hero(Mode.NONE,QuotaFrames.render(size(),edition.read(),System.currentTimeMillis()));
            if(edition.signedIn()){
                center(t("已登录 ChatGPT","Signed in to ChatGPT"),26,ink);
                boolean ready=QuotaFrames.displayedWindow(edition.read(),System.currentTimeMillis())>=0;
                center(!ready?t("配额暂不可用，可在账号设置中刷新。","Allowance unavailable. Refresh it in account settings."):
                        prefs.getBoolean("toy_selected",false)?t("待机时，背屏显示剩余配额和重置天数。","Your Matrix shows remaining allowance and days until reset when idle."):
                        t("选中 AgentPal 后，背屏会在待机时显示配额。","Select AgentPal in Glyph Toys to see your allowance when idle."),16,muted);
                body.addView(new Space(this),new LinearLayout.LayoutParams(-1,dp(22),2));
                action(t("完成","Done"),this::finishSetup);
                return;
            }
            center(t("待机时查看配额","Check your allowance at a glance"),26,ink);
            center(t("登录并选中 AgentPal 后，背屏会显示剩余配额和重置天数。跳过登录也能查看语音和任务状态。","Sign in and select AgentPal in Glyph Toys to see your allowance and days until reset. Voice and task patterns work without signing in."),16,muted);
            center(t("凭据仅加密保存在本机，配额直接向 OpenAI 查询。","Credentials are encrypted on this device. Usage is fetched directly from OpenAI."),14,muted);
            body.addView(new Space(this),new LinearLayout.LayoutParams(-1,dp(22),2));
            if(edition.available()){
                action(t("登录 ChatGPT","Sign in with ChatGPT"),()->{edition.signIn();go("login");});
                plain(t("稍后登录","Maybe later"),this::finishSetup);
            }else{
                center(t("当前未配置登录服务","Sign-in unavailable"),14,muted);
                action(t("完成","Done"),this::finishSetup);
            }
            return;
        }
        boolean first=page.equals("welcome"),permission=page.equals("permission");
        boolean granted=permission&&access();
        boolean selected=prefs.getBoolean("toy_selected",false);
        header(first?"AgentPal":permission?t("通知使用权","Notification access"):t("选择玩具","Select the Toy"));
        // Fill the safe viewport, allowing the guide to scroll when text expands.
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,0,1));
        hero(first?Mode.REMOTE_WORKING:permission?Mode.REMOTE_NEEDS_INPUT:Mode.REMOTE_READY_REVIEW,null);
        center(first?t("在背屏查看状态","See activity on Glyph Matrix"):permission?
                (granted?t("通知使用权已开启","Notification access is on"):t("让状态自动更新","Stay in sync")):
                (selected?t("已选中 AgentPal","AgentPal is selected"):"Glyph Toys"),26,ink);
        center(first?t("在手机背面查看 ChatGPT 语音、Gemini Live 和 Codex 任务状态。","See ChatGPT Voice, Gemini Live and Codex task activity on the back of your phone."):
          permission?t("通过 ChatGPT 和 Google 应用的实时通知识别通话和任务状态。通知只在本机处理。","AgentPal detects calls and tasks using live notifications from ChatGPT and the Google app. Notifications stay on this device."):
          selected?t("可以继续，或前往 Glyph Toys 调整选择。","Continue or change your selection in Glyph Toys."):
          t("在系统设置中打开 Glyph Toys，添加并选中 %1$s。","Open Glyph Toys in Settings, then add and select %1$s.").replace("%1$s",getString(R.string.glyph_toy_name)),16,muted);
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,dp(22),2));
        String next=t("继续","Continue");
        if(first)action(t("设置 AgentPal","Set up AgentPal"),()->go("permission"));
        else if(permission){
            if(granted){
                action(next,()->go("toy"));
                plain(t("查看通知使用权","Review notification access"),this::requestAccess);
            }else{
                action(t("前往授权","Open notification access"),this::requestAccess);
                plain(t("稍后设置","Set up later"),()->go("toy"));
            }
        }else if(selected){
            action(next,()->go("voice"));
            plain(toyAction(),this::openToys);
        }else{
            action(toyAction(),this::openToys);
            plain(next,()->go("voice"));
        }
    }
    private String name(Mode m){
        switch(m){
            case VOICE:return controller.isGeminiPanel()?voiceTitle(true):t("语音通话","Voice");
            case REMOTE_WORKING:return t("正在工作","Working");
            case REMOTE_NEEDS_INPUT:return t("等待回答","Needs input");
            case REMOTE_READY_REVIEW:return t("可以查看","Ready");
            default:return t("待机","Standby");
        }
    }
    private String description(Mode m){
        switch(m){
            case VOICE:return t("语音通话进行中","A voice session is active");
            case REMOTE_WORKING:return t("Codex 正在执行任务","Codex is working on a task");
            case REMOTE_NEEDS_INPUT:return t("Codex 需要你回答才能继续","Codex needs your reply to continue");
            case REMOTE_READY_REVIEW:return t("任务已完成，等待你查看","A task is ready for review");
            default:return t("有新活动时，点阵会自动亮起","The Matrix lights up when activity starts");
        }
    }
    private void showVoiceIntro(){
        // Show only once after an upgrade. The two actions have separate touch and TalkBack targets.
        prefs.edit().putBoolean(VOICE_INTRO_SEEN,true).apply();
        space(12);
        LinearLayout card=new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);card.setBackground(shape(panel,16,16));
        LinearLayout text=column();
        text.setPadding(dp(16),dp(14),dp(8),dp(14));
        text.addView(label(t("试试语音跟随","Try Voice Follow"),18,ink));
        TextView message=label(followDescription(),14,muted);
        message.setPadding(0,dp(4),0,0);text.addView(message);
        click(text,()->go("voiceHome"),shape(panel,16,16));
        card.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        TextView close=label("×",24,muted);
        close.setGravity(Gravity.CENTER);close.setContentDescription(t("关闭语音跟随介绍","Dismiss Voice Follow introduction"));
        click(close,()->{voicePromo=false;refresh();},shape(panel,24,24));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(48),dp(48));lp.rightMargin=dp(4);
        card.addView(close,lp);body.addView(card,-1,-2);
    }
    private void home(){
        header("AgentPal");
        boolean enabled=on("feature_enabled");
        Mode m=enabled?controller.previewMode:Mode.NONE;
        boolean selected=prefs.getBoolean("toy_selected",false);
        boolean quota=edition.signedIn()&&enabled&&m==Mode.NONE;
        boolean live=!prefs.getString("display_route","OFF").equals("OFF")&&prefs.getBoolean("glyph_registered",false);
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,0,1));
        hero(m,quota?QuotaFrames.render(size(),edition.read(),System.currentTimeMillis()):null);
        center(!enabled?t("已关闭","Off"):quota?t("剩余配额","Allowance"):name(m),28,ink);
        if(m==Mode.VOICE&&live&&countdown()==0)liveTurn=center(turnCaption(),14,muted);
        else center(!enabled?t("背屏显示已暂停","Matrix display paused"):countdown()>0?t("测试中 · ","Testing · ")+countdown()+" s":
            quota&&!selected?t("仅预览 · 选中 AgentPal 后背屏才会显示配额","Preview only · Select AgentPal in Glyph Toys"):
            !live&&(m!=Mode.NONE||quota)?t("仅屏幕预览","On-screen preview only"):
            quota?t("剩余百分比与重置天数","Remaining percentage and days to reset"):
            m==Mode.NONE&&edition.available()?t("在设置中登录 ChatGPT 即可显示配额","Sign in to ChatGPT in Settings to see your allowance"):
            m==Mode.NONE&&(!on("always_respond")||!access())?t("背屏未点亮","Matrix is off"):description(m),14,muted);
        space(24);
        edition.render(this,page);
        if(voicePromo)showVoiceIntro();
        boolean needsAccess=enabled&&!access();
        boolean needsToy=enabled&&!selected;
        if(needsAccess) center(t("开启通知使用权，在本机识别通话和任务状态。","Allow notification access to detect calls and tasks on this phone."),14,muted);
        body.addView(new Space(this),new LinearLayout.LayoutParams(-1,0,2));
        group=column();
        footer.addView(group,-1,-2);
        toggle("Glyph Matrix","","feature_enabled",controller::setFeatureEnabled);
        group=null;
        String grant=t("开启通知使用权","Enable notification access");
        if(needsAccess&&needsToy){
            if(edition.signedIn()){action(toyAction(),this::openToys);plain(grant,this::requestAccess);}
            else{action(grant,this::requestAccess);plain(toyAction(),this::openToys);}
        }else if(needsAccess)action(grant,this::requestAccess);
        else if(needsToy)action(toyAction(),this::openToys);

    }
    private void settings(){
        header(t("设置","Settings"));
        group(t("显示","Display"));
        toggle(t("始终响应活动状态","Always show activity"),t("未选中此玩具时也显示活动图案","Show activity even when another Toy is selected"),"always_respond",controller::setAlwaysRespond);
        link(t("ChatGPT 语音样式","ChatGPT voice style"),styleName(controller.voiceStyle(false)),()->go("voiceStyle"));
        link(t("Gemini 语音样式","Gemini voice style"),styleName(controller.voiceStyle(true)),()->go("geminiStyle"));
        String issue=followIssue();
        String followInfo=issue.isEmpty()?followDescription():issue;
        if(needsAppSettings())followInfo=t("需要在系统设置中允许麦克风权限","Allow microphone access in app settings");
        else if(!micGranted()&&prefs.getBoolean(VOICE_AUTHORIZED,false))
            followInfo=t("麦克风权限已失效，点按可重新授权","Microphone permission expired. Tap to allow access again.");
        switchRow(followName(),followInfo,following(),()->{
            if(following()){setFollow(false);refresh();}
            else if(micGranted()&&prefs.getBoolean(VOICE_AUTHORIZED,false)){setFollow(true);refresh();}
            else go("voiceSettings");
        });
        link("Glyph Toys",t("添加或选择 AgentPal","Add or select AgentPal"),this::openToys);
        link(t("状态图案","Patterns"),t("预览语音和任务图案","Preview voice and task patterns"),()->go("patterns"));
        edition.render(this,page);
        group(t("权限","Permissions"));
        link(t("通知使用权","Notification access"),flag(access()),this::requestAccess);
        link(t("前台语音检测","Foreground voice detection"),flag(assist())+t(" · 识别 Gemini 语音面板和 ChatGPT 语音控件"," · Gemini voice panel and ChatGPT voice controls"),this::openVoiceDetection);
        group(t("更多","More"));
        link(t("使用指南","Setup guide"),"",()->{guideFromSettings=true;go("welcome");});
        link(t("关于","About"),"",()->go("about"));
        if(dev())link(t("开发者模式","Developer mode"),"",()->go("dev"));
    }
    private void about(){
        header(t("关于","About"));
        group("AgentPal");
        row(t("版本","Version"),"",BuildConfig.VERSION_NAME,()->{
            long now=SystemClock.elapsedRealtime();
            if(now-lastTap>1800)taps=0;lastTap=now;
            if(++taps==5){
                prefs.edit().putBoolean("developer",true).apply();toast(t("已开启开发者模式","Developer mode enabled"));go("settings");
            }
        });
        link("GitHub","keanu-one9ram/codex-pal",()->web(PROJECT));
        group(t("隐私","Privacy"));
        note(t("在本机识别 ChatGPT 实时通知和 Gemini Live 通话通知。可选的前台语音检测检查 ChatGPT 语音控件，以及 Google 或 Gemini 应用中的语音面板标识。不保存或上传通知正文和窗口文字。","Live ChatGPT and Gemini Live notifications are processed locally. Optional foreground detection checks ChatGPT voice controls and Gemini panel identifiers in the Google and Gemini apps. Notification bodies and window text are never saved or uploaded."));
        note(t("语音跟随仅在通话或显示 Gemini 语音面板时生效。光晕参考匿名的语音识别和播放状态，不保存音频或音量记录。可在「设置 → 显示」中关闭。","Voice Follow runs during calls or while the Gemini panel is visible. Halo uses anonymous recognition and playback indicators. No audio or volume history is saved. Turn it off in Settings → Display."));
        note(voicePrivacy());
        note(t("登录后直接向 OpenAI 查询配额。退出时清除本机账号信息。","When signed in, usage is fetched from OpenAI. Signing out clears local account data."));
        group(t("第三方声明","Third-party notices"));
        note(t("独立社区项目，与 OpenAI、Google 和 Nothing 无隶属关系。相关商标归各自权利人所有。","Independent community project. Not affiliated with OpenAI, Google or Nothing. Trademarks belong to their respective owners."));
        link("Glyph Matrix SDK","Nothing Technology Limited",()->web("https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit/blob/main/LICENSE.md"));
    }
    private void patterns(boolean test){
        for(Mode m:MODES){
            if(!test&&m==Mode.VOICE){
                voicePattern(false);
                voicePattern(true);
                continue;
            }
            LinearLayout line=row(m==Mode.VOICE?voiceTitle(false):name(m),test?t("点按测试 10 秒","Tap to test for 10 seconds"):description(m),"",test?()->{
                if(!on("feature_enabled")){toast(t("请先开启 Glyph Matrix","Enable Glyph Matrix first"));return;}
                controller.testFor(m,10000);
            }:null);
            patternPreview(line,m,false);
        }
    }
    private void voicePattern(boolean gemini){
        LinearLayout line=row(voiceTitle(gemini),styleName(controller.voiceStyle(gemini)),"›",
                ()->go(gemini?"patternGeminiStyle":"patternStyle"));
        patternPreview(line,Mode.VOICE,gemini);
    }
    private void patternPreview(LinearLayout line,Mode m,boolean gemini){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(58),dp(58));lp.rightMargin=dp(14);
        line.addView(new Dots(m,null,null,gemini),0,lp);
    }
    private String flag(boolean active){return active?t("已开启","On"):t("未开启","Off");}
    private String diagnostics(){
        return Build.MODEL+" · "+size()+"×"+size()+"\nSDK "+flag(prefs.getBoolean("glyph_connected",false))+
          " / "+t("注册 ","Registered ")+flag(prefs.getBoolean("glyph_registered",false))+
          "\nToy "+flag(prefs.getBoolean("toy_selected",false))+" · "+prefs.getString("display_route","OFF")+
          "\n"+t("通知服务 ","Listener ")+flag(prefs.getBoolean("notification_listener_connected",false))+
          " · "+prefs.getString("notification_mode","NONE")+"\n"+t("前台 ","Foreground ")+prefs.getString("accessibility_mode","NONE")+
          "\n"+t("图案 ","Pattern ")+prefs.getString("display_mode","NONE")+
          "\n"+t("方向 ","Orientation ")+90*prefs.getInt("text_rotation_quarter",0)+"°";
    }
    private String voiceStatus(){
        if(controller.usesGeminiHalo()&&following())return stageLabel(controller.geminiStage());
        if("MEDIA".equals(controller.voiceTempoSource()))return t("跟随通话状态","Following the voice session");
        if("MARKER".equals(controller.voiceTempoSource()))return t("跟随发声标记","Following a speech indicator");
        return switch(controller.voiceAudioStatus()){
            case OFF -> t("已关闭","Off");
            case WAITING -> t("等待背屏显示语音通话","Waiting for Voice on the Matrix");
            case STARTING -> t("正在校准","Calibrating");
            case MEASURING -> t("正在测量","Measuring");
            case INTERFERENCE -> t("其他声音干扰","Other playback detected");
            case NO_SIGNAL -> t("未检测到有效声音","No usable signal yet");
            case UNAVAILABLE -> t("无法读取播放音量","Playback level unavailable");
            case PERMISSION -> t("需要麦克风权限","Microphone permission required");
        };
    }
    private String communicationDevice(){
        return switch(controller.voiceDeviceType()){
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> t("扬声器","Speaker");
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> t("听筒","Earpiece");
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES,AudioDeviceInfo.TYPE_WIRED_HEADSET -> t("有线耳机","Wired headset");
            case AudioDeviceInfo.TYPE_USB_HEADSET,AudioDeviceInfo.TYPE_USB_DEVICE,AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,AudioDeviceInfo.TYPE_BLE_HEADSET -> t("蓝牙","Bluetooth");
            case AudioDeviceInfo.TYPE_HEARING_AID -> t("助听器","Hearing aid");
            case AudioDeviceInfo.TYPE_UNKNOWN -> "—";
            default -> t("其他","Other");
        };
    }
    private String db(int mb){return mb==Integer.MIN_VALUE?"—":String.format(Locale.ROOT,"%.1f dBFS",mb/100.0);}
    private String voiceMotion(VoiceStyle style,VoiceTempo.State turn){
        if(controller.usesGeminiHalo())return switch(controller.geminiStage()){
            case IDLE -> t("边缘缓慢流动","Drifting edge");
            case LISTENING -> t("光团反色","Inverted orb");
            case THINKING -> t("光团缓慢收放","Slow pulse");
            case ANSWERING -> t("光团分段起伏","Pulsing bars");
        };
        boolean speaking=turn==VoiceTempo.State.SPEAKING;
        return switch(style){
            case FACE -> speaking?t("嘴巴张合","Moving mouth"):t("嘴巴闭合","Closed mouth");
            case BALL -> switch(turn){
                case SPEAKING -> t("1.5 倍速","1.5× speed");
                case SILENT -> t("0.3 倍速","0.3× speed");
                case UNKNOWN -> t("原速","Normal speed");
            };
            case CLOUD -> speaking?t("云层起伏","Rolling clouds"):t("云朵缓慢飘动","Drifting clouds");
            case HALO -> speaking?t("光带跳动","Bouncing waves"):t("光带缓慢流动","Drifting light");
        };
    }
    private String voiceDiagnostics(boolean showLevels){
        String source=switch(controller.voiceTempoSource()){
            case "MEDIA" -> t("媒体会话","Media session");
            case "MARKER" -> t("发声标记","Speech indicator");
            case "AUDIO" -> t("播放音量","Playback level");
            case "CONFIG" -> t("系统音频状态","Audio activity");
            case "TEST" -> t("模拟测试","Simulation");
            case "OFF" -> t("未启用","Inactive");
            default -> t("无法判断","Unknown");
        };
        VoiceTempo.State turn=controller.voiceTurn();
        VoiceStyle style=controller.voiceStyle();
        String response=controller.usesGeminiHalo()?stageLabel(controller.geminiStage()):switch(turn){
            case SPEAKING -> t("说话中","Speaking");
            case SILENT -> t("安静","Quiet");
            case UNKNOWN -> t("状态不明","Unknown");
        };
        return t("麦克风权限 ","Microphone permission ")+(micGranted()?t("已允许","Granted"):t("未允许","Not granted"))
                +(controller.previewMode==Mode.VOICE&&countdown()==0?"\n"+t("通话应用 ","Voice app ")+voiceApp():"")
                +"\n"+t("检测 ","Detection ")+voiceStatus()+"\n"+t("通话设备 ","Communication device ")+communicationDevice()
                +"\n"+t("信号来源 ","Source ")+source+"\n"+styleName(style)+" · "+response+" · "+voiceMotion(style,turn)
                +(showLevels?"\nRMS "+db(controller.voiceRmsMb())+"\n"+t("阈值 ","Threshold ")+db(controller.voiceThresholdMb()):"");
    }
    private void updateReport(TextView line,String report){
        if(!report.contentEquals(line.getText()))line.setText(report);
    }
    private TextView reportRow(String title,String report){
        LinearLayout line=row(title,"","",null);
        TextView text=label(report,14,muted);
        text.setPadding(0,dp(6),0,0);
        ((LinearLayout)line.getChildAt(0)).addView(text);
        return text;
    }
    private void developer(){
        if(!dev()){page="settings";settings();return;}
        header(t("开发者模式","Developer mode"));
        group(t("图案测试","Test patterns"));
        long remaining=countdown();
        if(remaining>0)action(t("停止测试","Stop test")+" · "+name(controller.previewMode)+" · "+remaining+" s",controller::stopTest);
        patterns(true);
        group(t("模拟 ChatGPT 语音状态","Simulate ChatGPT Voice"));
        VoiceStyle testStyle=controller.voiceStyle(false);
        String duration=t(" · 测试 10 秒"," · 10-second test");
        link(t("正在说话","Speaking"),voiceMotion(testStyle,VoiceTempo.State.SPEAKING)+duration,
                ()->testVoice(VoiceTempo.State.SPEAKING));
        link(t("聆听或思考","Listening or thinking"),voiceMotion(testStyle,VoiceTempo.State.SILENT)+duration,
                ()->testVoice(VoiceTempo.State.SILENT));
        note(t("模拟测试不读取音量。通话时优先使用媒体会话状态和发声标记，其次使用播放音量。","Simulations skip audio checks. Voice Follow uses media sessions and speech indicators first, then playback levels."));
        group(t("实时诊断","Live diagnostics"));
        deviceReport=reportRow(t("设备与服务","Device and services"),diagnostics());
        voiceReport=reportRow(followName(),voiceDiagnostics(true));
        note(t("复制的报告不含账号、消息内容和音量数值。","Copied reports exclude account details, messages and volume readings."));
        Runnable report=()->copy("AgentPal "+BuildConfig.VERSION_NAME+"\n"+diagnostics()+"\n"+voiceDiagnostics(false),false);
        String copyLabel=t("复制诊断报告","Copy diagnostics");
        if(remaining>0)plain(copyLabel,report);else action(copyLabel,report);
        edition.render(this,page);
        space(24);group=null;
        link(t("隐藏开发者模式","Hide developer mode"),"",()->{
            controller.stopTest();sample=0;prefs.edit().putBoolean("developer",false).apply();go("settings");
        });
    }
    private void testVoice(VoiceTempo.State state){
        if(!on("feature_enabled")){toast(t("请先开启 Glyph Matrix","Enable Glyph Matrix first"));return;}
        controller.testFor(Mode.VOICE,10000,state);
    }
    private void simulate(){
        if(!dev()){page="settings";settings();return;}
        header(t("模拟配额","Simulate quota"));
        int value=new int[]{0,1,50,99,100}[sample];
        long now=System.currentTimeMillis();
        QuotaProvider.Snapshot q=new QuotaProvider.Snapshot(null,QuotaProvider.Connection.CONNECTED,now,
            Collections.singletonList(new QuotaProvider.Window(10080,100.0-value,now/1000+300000)));
        hero(Mode.NONE,QuotaFrames.render(size(),q,now));
        center(t("模拟数据 · 不会发送至背屏","Sample only · Matrix unchanged"),14,muted);
        action(t("切换比例","Next percentage"),()->{sample=(sample+1)%5;refresh();});
    }
    private int size(){return com.nothing.ketchum.Common.is25111p()?13:25;}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private TextView label(String s,int sp,int color){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(sp);v.setTextColor(color);
        v.setLetterSpacing(sp>=28?-.03f:-.015f);v.setIncludeFontPadding(false);v.setLineSpacing(0,1.12f);return v;
    }
    private void space(int height){body.addView(new Space(this),-1,dp(height));}
    private TextView center(String s,int sp,int color){
        TextView v=label(s,sp,color);v.setGravity(Gravity.CENTER);v.setPadding(dp(16),dp(5),dp(16),dp(5));body.addView(v);
        return v;
    }
    private void header(String title){
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);bar.setMinimumHeight(dp(64));
        boolean main=page.equals("home"),welcome=page.equals("welcome");
        TextView v=label(title,32,ink);v.setAccessibilityHeading(true);
        if(main||welcome)v.setPadding(dp(12),0,0,0);
        View icon=new View(this){
            final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
            protected void onDraw(Canvas c){
                c.translate(getWidth()/2f,getHeight()/2f);c.scale(dp(24)/24f,dp(24)/24f);
                pen.setColor(ink);pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(1.9f);pen.setStrokeCap(Paint.Cap.ROUND);
                if(main){
                    c.drawCircle(0,0,3,pen);c.drawCircle(0,0,8,pen);
                    for(int i=0;i<8;i++){c.drawLine(0,8,0,10,pen);c.rotate(45);}
                }else{c.drawLine(-8,0,8,0,pen);c.drawLine(-8,0,-1,-7,pen);c.drawLine(-8,0,-1,7,pen);}
            }
        };
        icon.setContentDescription(main?t("设置","Settings"):t("返回","Back"));
        click(icon,main?()->go("settings"):this::back,shape(panel,24,24));
        if(!main&&!welcome)bar.addView(icon,dp(48),dp(48));
        if(!main&&!welcome)bar.addView(new Space(this),dp(12),1);
        bar.addView(v,new LinearLayout.LayoutParams(0,-2,1));
        if(main)bar.addView(icon,dp(48),dp(48));
        body.addView(bar);space(12);
    }
    void group(String s){
        group=null;TextView v=label(s,14,muted);v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setAccessibilityHeading(true);v.setPadding(dp(8),dp(20),dp(8),dp(12));body.addView(v);
    }
    void note(String s){
        group=null;TextView v=label(s,14,muted);v.setPadding(dp(12),dp(8),dp(12),dp(12));body.addView(v);
    }
    private GradientDrawable shape(int fill,int a,int b){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);float u=dp(a),l=dp(b);
        d.setCornerRadii(new float[]{u,u,u,u,l,l,l,l});return d;
    }
    private void click(View v,Runnable r,Drawable d){
        if(r==null){v.setBackground(d);return;}
        v.setOnClickListener(x->r.run());v.setFocusable(true);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf((ink&0xffffff)|0x33000000),d,null));
    }
    LinearLayout row(String title,String sub,String end,Runnable r){
        if(group==null){group=column();body.addView(group);}
        int n=group.getChildCount();
        if(n>0){
            View prev=group.getChildAt(n-1);
            click(prev,(Runnable)prev.getTag(),shape(panel,n==1?16:4,4));
        }
        LinearLayout line=new LinearLayout(this);line.setTag(r);line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(16),dp(13),dp(16),dp(13));line.setMinimumHeight(dp(52));
        LinearLayout text=column();text.addView(label(title,18,ink));
        if(!sub.isEmpty()){TextView v=label(sub,14,muted);v.setPadding(0,dp(5),0,0);text.addView(v);}
        line.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        if(!end.isEmpty()){TextView v=label(end,end.equals("›")?24:16,muted);v.setPadding(dp(8),0,0,0);line.addView(v);}
        click(line,r,shape(panel,n==0?16:4,16));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=n==0?0:dp(2);group.addView(line,lp);return line;
    }
    void link(String s,String sub,Runnable r){row(s,sub,"›",r);}
    void toggle(String title,String sub,String id,Consumer<Boolean> change){
        switchRow(title,sub,on(id),()->{boolean value=!on(id);prefs.edit().putBoolean(id,value).apply();change.accept(value);key="";refresh();});
    }
    private void switchRow(String title,String sub,boolean checked,Runnable onTap){
        LinearLayout line=row(title,sub,"",onTap);
        line.setContentDescription(title+" · "+flag(checked)+" "+sub);line.setStateDescription(flag(checked));
        line.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Switch.class.getName());info.setCheckable(true);info.setChecked(checked);
            }
        });
        FrameLayout track=new FrameLayout(this);track.setBackground(shape(checked?ink:tertiary,14,14));
        View knob=new View(this);knob.setBackground(shape(bg,12,12));track.setPadding(dp(2),dp(2),dp(2),dp(2));
        track.addView(knob,new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER_VERTICAL|(checked?Gravity.END:Gravity.START)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(40),dp(28));lp.leftMargin=dp(12);line.addView(track,lp);
    }
    void action(String label,Runnable run){footerButton(label,run,true);}
    void plain(String label,Runnable run){footerButton(label,run,false);}
    private void footerButton(String title,Runnable run,boolean primary){
        TextView button=label(title,16,primary?bg:ink);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(24),dp(12),dp(24),dp(12));
        button.setMinimumHeight(dp(48));
        button.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Button.class.getName());
            }
        });
        click(button,run,shape(primary?ink:bg,300,300));
        if(run==null){button.setEnabled(false);button.setAlpha(.55f);}
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        if(footer.getChildCount()>0)lp.topMargin=dp(primary?16:8);
        footer.addView(button,lp);
    }
    private Dots hero(Mode mode,int[] data){
        return hero(mode,data,null);
    }
    private Dots hero(Mode mode,int[] data,Boolean gemini){
        boolean demo=voicePage()||gemini!=null;
        int side=Math.min(dp(demo?196:264),Math.round(getResources().getDisplayMetrics().widthPixels*(demo?.48f:.62f)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(side,side);lp.gravity=Gravity.CENTER_HORIZONTAL;
        Dots dots=new Dots(mode,data,null,gemini);
        lp.topMargin=dp(demo?8:26);lp.bottomMargin=dp(demo?6:24);body.addView(dots,lp);
        return dots;
    }
    private final class Dots extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Mode mode;
        final int[] fixed;
        final VoiceStyle thumbnailStyle;
        // A picker stays on its own app, even if the other app starts a call.
        // A null source follows the active style on Home and in the setup example.
        final Boolean gemini;
        final boolean setupPreview;
        final VoiceTempo example;
        final GeminiFade demoFade = new GeminiFade();
        final long demoStart=SystemClock.elapsedRealtime();
        int index;
        Dots(Mode m,int[] frame,VoiceStyle thumbnailStyle,Boolean gemini){
            super(MainActivity.this);mode=m;fixed=frame;this.thumbnailStyle=thumbnailStyle;this.gemini=gemini;
            // This preview has no output or sensor side effects, even during a live call.
            setupPreview=m==Mode.VOICE&&(voicePage()||page.equals("patterns")||page.equals("dev"));
            example=m==Mode.VOICE?new VoiceTempo():null;
            if(example!=null)example.reset(demoStart);
        }
        protected void onDraw(Canvas c){
            int n=size();float side=Math.min(getWidth(),getHeight()),unit=side/(n+4);
            paint.setColor(0xff101010);c.drawCircle(side/2,side/2,side/2,paint);
            boolean animate=android.animation.ValueAnimator.areAnimatorsEnabled();
            boolean voice=mode==Mode.VOICE;
            boolean useGemini=gemini!=null?gemini:voice&&controller.isGeminiVoice();
            VoiceStyle style=!voice?thumbnailStyle:controller.voiceStyle(useGemini);
            long now=SystemClock.elapsedRealtime();
            boolean live=voice&&!setupPreview&&(gemini==null?controller.previewMode==Mode.VOICE:liveVoiceFor(gemini));
            long elapsed=animate?now-demoStart:0;
            long tick=0;
            int[] p;
            GeminiStage stage=GeminiStage.IDLE;
            boolean mirror=page.equals("home") || (live&&useGemini&&style==VoiceStyle.HALO);
            GeminiFade.Frame visible=animate&&mirror?controller.haloPreview():null;
            if(visible!=null && visible.raw.length!=n*n)visible=null;
            if(visible!=null)p=visible.raw;
            else if(fixed!=null)p=fixed;
            else if(voice&&!live&&page.equals("home")){
                // During the short interval before Home rebuilds, never flash a simulated call.
                p=BLANK_MATRIX;
                style=null;
            }
            else if(voice&&live){
                tick=controller.voiceTick(now);
                stage=controller.geminiStage();
                p=controller.voiceFrame(n,now,useGemini);
            }
            else if(voice){
                if(!animate)p=style.demo(n,0,useGemini);
                else {
                    tick=example.tick(now);
                    GeminiStage.Pose demo=useGemini&&style==VoiceStyle.HALO?GeminiStage.demo(tick):null;
                    if(demo!=null)stage=demo.stage;
                    boolean speaking=demo!=null?stage==GeminiStage.ANSWERING:VoiceStyle.demoSpeechTick(tick)>=0;
                    example.setState(speaking?VoiceTempo.State.SPEAKING:VoiceTempo.State.SILENT,now);
                    if(demo!=null){
                        long ms=tick*VoiceFaceFrames.FRAME_MS;
                        visible=demoFade.nextHalo(stage,n,ms);
                        p=visible.raw;
                    } else {
                        demoFade.reset();
                        p=example.render(style,n,now,useGemini);
                    }
                }
            }
            else p=controller.preview(mode,n,index);
            double strength=style!=VoiceStyle.HALO||!voice||!animate?0:
                    live?controller.voiceStrength(now):example.strength(now);
            float half=unit*.46f,radius=unit*.15f;
            for(int y=0;y<n;y++){
                int left=(n-GlyphGrid.width(n,y))/2;
                for(int x=left;x<n-left;x++){
                    int b=p[y*n+x];
                    int gray=b==0?49:Math.min(255,60+b*195/255);
                    paint.setColor(visible!=null?visible.color(x,y,n):
                            style==VoiceStyle.HALO&&useGemini?GeminiStageFrames.previewColor(b):
                            style==VoiceStyle.HALO?VoiceHaloFrames.previewColor(b,x,y,n,tick,strength):
                            style==VoiceStyle.CLOUD?VoiceCloudFrames.previewColor(b,y,n):Color.rgb(gray,gray,gray));
                    float cx=(x+2.5f)*unit,cy=(y+2.5f)*unit;
                    c.drawRoundRect(cx-half,cy-half,cx+half,cy+half,radius,radius,paint);
                }
            }
            if(visible!=null&&mirror)postInvalidateDelayed(VoiceFaceFrames.FRAME_MS);
            else if(animate&&voice)postInvalidateDelayed(live?controller.voiceDelay(now):VoiceFaceFrames.untilNextFrame(elapsed));
            else if(animate&&mode!=Mode.NONE&&mode!=Mode.REMOTE_READY_REVIEW)
                postInvalidateDelayed(controller.delay(mode,index++));
        }
    }
}
