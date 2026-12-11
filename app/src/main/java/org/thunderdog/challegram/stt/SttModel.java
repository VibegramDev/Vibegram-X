/*
 * Vibegram X: voice message transcription — catalog of downloadable speech recognition models.
 *
 * TinyASR, Silero and Vosk are installed and updated together.
 * The files are downloaded on request into the app's private storage; nothing is bundled into the APK.
 */
package org.thunderdog.challegram.stt;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.thunderdog.challegram.R;

public final class SttModel {
  public static final class FileSpec {
    public final String name, url;
    public final long size;
    public final @Nullable String sha256;

    FileSpec (String name, String url, long size, @Nullable String sha256) {
      this.name = name;
      this.url = url;
      this.size = size;
      this.sha256 = sha256;
    }
  }

  public final String id;
  public final String title;
  public final @StringRes int languagesRes;
  public final FileSpec[] files;

  private SttModel (String id, String title, @StringRes int languagesRes, FileSpec... files) {
    this.id = id;
    this.title = title;
    this.languagesRes = languagesRes;
    this.files = files;
  }

  public long totalSize () {
    long size = 0;
    for (FileSpec file : files) {
      size += file.size;
    }
    return size;
  }

  public int sizeMb () {
    return (int) Math.round(totalSize() / (1024.0 * 1024.0));
  }

  /** «252 MB» or «2.3 GB» (1024-based, as the catalog always showed) in the app language. */
  public String sizeText () {
    int mb = sizeMb();
    if (mb < 1000) {
      return org.thunderdog.challegram.core.Lang.getString(R.string.fileSize_MB, String.valueOf(mb));
    }
    return org.thunderdog.challegram.core.Lang.getString(R.string.fileSize_GB, org.thunderdog.challegram.core.Lang.formatNumber(Math.round(mb / 1024.0 * 10) / 10.0));
  }

  private static final String VOSK = "https://huggingface.co/alphacep/vosk-model-small-streaming-ru/resolve/e18123ee13f694036a1eea82eb43f9895387cb59/";

  private static FileSpec f (String name, String url, long size, @Nullable String sha256) {
    return new FileSpec(name, url, size, sha256);
  }

  public static final SttModel[] ALL = {
    new SttModel("telegram_tinyasr_en_ru_uk", "Telegram TinyASR", R.string.vg_SttLangTinyAsr,
      f("en-ru-uk.tzf.gz", "https://raw.githubusercontent.com/dkaraush/tinyasr/5144cc9dc6251fc6f451d59f3431e1664ab07fc3/models/en-ru-uk.tzf.gz", 33400935L, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"),
      f("silero_vad.onnx.gz", "https://raw.githubusercontent.com/dkaraush/tinyasr/5144cc9dc6251fc6f451d59f3431e1664ab07fc3/models/silero_vad.onnx.gz", 1936861L, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"),
      f("vosk-small-ru/decoder.int8.onnx", VOSK + "am-onnx/decoder.int8.onnx", 1326289L, "2b0df458692e1d090075c8249001136ef05240dd0d726a6b56552fd46c538b2d"),
      f("vosk-small-ru/encoder.int8.onnx", VOSK + "am-onnx/encoder.int8.onnx", 26214060L, "e0db705e94ec35d803b1df4f40cda23d064e1142977c80ab288430b109777a9d"),
      f("vosk-small-ru/joiner.int8.onnx", VOSK + "am-onnx/joiner.int8.onnx", 259417L, "b55784b071ab7512eab4c7c44e4f5478284ef33c83562cc6a249b972515a31e5"),
      f("vosk-small-ru/tokens.txt", VOSK + "lang/tokens.txt", 6388L, "93bbbc0bae6b78c0bbb743d4aa9fded3bb5ff3aac5f0200e3a769a5a05e0fdf6"),
      f("vosk-small-ru/unigram_500.vocab", VOSK + "lang/unigram_500.vocab", 8891L, "b159479dd209823a82698ea4092b2627272d96fbe616b91409ed02bc6cfb8df4"))
  };

  /** Original authors of the models and engines, shown at the bottom of the settings screen. */
  public static final class Credit {
    public final String title, url;
    public final boolean github;

    Credit (String title, String url) {
      this.title = title;
      this.url = url;
      this.github = url.startsWith("https://github.com/");
    }

    /** The address without the scheme, as the row subtitle. */
    public String displayUrl () {
      return url.substring(url.indexOf("://") + 3);
    }
  }

  public static final Credit[] MODEL_CREDITS = {
    new Credit("Telegram TinyASR", "https://github.com/dkaraush/tinyasr"),
    new Credit("Silero VAD", "https://github.com/snakers4/silero-vad"),
    new Credit("Vosk Small Streaming RU", "https://huggingface.co/alphacep/vosk-model-small-streaming-ru"),
  };

  public static final Credit[] ENGINE_CREDITS = {
    new Credit("tinyasr", "https://github.com/dkaraush/tinyasr"),
    new Credit("GOY Core", "https://github.com/FreeYaS/goy-core"),
    new Credit("sherpa-onnx", "https://github.com/k2-fsa/sherpa-onnx"),
  };

  public static @Nullable SttModel find (@Nullable String id) {
    if (id == null) {
      return null;
    }
    for (SttModel model : ALL) {
      if (model.id.equals(id)) {
        return model;
      }
    }
    return null;
  }
}
