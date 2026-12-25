#include "../include/cmp_webview.h"

#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    JavaVM *vm;
    jobject listener;
} JniUser;

static JavaVM *g_vm = NULL;

static JNIEnv *env_for_callback(int *attached) {
    JNIEnv *env = NULL;
    *attached = 0;
    if (!g_vm) return NULL;
    if ((*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_8) != JNI_OK) {
        if ((*g_vm)->AttachCurrentThread(g_vm, (void **)&env, NULL) == 0) {
            *attached = 1;
        }
    }
    return env;
}

static void jni_event(void *user, const char *type, const char *payload) {
    JniUser *jni = (JniUser *)user;
    int attached = 0;
    JNIEnv *env = env_for_callback(&attached);
    if (!env) return;
    jclass cls = (*env)->GetObjectClass(env, jni->listener);
    if (strcmp(type, "url") == 0) {
        jmethodID mid = (*env)->GetMethodID(env, cls, "onUrlChanged", "(Ljava/lang/String;)V");
        jstring value = (*env)->NewStringUTF(env, payload);
        (*env)->CallVoidMethod(env, jni->listener, mid, value);
        (*env)->DeleteLocalRef(env, value);
    } else if (strcmp(type, "title") == 0) {
        jmethodID mid = (*env)->GetMethodID(env, cls, "onTitleChanged", "(Ljava/lang/String;)V");
        jstring value = (*env)->NewStringUTF(env, payload);
        (*env)->CallVoidMethod(env, jni->listener, mid, value);
        (*env)->DeleteLocalRef(env, value);
    } else if (strcmp(type, "loading") == 0) {
        int loading = 0;
        float progress = 0;
        sscanf(payload, "%d|%f", &loading, &progress);
        jmethodID mid = (*env)->GetMethodID(env, cls, "onLoadingChanged", "(ZF)V");
        (*env)->CallVoidMethod(env, jni->listener, mid, loading ? JNI_TRUE : JNI_FALSE, progress);
    } else if (strcmp(type, "history") == 0) {
        int back = 0, fwd = 0;
        sscanf(payload, "%d|%d", &back, &fwd);
        jmethodID mid = (*env)->GetMethodID(env, cls, "onHistoryChanged", "(ZZ)V");
        (*env)->CallVoidMethod(env, jni->listener, mid, back ? JNI_TRUE : JNI_FALSE, fwd ? JNI_TRUE : JNI_FALSE);
    } else if (strcmp(type, "error") == 0) {
        char url[512] = {0};
        int code = 0;
        char desc[512] = {0};
        sscanf(payload, "%511[^|]|%d|%511[^\n]", url, &code, desc);
        jmethodID mid = (*env)->GetMethodID(env, cls, "onError", "(Ljava/lang/String;ILjava/lang/String;)V");
        jstring jurl = (*env)->NewStringUTF(env, url);
        jstring jdesc = (*env)->NewStringUTF(env, desc);
        (*env)->CallVoidMethod(env, jni->listener, mid, jurl, code, jdesc);
        (*env)->DeleteLocalRef(env, jurl);
        (*env)->DeleteLocalRef(env, jdesc);
    } else if (strcmp(type, "jsmessage") == 0) {
        const char *sep = strchr(payload, '|');
        const char *name = "cmpWebView";
        const char *message = payload;
        char name_buf[256];
        if (sep) {
            size_t n = (size_t)(sep - payload);
            if (n >= sizeof(name_buf)) n = sizeof(name_buf) - 1;
            memcpy(name_buf, payload, n);
            name_buf[n] = 0;
            name = name_buf;
            message = sep + 1;
        }
        jmethodID mid = (*env)->GetMethodID(env, cls, "onJsMessage", "(Ljava/lang/String;Ljava/lang/String;)V");
        jstring jname = (*env)->NewStringUTF(env, name);
        jstring jmessage = (*env)->NewStringUTF(env, message);
        (*env)->CallVoidMethod(env, jni->listener, mid, jname, jmessage);
        (*env)->DeleteLocalRef(env, jname);
        (*env)->DeleteLocalRef(env, jmessage);
    } else if (strcmp(type, "jsresult") == 0) {
        int request_id = 0;
        char kind = 0;
        const char *rest = NULL;
        sscanf(payload, "%d|", &request_id);
        const char *first = strchr(payload, '|');
        jstring jresult = NULL;
        jstring jerror = NULL;
        if (first && first[1] == 'E' && first[2] == '|') {
            rest = first + 3;
            jerror = (*env)->NewStringUTF(env, rest);
        } else if (first && first[1] == 'S' && first[2] == '|') {
            rest = first + 3;
            jresult = (*env)->NewStringUTF(env, rest);
        } else if (first && first[1] != 0) {
            jresult = (*env)->NewStringUTF(env, first + 1);
        }
        (void)kind;
        jmethodID mid = (*env)->GetMethodID(env, cls, "onJavaScriptResult", "(ILjava/lang/String;Ljava/lang/String;)V");
        (*env)->CallVoidMethod(env, jni->listener, mid, request_id, jresult, jerror);
        if (jresult) (*env)->DeleteLocalRef(env, jresult);
        if (jerror) (*env)->DeleteLocalRef(env, jerror);
    }
    (*env)->DeleteLocalRef(env, cls);
    if (attached) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

static int jni_nav(void *user, const char *url) {
    JniUser *jni = (JniUser *)user;
    int attached = 0;
    JNIEnv *env = env_for_callback(&attached);
    if (!env) return 1;
    jclass cls = (*env)->GetObjectClass(env, jni->listener);
    jmethodID mid = (*env)->GetMethodID(env, cls, "onNavigationRequest", "(Ljava/lang/String;ZZ)Z");
    jstring jurl = (*env)->NewStringUTF(env, url ? url : "");
    jboolean allow = (*env)->CallBooleanMethod(env, jni->listener, mid, jurl, JNI_FALSE, JNI_TRUE);
    (*env)->DeleteLocalRef(env, jurl);
    (*env)->DeleteLocalRef(env, cls);
    if (attached) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
    return allow == JNI_TRUE;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_vm = vm;
    return JNI_VERSION_1_8;
}

JNIEXPORT jlong JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeCreate(JNIEnv *env, jobject thiz, jobject listener) {
    (void)thiz;
    JniUser *user = calloc(1, sizeof(JniUser));
    user->vm = g_vm;
    user->listener = (*env)->NewGlobalRef(env, listener);
    cmp_webview *view = cmp_webview_create(jni_event, user);
    cmp_webview_set_nav_handler(view, jni_nav);
    return (jlong)(intptr_t)view;
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeDestroy(JNIEnv *env, jobject thiz, jlong handle) {
    (void)thiz;
    cmp_webview *view = (cmp_webview *)(intptr_t)handle;
    (void)env;
    cmp_webview_destroy(view);
}

static char *serialize_headers(JNIEnv *env, jobjectArray keys, jobjectArray values) {
    if (!keys || !values) return NULL;
    jsize nkeys = (*env)->GetArrayLength(env, keys);
    jsize nvals = (*env)->GetArrayLength(env, values);
    jsize n = nkeys < nvals ? nkeys : nvals;
    if (n <= 0) return NULL;
    size_t cap = 64;
    size_t len = 0;
    char *buf = (char *)malloc(cap);
    if (!buf) return NULL;
    buf[0] = 0;
    for (jsize i = 0; i < n; i++) {
        jstring jkey = (jstring)(*env)->GetObjectArrayElement(env, keys, i);
        jstring jval = (jstring)(*env)->GetObjectArrayElement(env, values, i);
        const char *key = jkey ? (*env)->GetStringUTFChars(env, jkey, NULL) : NULL;
        const char *val = jval ? (*env)->GetStringUTFChars(env, jval, NULL) : NULL;
        size_t need = (key ? strlen(key) : 0) + (val ? strlen(val) : 0) + 4;
        if (len + need + 1 > cap) {
            cap = (len + need + 1) * 2;
            char *grown = (char *)realloc(buf, cap);
            if (!grown) {
                if (jkey && key) (*env)->ReleaseStringUTFChars(env, jkey, key);
                if (jval && val) (*env)->ReleaseStringUTFChars(env, jval, val);
                if (jkey) (*env)->DeleteLocalRef(env, jkey);
                if (jval) (*env)->DeleteLocalRef(env, jval);
                free(buf);
                return NULL;
            }
            buf = grown;
        }
        len += (size_t)snprintf(buf + len, cap - len, "%s: %s\n", key ? key : "", val ? val : "");
        if (jkey && key) (*env)->ReleaseStringUTFChars(env, jkey, key);
        if (jval && val) (*env)->ReleaseStringUTFChars(env, jval, val);
        if (jkey) (*env)->DeleteLocalRef(env, jkey);
        if (jval) (*env)->DeleteLocalRef(env, jval);
    }
    return buf;
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeLoadUrl(
    JNIEnv *env, jobject thiz, jlong handle, jstring url, jobjectArray keys, jobjectArray values) {
    (void)thiz;
    const char *curl = (*env)->GetStringUTFChars(env, url, NULL);
    char *headers = serialize_headers(env, keys, values);
    cmp_webview_load_url((cmp_webview *)(intptr_t)handle, curl, headers);
    (*env)->ReleaseStringUTFChars(env, url, curl);
    free(headers);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeLoadHtml(
    JNIEnv *env, jobject thiz, jlong handle, jstring html, jstring baseUrl) {
    (void)thiz;
    const char *chtml = (*env)->GetStringUTFChars(env, html, NULL);
    const char *cbase = baseUrl ? (*env)->GetStringUTFChars(env, baseUrl, NULL) : NULL;
    cmp_webview_load_html((cmp_webview *)(intptr_t)handle, chtml, cbase);
    (*env)->ReleaseStringUTFChars(env, html, chtml);
    if (baseUrl) (*env)->ReleaseStringUTFChars(env, baseUrl, cbase);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeGoBack(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env; (void)thiz;
    cmp_webview_go_back((cmp_webview *)(intptr_t)handle);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeGoForward(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env; (void)thiz;
    cmp_webview_go_forward((cmp_webview *)(intptr_t)handle);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeReload(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env; (void)thiz;
    cmp_webview_reload((cmp_webview *)(intptr_t)handle);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeStopLoading(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env; (void)thiz;
    cmp_webview_stop((cmp_webview *)(intptr_t)handle);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeEvaluateJavaScript(
    JNIEnv *env, jobject thiz, jlong handle, jstring script, jint requestId) {
    (void)thiz;
    const char *cscript = (*env)->GetStringUTFChars(env, script, NULL);
    cmp_webview_eval((cmp_webview *)(intptr_t)handle, cscript, requestId);
    (*env)->ReleaseStringUTFChars(env, script, cscript);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeAddJsHandler(
    JNIEnv *env, jobject thiz, jlong handle, jstring name) {
    (void)thiz;
    const char *cname = (*env)->GetStringUTFChars(env, name, NULL);
    cmp_webview_add_js_handler((cmp_webview *)(intptr_t)handle, cname);
    (*env)->ReleaseStringUTFChars(env, name, cname);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeRemoveJsHandler(
    JNIEnv *env, jobject thiz, jlong handle, jstring name) {
    (void)thiz;
    const char *cname = (*env)->GetStringUTFChars(env, name, NULL);
    cmp_webview_remove_js_handler((cmp_webview *)(intptr_t)handle, cname);
    (*env)->ReleaseStringUTFChars(env, name, cname);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeDetach(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env; (void)thiz;
    cmp_webview_detach((cmp_webview *)(intptr_t)handle);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeResize(
    JNIEnv *env, jobject thiz, jlong handle, jint width, jint height) {
    (void)env; (void)thiz;
    cmp_webview_resize((cmp_webview *)(intptr_t)handle, width, height);
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeSetBounds(
    JNIEnv *env, jobject thiz, jlong handle, jint x, jint y, jint width, jint height) {
    (void)env; (void)thiz;
    cmp_webview_set_bounds((cmp_webview *)(intptr_t)handle, x, y, width, height);
}

JNIEXPORT jlong JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeGetViewHandle(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env; (void)thiz;
    return (jlong)(intptr_t)cmp_webview_native_handle((cmp_webview *)(intptr_t)handle);
}

JNIEXPORT jstring JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeEngineName(JNIEnv *env, jobject thiz) {
    (void)thiz;
    return (*env)->NewStringUTF(env, cmp_webview_engine_name());
}
