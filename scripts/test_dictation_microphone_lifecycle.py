#!/usr/bin/env python3
"""Compile real DictationRecorder against a latch-controlled AudioRecord; never opens a host microphone."""
from pathlib import Path
import subprocess
import tempfile
root = Path(__file__).resolve().parents[1]
files = {
'android/annotation/SuppressLint.java': 'package android.annotation; public @interface SuppressLint {String[] value();}',
'androidx/annotation/Nullable.java': 'package androidx.annotation; public @interface Nullable {}',
'android/media/AudioFormat.java': 'package android.media; public class AudioFormat {public static final int CHANNEL_IN_MONO=1,ENCODING_PCM_16BIT=2;}',
'android/media/MediaRecorder.java': 'package android.media; public class MediaRecorder {public static class AudioSource {public static final int VOICE_RECOGNITION=1;}}',
'android/media/AudioRecord.java': '''package android.media;
import java.util.concurrent.*;
public class AudioRecord {
 public static final int STATE_INITIALIZED=1,RECORDSTATE_RECORDING=3;
 public static CountDownLatch reading=new CountDownLatch(1),resume=new CountDownLatch(1),released=new CountDownLatch(1);
 public static volatile int opens; int rate;
 public AudioRecord(int source,int r,int channels,int format,int size){rate=r;opens++;}
 public static int getMinBufferSize(int r,int c,int f){return 64;}
 public int getState(){return STATE_INITIALIZED;} public int getSampleRate(){return rate;}
 public void startRecording(){} public int getRecordingState(){return RECORDSTATE_RECORDING;}
 public int read(short[] b,int o,int l){reading.countDown();try{resume.await();}catch(InterruptedException e){throw new RuntimeException(e);}return 1;}
 public void stop(){} public void release(){released.countDown();}
}''',
'org/thunderdog/challegram/Log.java': 'package org.thunderdog.challegram; public class Log {public static void e(String s,Throwable t){} public static void w(String s,Throwable t,Object...a){}}',
'org/thunderdog/challegram/tool/UI.java': 'package org.thunderdog.challegram.tool; public class UI {public static void post(Runnable r){}}',
'org/thunderdog/challegram/stt/AudioDecoder.java': 'package org.thunderdog.challegram.stt; public class AudioDecoder {public static final int SAMPLE_RATE=16000;}',
'org/thunderdog/challegram/stt/DictationRecorder.java': (root/'app/src/main/java/org/thunderdog/challegram/stt/DictationRecorder.java').read_text(),
'Probe.java': '''import android.media.AudioRecord; import java.util.concurrent.*; import org.thunderdog.challegram.stt.DictationRecorder;
class Probe {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 public static void main(String[] a)throws Exception{
  DictationRecorder r=DictationRecorder.instance();
  DictationRecorder.Listener listener=new DictationRecorder.Listener(){public void onAmplitude(float f){}public void onFail(){}public void onMaxDurationReached(){}};
  try {
   r.start(listener);check(AudioRecord.reading.await(3,TimeUnit.SECONDS),"read entered");
   r.stop(true,null);
   check(r.isRecording(),"microphone must remain busy after stop until capture releases AudioRecord");
   r.start(listener);Thread.sleep(60);check(AudioRecord.opens==1,"must not open a second microphone while closing");
  }finally{AudioRecord.resume.countDown();}
  check(AudioRecord.released.await(3,TimeUnit.SECONDS),"microphone release");
  for(int i=0;i<100&&r.isRecording();i++)Thread.sleep(10);
  check(!r.isRecording(),"microphone no longer busy after release");
  System.out.println("PASS: stop keeps microphone busy, no overlapping capture, release clears busy");
 }
}'''
}
with tempfile.TemporaryDirectory() as tmp:
    d=Path(tmp)
    for name,text in files.items():
        f=d/name; f.parent.mkdir(parents=True,exist_ok=True); f.write_text(text)
    subprocess.run(['javac','-d',tmp,*map(str,d.rglob('*.java'))],check=True)
    subprocess.run(['java','-cp',tmp,'Probe'],check=True,timeout=15)
