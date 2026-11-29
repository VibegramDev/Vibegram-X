#!/usr/bin/env python3
"""Run the production Mini App permission callbacks with delayed/cancelled requests, without a WebView/account."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = (root / 'app/src/main/java/org/thunderdog/challegram/webapp/WebAppController.java').read_text()
def method(name, required=True):
    m = re.search(r'^  (?:  )?(?:private |public |static |@Nullable |boolean |String |void )+[^\n]*?\b' + name + r' \(', source, re.M)
    if not m:
        assert not required, name
        return ''
    start = source.index('{', m.start()); depth = 1; end = start + 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}'); end += 1
    return source[m.start():end].replace('WebAppController.this', 'Probe.this')

probe = r'''
import java.util.*;
class Probe {
  @interface Nullable {}
  interface FutureBool { boolean getBoolValue(); }
  static class Uri {
    final java.net.URI uri;
    Uri(String s){uri=java.net.URI.create(s);} static Uri parse(String s){return new Uri(s);}
    String getScheme(){return uri.getScheme();} String getHost(){return uri.getHost();} int getPort(){return uri.getPort();}
    public String toString(){return uri.toString();}
  }
  static class StringUtils {static boolean isEmpty(String s){return s==null||s.isEmpty();}}
  static class WebView {String url="https://bot.test/app";String getUrl(){return url;}}
  static class PermissionRequest {
    String origin;int denied,granted;
    PermissionRequest(String o){origin=o;} Uri getOrigin(){return Uri.parse(origin);}
    void deny(){denied++;} void grant(){granted++;}
  }
  static class GeolocationPermissions {interface Callback {void invoke(String origin,boolean granted,boolean retain);}}
  static class WebApp {
    static int prompts; static Runnable decision;
    static void onPermissionRequest(Probe p,String n,PermissionRequest r){onPermissionRequest(p,n,r,()->true);}
    static void onPermissionRequest(Probe p,String n,PermissionRequest r,FutureBool active){prompts++;decision=()->{if(active.getBoolValue())r.grant();else r.deny();};}
    static void onGeolocationPermissionRequest(Probe p,String n,String o,GeolocationPermissions.Callback c){onGeolocationPermissionRequest(p,n,o,c,()->true);}
    static void onGeolocationPermissionRequest(Probe p,String n,String o,GeolocationPermissions.Callback c,FutureBool active){prompts++;decision=()->c.invoke(o,active.getBoolValue(),false);}
  }
  boolean isMinimized,isClosing,destroyed,requireSameOrigin=false; int permissionGeneration;
  String trustedOrigin="https://bot.test"; WebView webView=new WebView();
  PermissionRequest pendingPermissionRequest;int geolocationRequestId;
  String getBotName(){return "bot";} boolean isDestroyed(){return destroyed;}
  boolean isTrustedDocument(){return !requireSameOrigin || trustedOrigin.equals(getOrigin(webView.getUrl()));}
  %s
  %s
  %s
  %s
  %s
  %s
  static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
  public static void main(String[] args){
    Probe p=new Probe(); PermissionRequest foreign=new PermissionRequest("https://frame.test");
    p.onPermissionRequest(foreign);check(foreign.denied==1 && WebApp.prompts==0,"foreign frame must be denied before bot prompt");
    PermissionRequest good=new PermissionRequest("https://bot.test:443");p.onPermissionRequest(good);
    check(WebApp.prompts==1,"own origin prompt");WebApp.decision.run();check(good.granted==1,"own origin grant");
    PermissionRequest stale=new PermissionRequest("https://bot.test");p.onPermissionRequest(stale);p.permissionGeneration++;
    WebApp.decision.run();check(stale.granted==0,"navigation must invalidate delayed grant");
    PermissionRequest closed=new PermissionRequest("https://bot.test");p.onPermissionRequest(closed);p.isClosing=true;
    WebApp.decision.run();check(closed.granted==0,"closed Mini App must not receive grant");p.isClosing=false;
    PermissionRequest cancelled=new PermissionRequest("https://bot.test");p.onPermissionRequest(cancelled);
    p.onPermissionRequestCanceled(cancelled);WebApp.decision.run();check(cancelled.granted==0,"cancelled request must not receive grant");
    int before=WebApp.prompts;boolean[] geo={false};p.onGeolocationPermissionsShowPrompt("https://frame.test",(o,g,r)->geo[0]=g);
    check(!geo[0] && WebApp.prompts==before,"foreign geolocation origin");
    p.onGeolocationPermissionsShowPrompt("https://bot.test",(o,g,r)->geo[0]=g);p.onGeolocationPermissionsHidePrompt();WebApp.decision.run();
    check(!geo[0],"cancelled geolocation prompt");
    p.webView.url="https://redirect.test";before=WebApp.prompts;p.onPermissionRequest(new PermissionRequest("https://redirect.test"));
    check(WebApp.prompts==before,"redirected document is not the bot's launch origin even without requireSameOrigin");
    System.out.println("PASS: permission origins, delayed navigation/close/cancel, geolocation cancel, redirected document");
  }
}
''' % (method('getOrigin'), method('isPermissionRequestAllowed', False), method('onPermissionRequest'),
       method('onPermissionRequestCanceled', False) or 'void onPermissionRequestCanceled(PermissionRequest r) {}',
       method('onGeolocationPermissionsShowPrompt'), method('onGeolocationPermissionsHidePrompt', False) or 'void onGeolocationPermissionsHidePrompt() {}')
with tempfile.TemporaryDirectory() as tmp:
    f = Path(tmp) / 'Probe.java'; f.write_text(probe)
    subprocess.run(['javac', str(f)], check=True)
    subprocess.run(['java', '-cp', tmp, 'Probe'], check=True)
