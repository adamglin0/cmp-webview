#include "../include/cmp_webview.h"

#include <jni.h>
#include <jawt.h>
#include <jawt_md.h>
#include <stdint.h>
#include <windows.h>

typedef jboolean(JNICALL *cmp_jawt_get_awt_fn)(JNIEnv *, JAWT *);

static cmp_jawt_get_awt_fn resolve_jawt_get_awt(void) {
    HMODULE jawt = GetModuleHandleA("jawt.dll");
    if (!jawt) {
        jawt = LoadLibraryA("jawt.dll");
    }
    if (!jawt) {
        char path[MAX_PATH];
        DWORD n = GetEnvironmentVariableA("JAVA_HOME", path, MAX_PATH);
        if (n > 0 && n < MAX_PATH - 16) {
            lstrcatA(path, "\\bin\\jawt.dll");
            jawt = LoadLibraryA(path);
        }
    }
    if (!jawt) return NULL;
    return (cmp_jawt_get_awt_fn)GetProcAddress(jawt, "JAWT_GetAWT");
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeAttach(
    JNIEnv *env, jobject thiz, jlong handle, jobject component) {
    (void)thiz;
    cmp_jawt_get_awt_fn get_awt = resolve_jawt_get_awt();
    if (!get_awt) {
        return;
    }
    JAWT awt;
    awt.version = JAWT_VERSION_1_4;
    if (get_awt(env, &awt) == JNI_FALSE) {
        return;
    }
    JAWT_DrawingSurface *ds = awt.GetDrawingSurface(env, component);
    if (!ds) return;
    jint lock = ds->Lock(ds);
    if ((lock & JAWT_LOCK_ERROR) == 0) {
        JAWT_DrawingSurfaceInfo *dsi = ds->GetDrawingSurfaceInfo(ds);
        if (dsi) {
            JAWT_Win32DrawingSurfaceInfo *wdsi = (JAWT_Win32DrawingSurfaceInfo *)dsi->platformInfo;
            if (wdsi) {
                cmp_webview_attach_x11((cmp_webview *)(intptr_t)handle, (unsigned long)(uintptr_t)wdsi->hwnd);
            }
            ds->FreeDrawingSurfaceInfo(dsi);
        }
        ds->Unlock(ds);
    }
    awt.FreeDrawingSurface(ds);
}
