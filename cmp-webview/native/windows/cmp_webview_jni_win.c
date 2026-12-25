#include "../include/cmp_webview.h"

#include <jni.h>
#include <jawt.h>
#include <jawt_md.h>
#include <stdint.h>

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeAttach(
    JNIEnv *env, jobject thiz, jlong handle, jobject component) {
    (void)thiz;
    JAWT awt;
    awt.version = JAWT_VERSION_1_4;
    if (JAWT_GetAWT(env, &awt) == JNI_FALSE) {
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
