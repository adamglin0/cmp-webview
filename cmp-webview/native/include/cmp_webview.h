#ifndef CMP_WEBVIEW_H
#define CMP_WEBVIEW_H

#ifdef __cplusplus
extern "C" {
#endif

typedef void (*cmp_event_cb)(void *user, const char *type, const char *payload);
typedef int (*cmp_nav_cb)(void *user, const char *url);

typedef struct cmp_webview cmp_webview;

cmp_webview *cmp_webview_create(cmp_event_cb cb, void *user);
void cmp_webview_set_nav_handler(cmp_webview *view, cmp_nav_cb cb);
void cmp_webview_destroy(cmp_webview *view);
void cmp_webview_load_url(cmp_webview *view, const char *url, const char *headers);
void cmp_webview_load_html(cmp_webview *view, const char *html, const char *base_url);
void cmp_webview_go_back(cmp_webview *view);
void cmp_webview_go_forward(cmp_webview *view);
void cmp_webview_reload(cmp_webview *view);
void cmp_webview_stop(cmp_webview *view);
void cmp_webview_eval(cmp_webview *view, const char *script, int request_id);
void cmp_webview_add_js_handler(cmp_webview *view, const char *name);
void cmp_webview_remove_js_handler(cmp_webview *view, const char *name);
/* Linux: parent_xid is an X11 Window. Windows: HWND. macOS: unused (JAWT attach is separate). */
void cmp_webview_attach_x11(cmp_webview *view, unsigned long parent_xid);
void cmp_webview_detach(cmp_webview *view);
void cmp_webview_resize(cmp_webview *view, int width, int height);
void cmp_webview_set_bounds(cmp_webview *view, int x, int y, int width, int height);
void *cmp_webview_native_handle(cmp_webview *view);
const char *cmp_webview_engine_name(void);

#ifdef __cplusplus
}
#endif

#endif
