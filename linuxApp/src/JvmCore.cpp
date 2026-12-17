#include "wingmate_core_capi.h"

#include <QFile>
#include <QString>
#include <jni.h>
#include <cstring>
#include <new>

namespace {
// HotSpot supports one VM per process. Profiles own global references, never a thread's JNIEnv.
JavaVM* startVm() {
    QFile file(QStringLiteral(WINGMATE_CLASSPATH_FILE));
    if (!file.open(QIODevice::ReadOnly)) return nullptr;
    auto option = QByteArray("-Djava.class.path=") + QString::fromUtf8(file.readAll()).toLocal8Bit();
    JavaVMOption options[] = {{option.data(), nullptr}};
    JavaVMInitArgs args{JNI_VERSION_1_8, 1, options, JNI_FALSE};
    JavaVM* vm = nullptr;
    JNIEnv* env = nullptr;
    if (JNI_CreateJavaVM(&vm, reinterpret_cast<void**>(&env), &args) != JNI_OK) return nullptr;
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

struct Core {
    jobject instance;
    jmethodID call;
    jmethodID cancel;
    jmethodID close;
};
}

void* wm_create(const char* path, wm_speak_system_fn, wm_play_file_fn, wm_enqueue_pause_fn,
                wm_simple_audio_fn, wm_simple_audio_fn, wm_simple_audio_fn,
                wm_query_audio_fn, wm_query_audio_fn, void (*)(int, void*), int (*)(const char*, int),
                void*) {
    if (!path || !*path) return nullptr;
    Frame frame;
    auto env = frame.env;
    if (!env) return nullptr;
    auto type = env->FindClass("io/github/jdreioe/wingmate/linux/LinuxCore");
    if (!type) return nullptr;
    auto init = env->GetMethodID(type, "<init>", "(Ljava/lang/String;)V");
    if (!init) return nullptr;
    auto call = env->GetMethodID(type, "callJson", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
    if (!call) return nullptr;
    auto cancel = env->GetMethodID(type, "cancelNetwork", "()V");
    if (!cancel) return nullptr;
    auto close = env->GetMethodID(type, "close", "()V");
    if (!close) return nullptr;
    auto directory = frame.string(path);
    if (!directory) return nullptr;
    // Windows has no playback backend yet. Use the core's default unavailable speech host.
    auto instance = env->NewObject(type, init, directory);
    if (!instance || env->ExceptionCheck()) return nullptr;
    auto global = env->NewGlobalRef(instance);
    if (!global) return nullptr;
    auto core = new (std::nothrow) Core{global, call, cancel, close};
    if (!core) env->DeleteGlobalRef(global);
    return core;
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
    const auto chars = env->GetStringChars(result, nullptr);
    if (!chars) return nullptr;
    const auto bytes = QString::fromUtf16(reinterpret_cast<const char16_t*>(chars),
                                          env->GetStringLength(result)).toUtf8();
    env->ReleaseStringChars(result, chars);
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
