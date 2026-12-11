// SPDX-License-Identifier: GPL-3.0-or-later
// JNI wrapper around unmodified tinyasr (the official Telegram Android submodule).
#include <jni.h>
#include <tinyasr.h>
#include <zlib.h>
#include <cstdint>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#define JNI(name) Java_org_thunderdog_challegram_stt_TinyAsrNative_##name

static void fail(JNIEnv *env, const char *reason) {
  env->ThrowNew(env->FindClass("java/io/IOException"), reason);
}

static std::vector<uint8_t> readGzip(JNIEnv *env, jstring path) {
  if (!path) throw std::runtime_error("Missing TinyASR model path");
  const char *s = env->GetStringUTFChars(path, nullptr);
  if (!s) throw std::runtime_error("TinyASR model path unavailable");
  gzFile f = gzopen(s, "rb");
  env->ReleaseStringUTFChars(path, s);
  if (!f) throw std::runtime_error("Cannot open TinyASR model");
  struct Close { void operator()(gzFile_s *p) const { gzclose(p); } };
  std::unique_ptr<gzFile_s, Close> guard(f);
  std::vector<uint8_t> result;
  uint8_t block[65536];
  int n;
  while ((n = gzread(f, block, sizeof block)) > 0) {
    // Bound a corrupt/hostile gzip even if it is placed directly in private storage.
    if (result.size() + n > 64 * 1024 * 1024) throw std::runtime_error("TinyASR model exceeds size limit");
    result.insert(result.end(), block, block + n);
  }
  if (n < 0 || !gzeof(f) || result.empty()) throw std::runtime_error("Invalid TinyASR gzip model");
  return result;
}

extern "C" JNIEXPORT jlong JNICALL JNI(init)(JNIEnv *env, jclass, jstring asr, jstring vad, jint threads) {
  try {
    auto a = readGzip(env, asr), v = readGzip(env, vad);
    char error[256] = {};
    tinyasr_models *m = tinyasr_load(a.data(), a.size(), v.data(), v.size(), error, sizeof error);
    if (!m) {
      fail(env, error[0] ? error : "TinyASR model rejected");
      return 0;
    }
    tinyasr_set_threads(m, threads < 1 ? 1 : (threads > 4 ? 4 : threads));
    return (jlong) (intptr_t) m;
  } catch (const std::exception &e) {
    if (!env->ExceptionCheck()) fail(env, e.what());
    return 0;
  }
}

extern "C" JNIEXPORT void JNICALL JNI(free)(JNIEnv *, jclass, jlong m) {
  tinyasr_free((tinyasr_models *) (intptr_t) m);
}

extern "C" JNIEXPORT jlong JNICALL JNI(openFile)(JNIEnv *env, jclass, jlong m, jfloatArray samples, jint n, jstring languages) {
  if (!m || !samples) { fail(env, "TinyASR released or missing audio"); return 0; }
  if (n <= 0 || n > env->GetArrayLength(samples)) { fail(env, "Invalid PCM length"); return 0; }
  jfloat *x = env->GetFloatArrayElements(samples, nullptr);
  if (!x) return 0;
  // tinyasr copies the PCM and performs VAD; Java's array is not retained or critically pinned.
  const char *langs = languages ? env->GetStringUTFChars(languages, nullptr) : nullptr;
  if (languages && !langs) { env->ReleaseFloatArrayElements(samples, x, JNI_ABORT); return 0; }
  tinyasr_file *f = tinyasr_file_new((tinyasr_models *) (intptr_t) m, x, n, langs, 0);
  if (langs) env->ReleaseStringUTFChars(languages, langs);
  env->ReleaseFloatArrayElements(samples, x, JNI_ABORT);
  return (jlong) (intptr_t) f;
}

static jbyteArray copyJson(JNIEnv *env, const char *json) {
  if (!json) return nullptr;
  size_t n = strlen(json);
  jbyteArray result = env->NewByteArray((jsize) n);
  if (result) env->SetByteArrayRegion(result, 0, (jsize) n, (const jbyte *) json);
  return result;
}

extern "C" JNIEXPORT jfloat JNICALL JNI(fileProgress)(JNIEnv *, jclass, jlong f) {
  return tinyasr_file_progress((tinyasr_file *) (intptr_t) f);
}

extern "C" JNIEXPORT void JNICALL JNI(fileFree)(JNIEnv *, jclass, jlong f) {
  tinyasr_file_free((tinyasr_file *) (intptr_t) f);
}

extern "C" JNIEXPORT jbyteArray JNICALL JNI(fileNext)(JNIEnv *env, jclass, jlong f) {
  return copyJson(env, tinyasr_file_next((tinyasr_file *) (intptr_t) f));
}

extern "C" JNIEXPORT jlong JNICALL JNI(sessionNew)(JNIEnv *env, jclass, jlong m, jstring language) {
  if (!m || !language) { fail(env, "Missing TinyASR session parameters"); return 0; }
  const char *lang = env->GetStringUTFChars(language, nullptr);
  if (!lang) return 0;
  auto *session = tinyasr_session_new((tinyasr_models *) (intptr_t) m, lang, lang, nullptr, 0, 0);
  env->ReleaseStringUTFChars(language, lang);
  if (!session) fail(env, "Cannot initialize TinyASR session");
  return (jlong) (intptr_t) session;
}

extern "C" JNIEXPORT jbyteArray JNICALL JNI(sessionPush)(JNIEnv *env, jclass, jlong handle, jfloatArray pcm, jint from, jint count) {
  float block[512];
  if (!handle || !pcm || from < 0 || count <= 0 || count > 512 || from > env->GetArrayLength(pcm) - count) {
    fail(env, "Invalid TinyASR block"); return nullptr;
  }
  env->GetFloatArrayRegion(pcm, from, count, block);
  if (env->ExceptionCheck()) return nullptr;
  return copyJson(env, tinyasr_session_push((tinyasr_session *) (intptr_t) handle, block, count));
}

extern "C" JNIEXPORT jbyteArray JNICALL JNI(sessionFinish)(JNIEnv *env, jclass, jlong handle) {
  return copyJson(env, tinyasr_session_finish((tinyasr_session *) (intptr_t) handle));
}

extern "C" JNIEXPORT void JNICALL JNI(sessionFree)(JNIEnv *, jclass, jlong handle) {
  tinyasr_session_free((tinyasr_session *) (intptr_t) handle);
}
