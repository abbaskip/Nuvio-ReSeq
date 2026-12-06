#include <dlfcn.h>
#include <jni.h>
#include <cstdint>

// The wrapper registers Android with its split FFmpeg. The playback core has its own FFmpeg.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nuvio_tv_ui_screens_player_MpvAndroidSurface_initializeCore(JNIEnv *env, jobject, jobject context) {
    void *library = dlopen("libffmpeg.so", RTLD_NOW | RTLD_LOCAL);
    if (!library) return false;
    using Setter = int (*)(void *, void *);
    auto set_vm = reinterpret_cast<Setter>(dlsym(library, "av_jni_set_java_vm"));
    auto set_context = reinterpret_cast<Setter>(dlsym(library, "av_jni_set_android_app_ctx"));
    JavaVM *vm = nullptr;
    bool ok = set_vm && set_context && env->GetJavaVM(&vm) == JNI_OK && set_vm(vm, nullptr) >= 0;
    if (ok) {
        // FFmpeg borrows this reference for the lifetime of the process.
        auto application = env->NewGlobalRef(context);
        ok = application && set_context(application, nullptr) >= 0;
        if (!ok && application) env->DeleteGlobalRef(application);
    }
    // Keep the successfully initialized library loaded for subsequent player instances.
    if (!ok) dlclose(library);
    return ok;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_nuvio_tv_ui_screens_player_MpvAndroidSurface_retain(JNIEnv *env, jobject, jobject surface) {
    return reinterpret_cast<intptr_t>(env->NewGlobalRef(surface));
}

extern "C" JNIEXPORT void JNICALL
Java_com_nuvio_tv_ui_screens_player_MpvAndroidSurface_release(JNIEnv *env, jobject, jlong reference) {
    if (reference) env->DeleteGlobalRef(reinterpret_cast<jobject>(static_cast<intptr_t>(reference)));
}
