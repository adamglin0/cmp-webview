/* macOS JAWT attach: resolve the AWT host NSView and embed WKWebView. */
#include "../include/cmp_webview.h"

#include <jni.h>
#include <jawt.h>
#include <jawt_md.h>
#include <stdint.h>

#ifndef JAWT_MACOSX_USE_CALAYER
#define JAWT_MACOSX_USE_CALAYER 0x80000000
#endif

extern void *cmp_macos_host_view_from_jawt(void *platformInfo, int *host_is_awt_out);
extern void cmp_webview_attach_macos(cmp_webview *view, void *host, int host_is_awt, int x, int y, int w, int h);

static int get_awt(JNIEnv *env, JAWT *awt) {
    jint masks[] = {
        JAWT_VERSION_1_7 | JAWT_MACOSX_USE_CALAYER,
        JAWT_VERSION_1_4 | JAWT_MACOSX_USE_CALAYER,
        JAWT_VERSION_9 | JAWT_MACOSX_USE_CALAYER,
        JAWT_VERSION_1_7,
        JAWT_VERSION_1_4,
    };
    for (unsigned i = 0; i < sizeof(masks) / sizeof(masks[0]); i++) {
        awt->version = masks[i];
        if (JAWT_GetAWT(env, awt) != JNI_FALSE) {
            return 1;
        }
    }
    return 0;
}

JNIEXPORT void JNICALL Java_dev_cmpwebview_desktop_NativeWebViewJni_nativeAttach(
    JNIEnv *env, jobject thiz, jlong handle, jobject component) {
    (void)thiz;
    JAWT awt;
    if (!get_awt(env, &awt)) {
        return;
    }
    JAWT_DrawingSurface *ds = awt.GetDrawingSurface(env, component);
    if (!ds) return;
    jint lock = ds->Lock(ds);
    if ((lock & JAWT_LOCK_ERROR) == 0) {
        JAWT_DrawingSurfaceInfo *dsi = ds->GetDrawingSurfaceInfo(ds);
        if (dsi) {
            int host_is_awt = 0;
            void *host = cmp_macos_host_view_from_jawt(dsi->platformInfo, &host_is_awt);
            if (host) {
                cmp_webview_attach_macos((cmp_webview *)(intptr_t)handle, host, host_is_awt,
                                         dsi->bounds.x, dsi->bounds.y,
                                         dsi->bounds.width, dsi->bounds.height);
            }
            ds->FreeDrawingSurfaceInfo(dsi);
        }
        ds->Unlock(ds);
    }
    awt.FreeDrawingSurface(ds);
}
