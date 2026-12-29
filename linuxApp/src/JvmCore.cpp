#include "wingmate_core_capi.h"

#include <QFile>
#include <QString>
#include <jni.h>
#ifdef WINGMATE_BUNDLED_JVM
#include <QCoreApplication>
#include <QDir>
#ifdef Q_OS_WIN
#define NOMINMAX
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <dlfcn.h>
#endif
#endif
#include <cstring>
#include <new>
#include <memory>

namespace {
using CreateJavaVm = jint(JNICALL*)(JavaVM**, void**, void*);

#ifdef WINGMATE_BUNDLED_JVM
// Installed layout beside the executable: runtime/ is a jlink image and core/classpath.txt lists
// the core jars, one per line, relative to core/. Developer paths are never consulted.
QString jvmClasspath() {
    const QDir core(QCoreApplication::applicationDirPath() + QStringLiteral("/core"));
    QFile file(core.filePath(QStringLiteral("classpath.txt")));
    if (!file.open(QIODevice::ReadOnly)) return {};
    QStringList jars;
    for (const auto& line : QString::fromUtf8(file.readAll()).split(QLatin1Char('\n'), Qt::SkipEmptyParts)) {
        jars << QDir::toNativeSeparators(core.filePath(line.trimmed()));
    }
    return jars.join(QDir::listSeparator());
}

CreateJavaVm loadJvm() {
    const auto runtime = QCoreApplication::applicationDirPath() + QStringLiteral("/runtime");
#ifdef Q_OS_WIN
    // Altered search path resolves jvm.dll's own dependencies from runtime\bin, not the app folder.
    const auto path = QDir::toNativeSeparators(runtime + QStringLiteral("/bin/server/jvm.dll"));
    auto library = LoadLibraryExW(reinterpret_cast<LPCWSTR>(path.utf16()), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    return library ? reinterpret_cast<CreateJavaVm>(GetProcAddress(library, "JNI_CreateJavaVM")) : nullptr;
#else
    auto library = dlopen(QFile::encodeName(runtime + QStringLiteral("/lib/server/libjvm.so")).constData(), RTLD_NOW);
    return library ? reinterpret_cast<CreateJavaVm>(dlsym(library, "JNI_CreateJavaVM")) : nullptr;
#endif
}
#else
QString jvmClasspath() {
    QFile file(QStringLiteral(WINGMATE_CLASSPATH_FILE));
    return file.open(QIODevice::ReadOnly) ? QString::fromUtf8(file.readAll()) : QString();
}

CreateJavaVm loadJvm() { return &JNI_CreateJavaVM; }
#endif

// HotSpot supports one VM per process. Profiles own global references, never a thread's JNIEnv.
JavaVM* startVm() {
    const auto classpath = jvmClasspath();
    if (classpath.isEmpty()) return nullptr;
    const auto create = loadJvm();
    if (!create) return nullptr;
    auto option = QByteArray("-Djava.class.path=") + classpath.toLocal8Bit();
    JavaVMOption options[] = {{option.data(), nullptr}};
    JavaVMInitArgs args{JNI_VERSION_1_8, 1, options, JNI_FALSE};
    JavaVM* vm = nullptr;
    JNIEnv* env = nullptr;
    if (create(&vm, reinterpret_cast<void**>(&env), &args) != JNI_OK) return nullptr;
    vm->DetachCurrentThread();
    return vm;
}

struct Frame {
    JNIEnv* env = nullptr;
    JavaVM* attached = nullptr;

    Frame() {
        static JavaVM* vm = startVm();
        if (!vm) return;
        auto out = reinterpret_cast<void**>(&env);
        if (vm->GetEnv(out, JNI_VERSION_1_8) == JNI_EDETACHED) {
            if (vm->AttachCurrentThreadAsDaemon(out, nullptr) != JNI_OK) return;
            attached = vm;
        }
        if (env && env->PushLocalFrame(12) < 0) {
            env->ExceptionClear();
            env = nullptr;
        }
    }

    ~Frame() {
        if (env) {
            // Exceptions may contain profile paths, request text or credentials.
            env->ExceptionClear();
            env->PopLocalFrame(nullptr);
        }
        if (attached) attached->DetachCurrentThread();
    }

    jstring string(const char* utf8) const {
        // JNI's modified UTF-8 would corrupt supplementary characters.
        const auto text = QString::fromUtf8(utf8);
        return env->NewString(reinterpret_cast<const jchar*>(text.utf16()), text.size());
    }
};

struct Audio {
    wm_speak_system_fn speak;
    wm_play_file_fn play;
    wm_stream_audio_fn stream;
    wm_end_stream_fn endStream;
    wm_enqueue_pause_fn delay;
    wm_simple_audio_fn pause, resume, stop;
    wm_query_audio_fn playing, paused;
    void* user;
};

Audio& audio(JNIEnv* env, jobject host) {
    auto field = env->GetFieldID(env->GetObjectClass(host), "handle", "J");
    return *reinterpret_cast<Audio*>(env->GetLongField(host, field));
}

QByteArray utf8(JNIEnv* env, jstring value) {
    const auto chars = env->GetStringChars(value, nullptr);
    if (!chars) return {};
    auto bytes = QString::fromUtf16(reinterpret_cast<const char16_t*>(chars), env->GetStringLength(value)).toUtf8();
    env->ReleaseStringChars(value, chars);
    return bytes;
}

jboolean JNICALL speak(JNIEnv* env, jobject host, jstring text, jstring voice, jstring lang, jdouble rate, jdouble pitch) {
    auto& a = audio(env, host);
    return a.speak && a.speak(utf8(env, text), utf8(env, voice), utf8(env, lang), rate, pitch, a.user);
}
jboolean JNICALL play(JNIEnv* env, jobject host, jstring path) {
    auto& a = audio(env, host);
    return a.play && a.play(utf8(env, path), a.user);
}
jint JNICALL stream(JNIEnv* env, jobject host, jbyteArray chunk) {
    auto& a = audio(env, host);
    if (!a.stream) return 0;
    QByteArray bytes(env->GetArrayLength(chunk), Qt::Uninitialized);
    env->GetByteArrayRegion(chunk, 0, bytes.size(), reinterpret_cast<jbyte*>(bytes.data()));
    return a.stream(bytes.constData(), static_cast<int>(bytes.size()), a.user);
}
void JNICALL endStream(JNIEnv* env, jobject host, jboolean complete) {
    auto& a = audio(env, host);
    if (a.endStream) a.endStream(complete, a.user);
}
void JNICALL delay(JNIEnv* env, jobject host, jlong ms) {
    auto& a = audio(env, host);
    if (a.delay) a.delay(ms, a.user);
}

template<wm_simple_audio_fn Audio::*member>
void JNICALL control(JNIEnv* env, jobject host) {
    auto& a = audio(env, host);
    if (auto fn = a.*member) fn(a.user);
}

template<wm_query_audio_fn Audio::*member>
jboolean JNICALL query(JNIEnv* env, jobject host) {
    auto& a = audio(env, host);
    return a.*member && (a.*member)(a.user);
}

template<typename F>
JNINativeMethod binding(const char* name, const char* signature, F fn) {
    return {const_cast<char*>(name), const_cast<char*>(signature), reinterpret_cast<void*>(fn)};
}

jobject speechHost(JNIEnv* env, Audio* callbacks) {
    auto type = env->FindClass("io/github/jdreioe/wingmate/linux/JvmSpeechHost");
    if (!type) return nullptr;
    const JNINativeMethod methods[] = {
        binding("speakSystem", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;DD)Z", speak),
        binding("playAudioFile", "(Ljava/lang/String;)Z", play),
        binding("streamAudioCode", "([B)I", stream),
        binding("endAudioStream", "(Z)V", endStream),
        binding("enqueuePause", "(J)V", delay),
        binding("pauseAudio", "()V", control<&Audio::pause>),
        binding("resumeAudio", "()V", control<&Audio::resume>),
        binding("stopAudio", "()V", control<&Audio::stop>),
        binding("isAudioPlaying", "()Z", query<&Audio::playing>),
        binding("isAudioPaused", "()Z", query<&Audio::paused>),
    };
    if (env->RegisterNatives(type, methods, std::size(methods)) != JNI_OK) return nullptr;
    auto init = env->GetMethodID(type, "<init>", "(J)V");
    return init ? env->NewObject(type, init, reinterpret_cast<jlong>(callbacks)) : nullptr;
}

struct Core {
    Audio callbacks;
    jobject instance;
    jmethodID call;
    jmethodID cancel;
    jmethodID close;
};
}

void* wm_create(const char* path, wm_speak_system_fn speech, wm_play_file_fn file, wm_stream_audio_fn stream,
                wm_end_stream_fn endStream, wm_enqueue_pause_fn gap,
                wm_simple_audio_fn pause, wm_simple_audio_fn resume, wm_simple_audio_fn stop,
                wm_query_audio_fn playing, wm_query_audio_fn paused, void (*)(int, void*), int (*)(const char*, int), void* user) {
    if (!path || !*path) return nullptr;
    Frame frame;
    auto env = frame.env;
    if (!env) return nullptr;
    auto type = env->FindClass("io/github/jdreioe/wingmate/linux/LinuxCore");
    if (!type) return nullptr;
    auto init = env->GetMethodID(type, "<init>", "(Ljava/lang/String;Lio/github/jdreioe/wingmate/linux/LinuxSpeechHost;)V");
    if (!init) return nullptr;
    auto call = env->GetMethodID(type, "callJson", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    if (!call) return nullptr;
    auto cancel = env->GetMethodID(type, "cancelNetwork", "()V");
    if (!cancel) return nullptr;
    auto close = env->GetMethodID(type, "close", "()V");
    if (!close) return nullptr;
    auto directory = frame.string(path);
    if (!directory) return nullptr;
    auto core = std::unique_ptr<Core>(new (std::nothrow) Core{
        {speech, file, stream, endStream, gap, pause, resume, stop, playing, paused, user}, nullptr, call, cancel, close});
    if (!core) return nullptr;
    auto host = speechHost(env, &core->callbacks);
    if (!host || env->ExceptionCheck()) return nullptr;
    auto instance = env->NewObject(type, init, directory, host);
    if (!instance || env->ExceptionCheck()) return nullptr;
    core->instance = env->NewGlobalRef(instance);
    return core->instance ? core.release() : nullptr;
}

char* wm_call_json(void* context, const char* method, const char* params) {
    auto core = static_cast<Core*>(context);
    if (!core || !method || !params) return nullptr;
    Frame frame;
    auto env = frame.env;
    if (!env) return nullptr;
    auto action = frame.string(method);
    if (!action) return nullptr;
    auto json = frame.string(params);
    if (!json) return nullptr;
    auto result = static_cast<jstring>(env->CallObjectMethod(core->instance, core->call, action, json));
    if (env->ExceptionCheck() || !result) return nullptr;
    const auto bytes = utf8(env, result);
    if (env->ExceptionCheck()) return nullptr;
    auto copy = new (std::nothrow) char[bytes.size() + 1];
    if (copy) std::memcpy(copy, bytes.constData(), bytes.size() + 1);
    return copy;
}

void wm_string_free(char* value) { delete[] value; }

void wm_cancel_network(void* context) {
    if (!context) return;
    auto core = static_cast<Core*>(context);
    Frame frame;
    if (frame.env) frame.env->CallVoidMethod(core->instance, core->cancel);
}

void wm_destroy(void* context) {
    if (!context) return;
    auto core = static_cast<Core*>(context);
    Frame frame;
    if (frame.env) {
        frame.env->CallVoidMethod(core->instance, core->close);
        frame.env->DeleteGlobalRef(core->instance);
    }
    delete core;
}
