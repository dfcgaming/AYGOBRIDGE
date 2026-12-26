/* The two native functions of Android that the NCM helper check reaches, for a PC. */
#include <jni.h>

/* The values are not used by the code under test. */
JNIEXPORT void JNICALL Java_android_system_OsConstantsHolder_initConstants(JNIEnv *env, jclass cls) {}

/* Only ever called with numeric addresses. */
JNIEXPORT jobjectArray JNICALL Java_libcore_io_Linux_android_1getaddrinfo(
    JNIEnv *env, jobject self, jstring node, jobject hints, jint net) {
    jclass inet = (*env)->FindClass(env, "java/net/InetAddress");
    jmethodID get = (*env)->GetStaticMethodID(env, inet, "getAllByName", "(Ljava/lang/String;)[Ljava/net/InetAddress;");
    return (*env)->CallStaticObjectMethod(env, inet, get, node);
}
