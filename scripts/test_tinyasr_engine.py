#!/usr/bin/env python3
"""Run shipped TinyASR engine + JNI against synthetic RU/EN PCM, no Telegram session."""
from pathlib import Path
import subprocess, tempfile, re, urllib.request, os
root=Path(__file__).resolve().parents[1]
work=Path(os.environ['TINYASR_TEST_WORK'])
source=root/'app/src/main/java/org/thunderdog/challegram/stt'
assert (source/'TinyAsrEngine.java').exists(), 'TinyASR engine has not been implemented'
jar=work/'json-20240303.jar'
if not jar.exists():
    jar.write_bytes(urllib.request.urlopen('https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar',timeout=60).read())
with tempfile.TemporaryDirectory() as d:
    w=Path(d)
    files={
      'androidx/annotation/Nullable.java':'package androidx.annotation; public @interface Nullable {}',
      'androidx/annotation/Keep.java':'package androidx.annotation; public @interface Keep {}',
      'androidx/annotation/StringRes.java':'package androidx.annotation; public @interface StringRes {}',
      'org/thunderdog/challegram/Log.java':'package org.thunderdog.challegram; public class Log { public static final int TAG_VOICE=1; public static void i(int n,String s,Object... x) {} }',
      'org/thunderdog/challegram/core/Lang.java':'package org.thunderdog.challegram.core; public class Lang { public static String packId(){return "en";} public static String cleanLanguageCode(String s){return s;} public static String getString(int n,String s){return s;} public static String formatNumber(double d){return ""+d;} }',
      'org/thunderdog/challegram/unsorted/Settings.java':'package org.thunderdog.challegram.unsorted; public class Settings { public static int mode; public static Settings instance(){return new Settings();} public int getSttTinyLanguage(){return mode;} }',
      'org/thunderdog/challegram/stt/AudioDecoder.java':'package org.thunderdog.challegram.stt; public class AudioDecoder { public static final int SAMPLE_RATE=16000; }',
      'org/thunderdog/challegram/R.java':'package org.thunderdog.challegram; public class R { public static class string {'+''.join('public static final int '+s+'='+str(i)+';' for i,s in enumerate(sorted(set(re.findall(r'R.string.(\w+)',(source/'SttModel.java').read_text())))))+'} }',
      'org/thunderdog/challegram/stt/TinyAsrTest.java':r'''package org.thunderdog.challegram.stt;
import java.io.*; import java.nio.*; import java.nio.file.*; import java.util.*;
public class TinyAsrTest {
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
 static float[] pcm(Path p)throws Exception{byte[] b=Files.readAllBytes(p);float[] x=new float[b.length/4];ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(x);return x;}
 public static void main(String[] args)throws Exception {
   check(TinyAsrLanguages.resolve(0).equals("ru"),"default must use Russian");
   check(TinyAsrLanguages.resolve(1).equals("ru"),"ru override");
   check(TinyAsrLanguages.resolve(2).equals("en"),"en override");
   check(TinyAsrLanguages.resolve(3).equals("uk"),"uk override");
   check(ShortReply.accept("Не-а!").equals("неа") && ShortReply.accept("Нет, спасибо").equals("нет спасибо"),"short replies");
   for(String bad:new String[]{"не","а","Москва","ну","да да да да","ещё",""})check(ShortReply.accept(bad).isEmpty(),"false short reply");
   check(ShortReply.key("Ёлка,  три!").equals("елка три"),"retry normalization");
   check(ShortReply.onset(new float[16000])==-1,"silent onset");
  File dir=new File(args[0]); SttModel model=SttModel.find("telegram_tinyasr_en_ru_uk");
  TinyAsrNative.load();
  SttEngine e=SttEngine.create(model,dir);
  try {
   for(String lang:new String[]{"ru","en","uk"}) {
    org.thunderdog.challegram.unsorted.Settings.mode=lang.equals("ru")?1:lang.equals("en")?2:3;
    float[] input=pcm(new File(dir,"tinyasr-"+lang+".f32").toPath());
    float[] last={0}; int[] partial={0};
    String text=e.transcribe(input,new SttEngine.Listener(){ public void onProgress(float p){ check(p>=last[0]&&p<=1,"progress");last[0]=p; } public void onPartialText(String s){check(!s.isEmpty(),"partial");partial[0]++;}});
    check(text.toLowerCase(Locale.ROOT).contains(lang.equals("ru")?"распознавания":lang.equals("uk")?"української":"speech"),"bad "+lang+" recognition: "+text);
    check(last[0]==1&&partial[0]>0,"no completion/partial");
    SttSubtitles subs=e.takeSubtitles();check(subs!=null&&subs.size()>0,"no subtitles");
    long prev=-1;for(int i=0;i<subs.size();i++){SttSubtitles.Cue c=subs.get(i);check(c.startMs>=prev&&c.endMs>c.startMs,"invalid cue");prev=c.startMs;}
    check(e.takeSubtitles()==null,"unconsumed words");
    System.out.println("PASS "+lang+": "+text+" | cues="+subs.size());
   }
   org.thunderdog.challegram.unsorted.Settings.mode=1;
   check(e.transcribe(new float[16000],null).isEmpty(),"silence hallucination");
   check(e.takeSubtitles()==null,"silence cues");
   check(e.transcribe(new float[0],null).isEmpty(),"empty input");
   e.cancel();try { e.transcribe(new float[16000],null);throw new AssertionError("cancel ignored"); }catch(IOException expected){}
   e.resetCancel();check(e.transcribe(new float[16000],null).isEmpty(),"reset cancel");
   float[] x=pcm(new File(dir,"tinyasr-ru.f32").toPath());
   float[] spare=new float[16000+x.length];System.arraycopy(x,0,spare,16000,x.length);
   check(e.transcribe(spare,16000,null).isEmpty(),"recognition read past PCM size");
   try {e.transcribe(x,x.length+1,null);throw new AssertionError("invalid length");}catch(IOException ok){}
   e.cancel();e.resetCancel();
   try {e.transcribe(x,new SttEngine.Listener(){public void onProgress(float p){}public void onPartialText(String s){e.cancel();}});throw new AssertionError("mid-run cancel ignored");}catch(IOException expected){}
   check(e.takeSubtitles()==null,"cancel leaked subtitles");
   e.resetCancel();check(e.transcribe(x,null).contains("локальной"),"reuse after cancellation");
   org.thunderdog.challegram.unsorted.Settings.mode=3;
   check(e.transcribe(x,null).contains("локальної"),"Ukrainian selection ignored");
   org.thunderdog.challegram.unsorted.Settings.mode=1;
   check(e.transcribe(x,null).contains("локальной"),"Russian selection ignored");
   System.out.println("PASS language restriction and switching without model reload");
   System.out.println("PASS silence, empty, cancel, mid-run cancel, subtitle clearing and reuse");
  } finally {e.release();e.release();}
  try{e.transcribe(new float[16000],null);throw new AssertionError("released engine usable");}catch(IOException expected){}
  Path broken=Files.createTempDirectory("tinyasr-broken");
  try { Files.write(broken.resolve("en-ru-uk.tzf.gz"),new byte[]{1,2,3});Files.write(broken.resolve("silero_vad.onnx.gz"),new byte[]{1});try{SttEngine.create(model,broken.toFile());throw new AssertionError("bad model accepted");}catch(IOException expected){} }finally{Files.delete(broken.resolve("en-ru-uk.tzf.gz"));Files.delete(broken.resolve("silero_vad.onnx.gz"));Files.delete(broken);}
   System.out.println("PASS malformed ASR rejection");
 }
}'''
    }
    files['org/thunderdog/challegram/stt/VoskShort.java']='package org.thunderdog.challegram.stt; import java.io.*; final class VoskShort { String recognize(File dir,float[] samples,SttEngine engine) throws IOException { throw new UnsatisfiedLinkError(); } void release(){} }'
    files['org/thunderdog/challegram/stt/GigaAmEngine.java']='package org.thunderdog.challegram.stt; import java.io.*; final class GigaAmEngine extends SttEngine { GigaAmEngine(File a,File b){throw new AssertionError();} String transcribe(float[] x,int n,Listener l){throw new AssertionError();} public void release(){} }'
    for p,s in files.items():f=w/p;f.parent.mkdir(parents=True,exist_ok=True);f.write_text(s)
    names=['SttEngine','SttModel','SttSubtitles','TinyAsrNative','TinyAsrEngine','TinyAsrLanguages','ShortReply']
    if os.environ.get('TINYASR_TEST_ANDROID_SOURCES'):
        import shutil
        out=Path(os.environ['TINYASR_TEST_ANDROID_SOURCES'])
        shutil.copytree(w,out,dirs_exist_ok=True)
        for name in names:
            dest=out/'org/thunderdog/challegram/stt'/(name+'.java')
            dest.parent.mkdir(parents=True,exist_ok=True)
            shutil.copyfile(source/(name+'.java'),dest)
    subprocess.run(['javac','-cp',str(jar),'-d',d,*[str(source/(s+'.java')) for s in names],*[str(w/p) for p in files]],check=True)
    subprocess.run(['java','--enable-native-access=ALL-UNNAMED','-Djava.library.path='+str(work/'host'),'-cp',d+os.pathsep+str(jar),'org.thunderdog.challegram.stt.TinyAsrTest',str(work)],check=True,timeout=240)
