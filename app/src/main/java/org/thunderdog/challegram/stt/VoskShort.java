/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.thunderdog.challegram.stt;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import java.io.File;
import java.io.IOException;

/** Optional GOY short-answer recognizer. All calls run on the TinyASR worker. */
final class VoskShort {
  private OnlineRecognizer recognizer;

  String recognize (File dir, float[] samples, SttEngine engine) throws IOException {
    engine.checkCancelled();
    if (!SttManager.instance().supportsSherpa()) return "";
    if (recognizer == null) {
      for (SttModel.FileSpec spec : SttModel.ALL[0].files) {
        if (!spec.name.startsWith("vosk-small-ru/")) continue;
        File file = new File(dir, spec.name);
        if (file.length() != spec.size) {
          if (SttManager.instance().isDownloaded(SttModel.ALL[0])) SttManager.instance().onBundleDamaged();
          return "";
        }
        if (!spec.sha256.equalsIgnoreCase(SttManager.sha256(file))) {
          // Do not hand a corrupt graph to native code. Allow the downloader to replace it.
          if (!file.delete()) throw new IOException("Invalid short model");
          SttManager.instance().onBundleDamaged();
          return "";
        }
        engine.checkCancelled();
      }
      File pack = new File(dir, "vosk-small-ru");
      OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
      transducer.setEncoder(new File(pack, "encoder.int8.onnx").getPath());
      transducer.setDecoder(new File(pack, "decoder.int8.onnx").getPath());
      transducer.setJoiner(new File(pack, "joiner.int8.onnx").getPath());
      OnlineModelConfig model = new OnlineModelConfig();
      model.setTransducer(transducer);
      model.setTokens(new File(pack, "tokens.txt").getPath());
      model.setNumThreads(1);
      model.setProvider("cpu");
      OnlineRecognizerConfig config = new OnlineRecognizerConfig();
      config.setModelConfig(model);
      config.setFeatConfig(new FeatureConfig(16000, 80, 0f));
      config.setEnableEndpoint(false);
      config.setDecodingMethod("greedy_search");
      recognizer = new OnlineRecognizer(null, config);
    }
    engine.checkCancelled();
    OnlineStream stream = recognizer.createStream("");
    try {
      stream.acceptWaveform(samples, 16000);
      stream.acceptWaveform(new float[9600], 16000);
      stream.inputFinished();
      while (recognizer.isReady(stream)) {
        engine.checkCancelled();
        recognizer.decode(stream);
      }
      engine.checkCancelled();
      return recognizer.getResult(stream).getText();
    } finally {
      stream.release();
    }
  }

  void release () {
    if (recognizer != null) {
      recognizer.release();
      recognizer = null;
    }
  }
}
