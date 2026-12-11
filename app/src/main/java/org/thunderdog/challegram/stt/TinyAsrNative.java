/* SPDX-License-Identifier: GPL-3.0-or-later
 * Vibegram X: JNI bridge to Telegram's TinyASR / Zipformer2 recognizer.
 */
package org.thunderdog.challegram.stt;

import androidx.annotation.Nullable;
import java.io.IOException;

public final class TinyAsrNative {
  private static boolean loaded;
  private TinyAsrNative () { }

  public static synchronized void load () {
    if (!loaded) {
      System.loadLibrary("vgtinyasr");
      loaded = true;
    }
  }

  public static native long init (String modelGzip, String vadGzip, int threads) throws IOException;
  public static native void free (long models);
  public static native long sessionNew (long models, String language) throws IOException;
  public static native byte[] sessionPush (long session, float[] samples, int from, int count) throws IOException;
  public static native byte[] sessionFinish (long session) throws IOException;
  public static native void sessionFree (long session);
  /** Copies 16 kHz mono PCM; selected languages, library default beam (4). */
  public static native long openFile (long models, float[] samples, int count, String languages) throws IOException;
  /** UTF-8 JSON words with punctuation and times; null at EOF. */
  public static native @Nullable byte[] fileNext (long file);
  public static native float fileProgress (long file);
  public static native void fileFree (long file);
}
