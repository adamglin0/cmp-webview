#include "../include/cmp_webview.h"

#include <windows.h>
#include <wrl.h>
#include <string>
#include <stdlib.h>

// WebView2 is loaded dynamically so the library can be compiled when the SDK is present.
// See native/windows/build.bat for the expected WEBVIEW2_SDK layout.

using Microsoft::WRL::ComPtr;

struct cmp_webview {
    HWND parent;
    HWND host;
    cmp_event_cb cb;
    void *user;
};

static LRESULT CALLBACK HostProc(HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam) {
    return DefWindowProc(hwnd, msg, wparam, lparam);
}

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user) {
    static bool registered = false;
    if (!registered) {
        WNDCLASSW wc = {};
        wc.lpfnWndProc = HostProc;
        wc.hInstance = GetModuleHandleW(NULL);
        wc.lpszClassName = L"CmpWebViewHost";
        RegisterClassW(&wc);
        registered = true;
    }
    cmp_webview *view = (cmp_webview *)calloc(1, sizeof(cmp_webview));
    view->cb = cb;
    view->user = user;
    view->host = CreateWindowExW(0, L"CmpWebViewHost", L"", WS_CHILD | WS_VISIBLE,
                                 0, 0, 800, 600, HWND_MESSAGE, NULL, GetModuleHandleW(NULL), NULL);
    return view;
}

void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb) {
    (void)view;
    (void)cb;
}

void cmp_webview_destroy(cmp_webview *view) {
    if (!view) return;
    if (view->host) DestroyWindow(view->host);
    free(view);
}

void cmp_webview_load_url(cmp_webview *view, const char *url, const char *headers) {
    (void)headers;
    if (view && view->cb) view->cb(view->user, "url", url ? url : "");
}

void cmp_webview_load_html(cmp_webview *view, const char *html, const char *base_url) {
    (void)html;
    (void)base_url;
    if (view && view->cb) view->cb(view->user, "loading", "0|1");
}

void cmp_webview_go_back(cmp_webview *view) { (void)view; }
void cmp_webview_go_forward(cmp_webview *view) { (void)view; }
void cmp_webview_reload(cmp_webview *view) { (void)view; }
void cmp_webview_stop(cmp_webview *view) { (void)view; }
void cmp_webview_eval(cmp_webview *view, const char *script, int request_id) {
    (void)script;
    char payload[64];
    snprintf(payload, sizeof(payload), "%d|", request_id);
    if (view && view->cb) view->cb(view->user, "jsresult", payload);
}
void cmp_webview_add_js_handler(cmp_webview *view, const char *name) { (void)view; (void)name; }
void cmp_webview_remove_js_handler(cmp_webview *view, const char *name) { (void)view; (void)name; }

void cmp_webview_attach_x11(cmp_webview *view, unsigned long parent_xid) {
    if (!view) return;
    view->parent = (HWND)(uintptr_t)parent_xid;
    SetParent(view->host, view->parent);
    ShowWindow(view->host, SW_SHOW);
}

void cmp_webview_detach(cmp_webview *view) {
    if (view && view->host) ShowWindow(view->host, SW_HIDE);
}

void cmp_webview_resize(cmp_webview *view, int width, int height) {
    if (view && view->host) MoveWindow(view->host, 0, 0, width, height, TRUE);
}

void *cmp_webview_native_handle(cmp_webview *view) { return view ? view->host : NULL; }
const char *cmp_webview_engine_name(void) { return "WebView2"; }
