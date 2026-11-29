#!/usr/bin/env python3
"""Execute the production frame handler and accept loop with fake carrier/socket edges; no Telegram traffic."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = (root / 'app/src/main/java/org/thunderdog/challegram/proxy/WebProxyTransport.java').read_text()

def method(name):
    m = re.search(r'^  private (?:static )?[^\n]+\b' + name + r' \(', source, re.M)
    assert m, name
    start = source.index('{', m.start())
    depth = 1
    end = start + 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[m.start():end]

probe = r'''
import java.util.*; import java.util.concurrent.*; import java.nio.ByteBuffer;
class Probe {
  static final int FRAME_WELCOME=1, FRAME_OPEN=2, FRAME_PING=3, FRAME_PONG=4, FRAME_DATA=5, FRAME_WINDOW=6, FRAME_CLOSE=7;
  static final long RESTART_DELAY_MIN_MS=10;
  static final int MAX_STREAMS=8;
  final Object lock=new Object(); boolean stopped, carrierConnected; long restartDelayMs;
  static class JavaScriptReplyProxy { }
  JavaScriptReplyProxy replyProxy=new JavaScriptReplyProxy();
  static class Socket { void setTcpNoDelay(boolean b) {} }
  final class Server {
    int calls, closes;
    Socket accept() throws Exception { if (stopped || ++calls == 1) throw new java.io.IOException("EMFILE or stopped listener"); return new Socket(); }
    boolean isClosed() { return closes>0; } void close() { closes++; }
  }
  final Server serverSocket=new Server();
  static class Stream { int id; Socket socket; long receiveWindow=20,sendWindow=20; boolean finishing,writing,opened; Queue<byte[]> incoming=new ArrayDeque<>(); Stream(int id,Socket s){this.id=id;socket=s;} }
  final Map<Integer,Stream> streams=new HashMap<>();
  final Executor ioExecutor = r -> { stopped=true; }; // finish the accept test after the first recovered connection
  int sends, closes;
  void sendFrame(int type,int id,byte[] p){sends++;}
  void closeStream(Stream s,boolean notify){closes++;streams.remove(s.id);}
  void writeLoop(Stream s){} void readLoop(Stream s){} static void closeSocket(Socket s){}
  int allocateStreamId(){return 1;}
  static class Log { static void i(String s){} static void e(String s,Exception e){} static void w(String s,Exception e){} }
  %s
  %s
  static void check(boolean b,String label){if(!b)throw new AssertionError(label);}
  static void stale(int type,int id,byte[] payload) {
    Probe p=new Probe(); JavaScriptReplyProxy old=new JavaScriptReplyProxy();
    Stream s=new Stream(1,new Socket());p.streams.put(1,s);p.carrierConnected=false;
    check(p.processFrame(type,id,payload,old),"stale frame is ignored, not a current protocol failure");
    check(!p.carrierConnected && p.sends==0 && p.closes==0 && s.receiveWindow==20 && s.sendWindow==20 && s.incoming.isEmpty(),"stale carrier changed current state, frame="+type);
  }
  public static void main(String[] args) {
    stale(FRAME_WELCOME,0,new byte[0]); stale(FRAME_PING,0,new byte[0]);
    stale(FRAME_DATA,1,new byte[]{1}); stale(FRAME_WINDOW,1,new byte[]{0,0,0,1}); stale(FRAME_CLOSE,1,new byte[0]);
    Probe p=new Probe();Stream s=new Stream(1,new Socket());p.streams.put(1,s);
    check(p.processFrame(FRAME_WINDOW,1,new byte[]{0,0,0,2},p.replyProxy) && s.sendWindow==22,"current window");
    check(!p.processFrame(FRAME_DATA,1,new byte[21],p.replyProxy),"receive budget");
    check(p.processFrame(FRAME_DATA,1,new byte[]{1,2},p.replyProxy) && s.receiveWindow==18,"current data");
    Probe a=new Probe();a.carrierConnected=true;Thread t=new Thread(a::acceptLoop);t.setDaemon(true);t.start();
    try {t.join(4000);}catch(InterruptedException e){throw new RuntimeException(e);}
    check(!t.isAlive(),"accept loop stops");
    check(a.serverSocket.calls>=2 && a.serverSocket.closes==0,"transient accept failure must keep the TDLib port bound and retry");
    System.out.println("PASS: stale WELCOME/PING/DATA/WINDOW/CLOSE, live frames/budget, accept recovery");
  }
}
''' % (method('processFrame'), method('acceptLoop'))
with tempfile.TemporaryDirectory() as tmp:
    f = Path(tmp) / 'Probe.java'
    f.write_text(probe)
    subprocess.run(['javac', str(f)], check=True)
    subprocess.run(['java', '-cp', tmp, 'Probe'], check=True, timeout=15)
