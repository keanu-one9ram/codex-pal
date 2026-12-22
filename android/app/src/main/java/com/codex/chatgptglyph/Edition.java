package com.codex.chatgptglyph;
import android.content.Context;
import android.content.Intent;
import android.text.format.DateFormat;

final class Edition {
    private final CodexAccount account;
    Edition(Context context){account=CodexAccount.get(context);}
    static Class<?> orientation(){return GlyphOrientationService.class;}
    void setListener(Runnable action){account.setListener(action);}
    void setObserved(boolean value){account.setObserved(value);}
    boolean signedIn(){return account.loggedIn();}
    boolean available(){return account.configured();}
    void cancelPending(){if(account.loginPending())account.cancelLogin();}
    void signIn(){account.startBrowserLogin();}
    void visible(boolean value){account.setVisible(value);}
    QuotaProvider.Snapshot read(){return account.read();}
    String state(){
        return account.message()+account.loggedIn()+account.loginPending()+account.refreshing()
                +account.browserUrl().hashCode()+account.userCode().hashCode()+read().fetchedAtMillis
                +QuotaFrames.displayedWindow(read(),System.currentTimeMillis());
    }
    void render(MainActivity a,String page){
        long now=System.currentTimeMillis();
        QuotaProvider.Snapshot q=read();
        int index=QuotaFrames.displayedWindow(q,now);
        String remaining=index<0?"—":q.remaining(index,now)+"%";
        String reset=QuotaFrames.resetLabel(q,now);
        String when=reset.equals("--D")?"":a.t("重置倒计时 ","Resets in ")+reset;
        Runnable open=()->a.go("account");
        switch(page){
            case "home":
                if(account.loggedIn()) a.row(a.t("剩余配额","Remaining allowance"),index<0?a.t("配额暂不可用","Allowance unavailable"):when,remaining,open);
                break;
            case "settings":
                if(signedIn()) a.toggle(a.t("文字自动旋转","Rotate quota text"),a.t("熄屏时也能旋转，可能增加耗电。","Works with the screen off. May use more battery."),"text_auto_rotate",a.controller::setAutoRotate);
                a.group(a.t("账号","Account"));
                a.row("ChatGPT",account.loggedIn()?remaining:!available()?a.t("暂时无法登录","Sign-in unavailable"):a.t("登录后查看剩余配额","Sign in to see your allowance"),"›",open);
                break;
            case "dev":
                a.group(a.t("实验功能","Experiments"));
                a.link(a.t("模拟配额","Simulate quota"),a.t("仅在屏幕预览","On-screen preview only"),()->a.go("simulate"));
                if(available()&&!account.loggedIn()&&!account.loginPending()) a.link(a.t("设备验证码登录","Device code sign-in"),a.t("需要在 ChatGPT 中开启设备代码登录","Requires device code login in ChatGPT"),()->{account.startLogin();open.run();});
                a.row(a.t("配额刷新","Quota refresh"),q.connection.name()+" · "+updated(q),"",null);
                if(account.loggedIn()) a.link(a.t("重新获取","Fetch again"),"",account::refreshNow);
                break;
            case "login":
            case "account":
                a.group("ChatGPT");
                if(!available()&&!signedIn()){
                    a.note(a.t("暂时无法登录。语音和任务图案仍可使用。","Sign-in is unavailable. Voice and task patterns still work."));
                    break;
                }
                a.note(a.t("可选登录。凭据仅加密保存在此手机，配额查询直接连接 OpenAI。","Optional sign-in. Credentials are encrypted on this phone. Usage requests go directly to OpenAI."));
                if(account.loggedIn()){
                    a.row("ChatGPT",account.email(),"",null);
                    for(int i=0;i<q.windows.size();i++){
                        QuotaProvider.Window w=q.windows.get(i);
                        if(q.remaining(i,now)==null)continue;
                        int m=w.durationMinutes;
                        String period=m%1440==0?m/1440+a.t(" 天"," d"):m%60==0?m/60+a.t(" 小时"," h"):m+" min";
                        a.row(period,w.resetsAtSeconds==null?"":a.t("重置于 ","Resets ")+DateFormat.format("MMM d HH:mm",w.resetsAtSeconds*1000),q.remaining(i,now)+"%",null);
                    }
                    if(index<0)a.note(a.t("配额暂不可用","Allowance unavailable"));
                    a.note(a.t("上次更新 ","Last updated ")+updated(q));
                    if(!account.refreshing())a.action(a.t("刷新配额","Refresh allowance"),account::refreshNow);
                    else a.action(a.t("正在刷新…","Refreshing…"),null);
                    a.plain(a.t("退出登录","Sign out"),()->a.confirm(a.t("退出并清除此设备的登录信息？","Sign out and clear this device’s credentials?"),account::logout));
                }else if(account.loginPending()){
                    String url=account.browserUrl();
                    if(!url.isEmpty()){
                        a.action(a.t("继续网页登录","Continue in browser"),()->a.web(url));
                        if(!url.equals(a.opened)){a.opened=url;a.web(url);}
                    } else if(!account.userCode().isEmpty()){
                        a.row(a.t("一次性验证码","One-time code"),account.userCode(),"",null);
                        a.action(a.t("复制并打开授权页","Copy and authorize"),()->{a.copy(account.userCode(),true);a.web("https://auth.openai.com/codex/device");});
                    }else a.action(a.t("等待授权…","Waiting for approval…"),null);
                    if(page.equals("account"))a.plain(a.t("取消登录","Cancel sign-in"),account::cancelLogin);
                }else{
                    if(!account.message().startsWith("尚未")&&!account.message().contains("退出"))
                        a.note(a.t(account.message(),"Sign-in incomplete. Please try again."));
                    a.action(a.t("登录 ChatGPT","Sign in with ChatGPT"),account::startBrowserLogin);
                }
                break;
        }
    }
    private String updated(QuotaProvider.Snapshot q){
        return q.fetchedAtMillis==0?"—":DateFormat.format("MMM d HH:mm",q.fetchedAtMillis).toString();
    }
}
