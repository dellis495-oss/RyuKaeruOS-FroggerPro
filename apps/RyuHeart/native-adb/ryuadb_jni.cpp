// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include <jni.h>

#include "ryuadb.h"

namespace {

std::string str(JNIEnv* env, jstring s) {
    if (s == nullptr) return "";
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c != nullptr ? c : "";
    if (c != nullptr) env->ReleaseStringUTFChars(s, c);
    return out;
}

ryuadb::Bytes bytes(JNIEnv* env, jbyteArray a) {
    if (a == nullptr) return {};
    ryuadb::Bytes out(static_cast<size_t>(env->GetArrayLength(a)));
    env->GetByteArrayRegion(a, 0, static_cast<jsize>(out.size()), reinterpret_cast<jbyte*>(out.data()));
    return out;
}

jbyteArray array(JNIEnv* env, const void* p, size_t n) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(n));
    if (a != nullptr) env->SetByteArrayRegion(a, 0, static_cast<jsize>(n), static_cast<const jbyte*>(p));
    return a;
}

jbyteArray newKey(JNIEnv* env, jclass) {
    ryuadb::Bytes k = ryuadb::generateKey();
    return k.empty() ? nullptr : array(env, k.data(), k.size());
}

jint pair(JNIEnv* env, jclass, jstring host, jint port, jstring code, jbyteArray key, jstring name) {
    return ryuadb::pair(str(env, host), port, str(env, code), bytes(env, key), str(env, name));
}

// The first byte is the status, the rest is what the command printed.
jbyteArray shell(JNIEnv* env, jclass, jstring host, jint port, jbyteArray key, jstring command,
                 jint timeoutMs) {
    std::string out;
    char status = static_cast<char>(
            ryuadb::shell(str(env, host), port, bytes(env, key), str(env, command), timeoutMs, &out));
    out.insert(out.begin(), status);
    return array(env, out.data(), out.size());
}

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass c = env->FindClass("org/froggerpro/ryuheart/BuiltInAdbNative");
    const JNINativeMethod m[] = {
            {"newKey", "()[B", reinterpret_cast<void*>(newKey)},
            {"pair", "(Ljava/lang/String;ILjava/lang/String;[BLjava/lang/String;)I",
             reinterpret_cast<void*>(pair)},
            {"shell", "(Ljava/lang/String;I[BLjava/lang/String;I)[B", reinterpret_cast<void*>(shell)},
    };
    if (c == nullptr || env->RegisterNatives(c, m, 3) != JNI_OK) return JNI_ERR;
    return JNI_VERSION_1_6;
}
